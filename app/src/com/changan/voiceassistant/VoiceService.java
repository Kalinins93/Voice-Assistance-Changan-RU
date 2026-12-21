package com.changan.voiceassistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

public class VoiceService extends Service {
    private static final String TAG = "ChanganVoice";
    public static final String ACTION_START_LISTEN = "com.changan.voiceassistant.action.START_LISTEN";
    public static final String ACTION_PRELOAD = "com.changan.voiceassistant.action.PRELOAD";
    public static final String ACTION_STOP_LISTEN = "com.changan.voiceassistant.action.STOP_LISTEN";
    public static final String ACTION_STATUS = "com.changan.voiceassistant.action.STATUS";
    public static final String EXTRA_SOURCE = "source";
    public static final String EXTRA_TEXT = "text";
    public static final String EXTRA_STATE = "state";

    private static final float SAMPLE_RATE = 16000.0f;
    // Оверлей обещает «Закроется через 10 сек» — держим это же значение.
    private static final long AUTO_CLOSE_OK_MS = 10000L;
    private static final long AUTO_CLOSE_ERR_MS = 10000L;
    // Vosk отдаёт onResult на первой же паузе, поэтому не выполняем сегмент
    // сразу: копим текст, пока 1.2 с не будет тишины/новых сегментов.
    private static final long RESULT_SETTLE_MS = 1200L;
    private static final long LISTEN_TIMEOUT_MS = 8000L;
    // Ограничение грамматики Vosk списком команд. При ошибке распознаватель
    // автоматически падает обратно на свободное распознавание.
    private static final boolean USE_GRAMMAR = true;

    private static Model model;
    private static String modelPathLoaded;
    private SpeechService speechService;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private CommandRouter router;
    private OverlayUi overlay;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean loadingModel = new AtomicBoolean(false);
    private volatile String pendingListenSource = null;
    private volatile boolean listening = false;
    private volatile boolean handledThisSession = false;
    private final StringBuilder sessionText = new StringBuilder();
    private String lastPartial = "";
    private int sessionGen = 0;
    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private ToneGenerator toneGenerator;

    public static void preload(Context ctx) {
        try {
            Intent i = new Intent(ctx, VoiceService.class);
            i.setAction(ACTION_PRELOAD);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Throwable t) {
            Log.w(TAG, "preload start failed, fallback", t);
            try {
                Intent i = new Intent(ctx, VoiceService.class);
                i.setAction(ACTION_PRELOAD);
                ctx.startService(i);
            } catch (Throwable ignored) {}
        }
    }
    public static void startListening(Context ctx, String source) {
        try {
            Intent i = new Intent(ctx, VoiceService.class);
            i.setAction(ACTION_START_LISTEN);
            i.putExtra(EXTRA_SOURCE, source);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Throwable t) {
            Log.e(TAG, "startListening failed", t);
            try {
                Intent i = new Intent(ctx, VoiceService.class);
                i.setAction(ACTION_START_LISTEN);
                i.putExtra(EXTRA_SOURCE, source);
                ctx.startService(i);
            } catch (Throwable ignored) {}
        }
    }

    private static final String CH_ID = "va_voice";
    private static final int NOTIF_ID = 1001;

    @Override
    public void onCreate() {
        super.onCreate();
        router = new CommandRouter(this);
        overlay = new OverlayUi(this);
        ensureForeground();
        initTts();
        broadcastStatus("idle", "Сервис готов");
        Log.i(TAG, "VoiceService onCreate");
    }

    private void ensureForeground() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) {
                    NotificationChannel ch = new NotificationChannel(CH_ID, "Голосовой помощник", NotificationManager.IMPORTANCE_LOW);
                    ch.setDescription("Голосовой помощник");
                    nm.createNotificationChannel(ch);
                }
                Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? new Notification.Builder(this, CH_ID)
                        : new Notification.Builder(this);
                Notification n = b.setContentTitle("Голосовой помощник")
                        .setContentText("Слушает команды")
                        .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                        .setOngoing(true)
                        .build();
                startForeground(NOTIF_ID, n);
            }
        } catch (Throwable t) {
            Log.w(TAG, "startForeground failed", t);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        Log.i(TAG, "onStartCommand action=" + action);
        if (ACTION_PRELOAD.equals(action)) {
            Log.i(TAG, "PRELOAD requested");
            preloadModelAsync();
            return START_NOT_STICKY;
        }
        if (ACTION_STOP_LISTEN.equals(action)) {
            pendingListenSource = null;
            stopListeningInternal("stop");
            if (!handledThisSession) {
                handledThisSession = true;
                broadcastStatus("idle", "Остановлено");
                scheduleAutoClose("stopped");
            }
            return START_NOT_STICKY;
        }
        if (!ACTION_START_LISTEN.equals(action)) {
            // Не запускаем микрофон по null-intent после перезапуска процесса системой.
            stopSelf();
            return START_NOT_STICKY;
        }
        String source = intent.getStringExtra(EXTRA_SOURCE);
        handledThisSession = false;
        cancelAutoClose();
        showOverlay("loading_model", "Подготовка...");
        ensureModelAndListen(source);
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        pendingListenSource = null;
        stopListeningInternal("destroy");
        cancelAutoClose();
        if (overlay != null) overlay.hide();
        try { stopForeground(true); } catch (Throwable ignored) {}
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) {}
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void initTts() {
        try {
            tts = new TextToSpeech(getApplicationContext(), status -> {
                ttsReady = (status == TextToSpeech.SUCCESS);
                if (ttsReady) {
                    try {
                        int r = tts.setLanguage(new Locale("ru", "RU"));
                        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                            Log.w(TAG, "TTS RU not supported, result=" + r);
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "TTS setLanguage failed", t);
                    }
                }
                Log.i(TAG, "TTS ready=" + ttsReady);
            });
        } catch (Throwable t) {
            Log.e(TAG, "TTS init failed", t);
        }
    }

    private void speak(String text) {
        broadcastStatus(listening ? "listening" : "handled", text);
        if (ttsReady && tts != null && text != null) {
            try {
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "va_" + System.currentTimeMillis());
            } catch (Throwable t) {
                Log.w(TAG, "TTS speak failed", t);
            }
        } else {
            main.post(() -> Toast.makeText(getApplicationContext(), text, Toast.LENGTH_SHORT).show());
        }
    }

    private void preloadModelAsync() {
        File modelDir = findModelDir();
        if (modelDir == null) {
            Log.w(TAG, "Preload: model dir not found");
            stopSelf();
            return;
        }
        final String path = modelDir.getAbsolutePath();
        if (model != null && path.equals(modelPathLoaded)) {
            Log.i(TAG, "Preload: model already loaded");
            stopSelf();
            return;
        }
        if (!loadingModel.compareAndSet(false, true)) {
            Log.i(TAG, "Preload: already loading");
            return;
        }
        new Thread(() -> {
            try {
                Log.i(TAG, "Preload: loading Vosk model from " + path);
                Model m = new Model(path);
                model = m;
                modelPathLoaded = path;
                Log.i(TAG, "Preload: model loaded");
            } catch (Throwable t) {
                Log.e(TAG, "Preload: model load failed", t);
            } finally {
                loadingModel.set(false);
                main.post(() -> {
                    String pending = pendingListenSource;
                    if (pending != null) {
                        pendingListenSource = null;
                        if (model != null) {
                            Log.i(TAG, "Starting queued listen after preload, source=" + pending);
                            startRecognizer();
                        } else if (!handledThisSession) {
                            handledThisSession = true;
                            broadcastStatus("error", "Ошибка загрузки модели");
                            scheduleAutoClose("preload_failed", false);
                        }
                        return;
                    }
                    if (!listening) {
                        try { stopForeground(true); } catch (Throwable ignored) {}
                        stopSelf();
                    }
                });
            }
        }, "vosk-model-preload").start();
    }

    private void ensureModelAndListen(String source) {
        if (listening) {
            broadcastStatus("listening", "Уже слушаю...");
            return;
        }
        File modelDir = findModelDir();
        if (modelDir == null) {
            String msg = "Модель Vosk не найдена. Скопируйте vosk-model-small-ru-0.22 в " +
                    getFilesDir().getAbsolutePath() + "/model или на /sdcard/.";
            Log.e(TAG, msg);
            broadcastStatus("no_model", msg);
            speakPlain("Модель распознавания не найдена.");
            scheduleAutoClose("no_model");
            return;
        }
        final String path = modelDir.getAbsolutePath();
        if (model != null && path.equals(modelPathLoaded)) {
            startRecognizer();
            return;
        }
        if (!loadingModel.compareAndSet(false, true)) {
            // Модель уже грузится (например, после BOOT_COMPLETED).
            // Запоминаем нажатие и стартуем прослушивание сразу после загрузки.
            pendingListenSource = source;
            broadcastStatus("loading_model", "Модель загружается...");
            Log.i(TAG, "Listen queued until model loaded, source=" + source);
            return;
        }
        broadcastStatus("loading_model", "Загрузка модели...");
        new Thread(() -> {
            try {
                if (model != null) {
                    try { model.close(); } catch (Throwable ignored) {}
                    model = null;
                }
                Log.i(TAG, "Loading Vosk model from " + path);
                model = new Model(path);
                modelPathLoaded = path;
                Log.i(TAG, "Model loaded");
                main.post(this::startRecognizer);
            } catch (Throwable t) {
                Log.e(TAG, "Model load failed", t);
                pendingListenSource = null;
                broadcastStatus("error", "Ошибка загрузки модели: " + t.getMessage());
                speakPlain("Ошибка загрузки модели.");
                scheduleAutoClose("model_error");
            } finally {
                loadingModel.set(false);
            }
        }, "vosk-model-load").start();
    }

    private File findModelDir() {
        String[] candidates = new String[] {
                new File(getFilesDir(), "model").getAbsolutePath(),
                "/sdcard/vosk-model-small-ru-0.22",
                "/sdcard/vosk-model-small-ru",
                "/sdcard/vosk-model-ru",
                "/sdcard/Download/vosk-model-small-ru-0.22",
                "/storage/emulated/0/vosk-model-small-ru-0.22",
                "/data/local/tmp/vosk-model-small-ru-0.22"
        };
        for (String p : candidates) {
            File f = new File(p);
            if (isModelDir(f)) return f;
        }
        File[] kids = getFilesDir().listFiles();
        if (kids != null) {
            for (File k : kids) {
                if (k.isDirectory() && isModelDir(k)) return k;
                if (k.isDirectory()) {
                    File nested = new File(k, "model");
                    if (isModelDir(nested)) return nested;
                }
            }
        }
        return null;
    }

    private boolean isModelDir(File f) {
        if (f == null || !f.isDirectory()) return false;
        return new File(f, "conf").exists() || new File(f, "am").exists()
                || new File(f, "mfcc.conf").exists() || new File(f, "model.conf").exists()
                || new File(f, "graph").exists() || new File(f, "ivector").exists();
    }

    private void ensureAudio() {
        if (audioManager == null) {
            audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        }
        if (toneGenerator == null) {
            try {
                toneGenerator = new ToneGenerator(AudioManager.STREAM_MUSIC, 80);
            } catch (Throwable t) {
                Log.w(TAG, "ToneGenerator init failed", t);
            }
        }
    }

    private void playStartBeep() {
        try {
            ensureAudio();
            if (toneGenerator != null) {
                toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP, 150);
            }
        } catch (Throwable t) {
            Log.w(TAG, "playStartBeep failed", t);
        }
    }

    private void requestDucking() {
        try {
            ensureAudio();
            if (audioManager == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build();
                audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(attrs)
                        .setAcceptsDelayedFocusGain(false)
                        .setWillPauseWhenDucked(false)
                        .setOnAudioFocusChangeListener(fc -> Log.i(TAG, "audioFocusChange=" + fc))
                        .build();
                int r = audioManager.requestAudioFocus(audioFocusRequest);
                Log.i(TAG, "requestDucking result=" + r);
            } else {
                int r = audioManager.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
                Log.i(TAG, "requestDucking(legacy) result=" + r);
            }
        } catch (Throwable t) {
            Log.w(TAG, "requestDucking failed", t);
        }
    }

    private void abandonDucking() {
        try {
            if (audioManager == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (audioFocusRequest != null) {
                    audioManager.abandonAudioFocusRequest(audioFocusRequest);
                    audioFocusRequest = null;
                    Log.i(TAG, "abandonDucking");
                }
            } else {
                audioManager.abandonAudioFocus(null);
            }
        } catch (Throwable t) {
            Log.w(TAG, "abandonDucking failed", t);
        }
    }

    private void startRecognizer() {
        pendingListenSource = null;
        if (model == null) {
            broadcastStatus("error", "Модель не загружена");
            scheduleAutoClose("no_model_loaded");
            return;
        }
        stopListeningInternal(null);
        cancelAutoClose();
        handledThisSession = false;
        sessionText.setLength(0);
        lastPartial = "";
        final int gen = sessionGen;
        try {
            Recognizer rec;
            if (USE_GRAMMAR) {
                try {
                    rec = new Recognizer(model, SAMPLE_RATE, GrammarPhrases.buildJson());
                    Log.i(TAG, "Recognizer with grammar, phrases=" + GrammarPhrases.count());
                } catch (Throwable gt) {
                    Log.w(TAG, "Grammar recognizer failed, fallback to free recognition", gt);
                    rec = new Recognizer(model, SAMPLE_RATE);
                }
            } else {
                rec = new Recognizer(model, SAMPLE_RATE);
            }
            rec.setWords(true);
            speechService = new SpeechService(rec, SAMPLE_RATE);
            requestDucking();
            playStartBeep();
            boolean started = speechService.startListening(new RecognitionListener() {
                @Override public void onPartialResult(String hypothesis) {
                    if (gen != sessionGen) return;
                    handlePartial(hypothesis);
                }

                @Override public void onResult(String hypothesis) {
                    if (gen != sessionGen) return;
                    handleSegment(hypothesis);
                }

                @Override public void onFinalResult(String hypothesis) {
                    if (gen != sessionGen) return;
                    handleFinal(hypothesis);
                }

                @Override public void onError(Exception exception) {
                    if (gen != sessionGen) return;
                    handleRecognizerError(exception);
                }

                @Override public void onTimeout() {
                    if (gen != sessionGen) return;
                    handleRecognizerTimeout();
                }
            });
            if (!started) throw new IllegalStateException("SpeechService не запущен");
            listening = true;
            broadcastStatus("listening", "Слушаю... Говорите команду.");
            speakPlain("Слушаю");
            Log.i(TAG, "Recognizer started");
            main.removeCallbacks(autoStop);
            main.postDelayed(autoStop, LISTEN_TIMEOUT_MS);
        } catch (Throwable t) {
            Log.e(TAG, "startRecognizer failed", t);
            listening = false;
            abandonDucking();
            handledThisSession = true;
            broadcastStatus("error", "Ошибка микрофона/распознавания: " + t.getMessage());
            speakPlain("Ошибка микрофона.");
            scheduleAutoClose("start_error");
        }
    }

    private final Runnable autoStop = () -> {
        if (listening) {
            Log.i(TAG, "Auto-stop listening timeout");
            stopListeningInternal("timeout");
            if (!handledThisSession) {
                finishSession("timeout");
            }
        }
    };

    private final Runnable settleRunnable = () -> {
        if (handledThisSession) return;
        Log.i(TAG, "Silence detected, finishing session");
        stopListeningInternal("settled");
        finishSession("settled");
    };

    private void scheduleSettle() {
        main.removeCallbacks(settleRunnable);
        main.postDelayed(settleRunnable, RESULT_SETTLE_MS);
    }

    private final Runnable autoCloseRunnable = () -> {
        Log.i(TAG, "Auto-close overlay");
        if (overlay != null) overlay.hide();
        broadcastStatus("idle", "Готово");
        stopSelf();
    };

    private void scheduleAutoClose(String reason) {
        scheduleAutoClose(reason, false);
    }

    private void scheduleAutoClose(String reason, boolean success) {
        main.removeCallbacks(autoCloseRunnable);
        long delay = success ? AUTO_CLOSE_OK_MS : AUTO_CLOSE_ERR_MS;
        main.postDelayed(autoCloseRunnable, delay);
        Log.i(TAG, "Scheduled auto-close in " + delay + "ms (" + reason + ")");
    }


    private void cancelAutoClose() {
        main.removeCallbacks(autoCloseRunnable);
    }

    private void stopListeningInternal(String reason) {
        sessionGen++;
        main.removeCallbacks(autoStop);
        main.removeCallbacks(settleRunnable);
        try {
            if (speechService != null) {
                speechService.stop();
                speechService.shutdown();
            }
        } catch (Throwable t) {
            Log.w(TAG, "stopListeningInternal", t);
        }
        speechService = null;
        boolean was = listening;
        listening = false;
        if (was) abandonDucking();
        if (reason != null && was) {
            Log.i(TAG, "Listening stopped: " + reason);
        }
    }

    private void handlePartial(String hypothesis) {
        if (handledThisSession || !listening) return;
        String text = extractText(hypothesis, "partial");
        if (text == null || text.isEmpty()) return;
        if (text.equals(lastPartial)) return;
        lastPartial = text;
        Log.i(TAG, "Partial: " + text);
        broadcastStatus("listening", text);
        // Пока пользователь говорит, откладываем выполнение: иначе короткая
        // пауза после «открой» обрежет «водительское окно».
        scheduleSettle();
    }

    private void handleSegment(String hypothesis) {
        if (handledThisSession) return;
        String text = extractText(hypothesis, "text");
        if (text == null || text.isEmpty()) return;
        Log.i(TAG, "Segment: " + text);
        appendSessionText(text);
        lastPartial = "";
        broadcastStatus("result", sessionText.toString());
        scheduleSettle();
    }

    private void handleFinal(String hypothesis) {
        stopListeningInternal("final");
        if (handledThisSession) return;
        String text = extractText(hypothesis, "text");
        if (text != null && !text.isEmpty()) {
            Log.i(TAG, "FinalResult: " + text);
            appendSessionText(text);
        }
        finishSession("final");
    }

    private void handleRecognizerError(Exception exception) {
        Log.e(TAG, "Recognizer error", exception);
        stopListeningInternal("error");
        if (handledThisSession) return;
        if (composeSessionText().isEmpty()) {
            handledThisSession = true;
            broadcastStatus("error", "Ошибка распознавания: " + exception.getMessage());
            speakPlain("Ошибка распознавания");
            scheduleAutoClose("error", false);
        } else {
            finishSession("error");
        }
    }

    private void handleRecognizerTimeout() {
        Log.i(TAG, "Recognizer timeout");
        stopListeningInternal("timeout");
        if (handledThisSession) return;
        finishSession("timeout");
    }

    private void appendSessionText(String text) {
        String cur = text == null ? "" : text.trim();
        if (cur.isEmpty()) return;
        String existing = sessionText.toString();
        if (!existing.isEmpty() && existing.endsWith(cur)) return;
        if (sessionText.length() > 0) sessionText.append(' ');
        sessionText.append(cur);
    }

    private String composeSessionText() {
        StringBuilder sb = new StringBuilder(sessionText.toString().trim());
        String p = lastPartial == null ? "" : lastPartial.trim();
        if (!p.isEmpty()) {
            String cur = sb.toString();
            if (cur.isEmpty()) {
                sb.append(p);
            } else if (p.startsWith(cur)) {
                sb.setLength(0);
                sb.append(p);
            } else if (!cur.endsWith(p)) {
                sb.append(' ').append(p);
            }
        }
        return sb.toString().trim();
    }

    private void finishSession(String reason) {
        if (handledThisSession) return;
        handledThisSession = true;
        main.removeCallbacks(autoStop);
        main.removeCallbacks(settleRunnable);
        String text = composeSessionText();
        sessionText.setLength(0);
        lastPartial = "";
        Log.i(TAG, "Session finished (" + reason + "): " + text);
        if (text.isEmpty()) {
            broadcastStatus("error", "Команда не распознана");
            speakPlain("Команда не распознана");
            scheduleAutoClose("empty_" + reason, false);
            return;
        }
        broadcastStatus("result", text);
        try {
            CommandRouter.Result r = router.handle(text, this::speakPlain);
            if (r != null && r.handled) {
                String reply = r.reply != null ? r.reply : "Выполнено";
                broadcastStatus("handled", reply);
                speakPlain(reply);
                scheduleAutoClose("handled_" + reason, true);
            } else {
                String reply = (r != null && r.reply != null) ? r.reply : ("Команда не распознана: " + text);
                broadcastStatus("error", reply);
                speakPlain("Команда не выполнена");
                scheduleAutoClose("not_handled_" + reason, false);
            }
        } catch (Throwable t) {
            Log.e(TAG, "handleRecognized failed", t);
            broadcastStatus("error", "Ошибка команды: " + t.getMessage());
            speakPlain("Ошибка команды");
            scheduleAutoClose("cmd_error_" + reason, false);
        }
    }

    private void speakPlain(String text) {
        if (text == null) return;
        if (ttsReady && tts != null) {
            try {
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "va_" + System.currentTimeMillis());
            } catch (Throwable t) {
                Log.w(TAG, "TTS speak failed", t);
            }
        } else {
            main.post(() -> Toast.makeText(getApplicationContext(), text, Toast.LENGTH_SHORT).show());
        }
    }

    private void showOverlay(String state, String text) {
        if (overlay != null) {
            overlay.show(state, text);
        }
    }

    private String extractText(String json, String key) {
        if (json == null) return null;
        try {
            JSONObject o = new JSONObject(json);
            String v = o.optString(key, "").trim();
            return v;
        } catch (Throwable t) {
            return json.trim();
        }
    }

    private void broadcastStatus(String state, String text) {
        try {
            Intent i = new Intent(ACTION_STATUS);
            i.putExtra(EXTRA_STATE, state);
            i.putExtra(EXTRA_TEXT, text);
            i.setPackage(getPackageName());
            sendBroadcast(i);
        } catch (Throwable ignored) {}
        // Overlay (works on top of other apps)
        try {
            if (overlay != null) {
                if ("idle".equals(state)) {
                    // idle не должен возвращать оверлей после его закрытия
                    overlay.hide();
                } else {
                    overlay.show(state, text);
                }
            }
        } catch (Throwable ignored) {}
        // Compatibility broadcasts for panel/voice-light controllers (best-effort).
        try {
            String action = null;
            if ("listening".equals(state) || "loading_model".equals(state)) action = "com.tencent.speech.state.listening";
            else if ("result".equals(state) || "handled".equals(state)) action = "com.tencent.speech.state.thinking";
            else if ("idle".equals(state)) action = "com.tencent.speech.state.idle";
            else if ("error".equals(state) || "no_model".equals(state)) action = "com.tencent.speech.state.error";
            if (action != null) {
                Intent s2 = new Intent(action);
                s2.putExtra(EXTRA_STATE, state);
                s2.putExtra(EXTRA_TEXT, text);
                sendBroadcast(s2);
            }
            Intent reg = new Intent("com.tencent.register.action");
            reg.putExtra("state", state);
            reg.putExtra("text", text);
            sendBroadcast(reg);
        } catch (Throwable ignored) {}
        Log.i(TAG, "[" + state + "] " + text);
    }
}
