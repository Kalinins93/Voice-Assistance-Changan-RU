package com.changan.voiceassistant;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private TextView statusDot;
    private TextView statusText;
    private TextView heardText;
    private TextView replyText;
    private TextView log;
    private TextView micButton;
    private TextView micLabel;
    private View ledBar;
    private TextView ledLabel;
    private LinearLayout statusPill;
    private final android.os.Handler uiHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable autoCloseRunnable = new Runnable() {
        @Override public void run() {
            appendLog("[UI] авто-закрытие через 10с");
            finish();
        }
    };

    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            if (!VoiceService.ACTION_STATUS.equals(intent.getAction())) return;
            String st = intent.getStringExtra(VoiceService.EXTRA_STATE);
            String tx = intent.getStringExtra(VoiceService.EXTRA_TEXT);
            applyState(st, tx);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0F1115"));
        int pad = dp(20);
        root.setPadding(pad, dp(14), pad, dp(14));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("Голосовой помощник");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(title, titleLp);

        TextView badge = new TextView(this);
        badge.setText("RU / offline");
        badge.setTextColor(Color.parseColor("#F5A623"));
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        badge.setPadding(dp(10), dp(5), dp(10), dp(5));
        badge.setBackground(makeBg(Color.parseColor("#2A2416"), dp(14), Color.parseColor("#6A531F"), 1));
        header.addView(badge);
        root.addView(header);

        TextView hint = new TextView(this);
        hint.setText("Vosk RU • слот com.changan.voiceassistant • модель: /sdcard/vosk-model-small-ru-0.22 или files/model");
        hint.setTextColor(Color.parseColor("#8B93A1"));
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setPadding(0, dp(4), 0, dp(10));
        root.addView(hint);

        // LED strip indicator (simulates panel ambient/voice light)
        LinearLayout ledRow = new LinearLayout(this);
        ledRow.setOrientation(LinearLayout.HORIZONTAL);
        ledRow.setGravity(Gravity.CENTER_VERTICAL);
        ledRow.setPadding(dp(12), dp(8), dp(12), dp(8));
        ledRow.setBackground(makeBg(Color.parseColor("#171A20"), dp(12), Color.parseColor("#2A2F3A"), 1));
        ledLabel = new TextView(this);
        ledLabel.setText("Подсветка панели: ожидание");
        ledLabel.setTextColor(Color.parseColor("#AEB6C5"));
        ledLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        ledRow.addView(ledLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        ledBar = new View(this);
        ledBar.setBackground(makeBg(Color.parseColor("#3A3F4A"), dp(6), 0, 0));
        LinearLayout.LayoutParams ledBarLp = new LinearLayout.LayoutParams(dp(260), dp(10));
        ledBarLp.leftMargin = dp(12);
        ledRow.addView(ledBar, ledBarLp);
        LinearLayout.LayoutParams ledRowLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ledRowLp.bottomMargin = dp(10);
        root.addView(ledRow, ledRowLp);

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.HORIZONTAL);
        main.setGravity(Gravity.TOP);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setGravity(Gravity.CENTER_HORIZONTAL);
        left.setPadding(dp(18), dp(18), dp(18), dp(18));
        left.setBackground(makeBg(Color.parseColor("#171A20"), dp(18), Color.parseColor("#2A2F3A"), 1));
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(dp(340), LinearLayout.LayoutParams.MATCH_PARENT);
        leftLp.rightMargin = dp(16);
        main.addView(left, leftLp);

        statusPill = new LinearLayout(this);
        statusPill.setOrientation(LinearLayout.HORIZONTAL);
        statusPill.setGravity(Gravity.CENTER_VERTICAL);
        statusPill.setPadding(dp(12), dp(7), dp(14), dp(7));
        statusPill.setBackground(makeBg(Color.parseColor("#232733"), dp(20), 0, 0));
        statusDot = new TextView(this);
        statusDot.setWidth(dp(10));
        statusDot.setHeight(dp(10));
        statusDot.setBackground(makeBg(Color.parseColor("#8B93A1"), dp(5), 0, 0));
        statusPill.addView(statusDot);
        statusText = new TextView(this);
        statusText.setText("Ожидание");
        statusText.setTextColor(Color.parseColor("#D6DBE5"));
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        statusText.setPadding(dp(10), 0, 0, 0);
        statusPill.addView(statusText);
        left.addView(statusPill);

        micButton = new TextView(this);
        micButton.setText("●");
        micButton.setTextColor(Color.parseColor("#1A1203"));
        micButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 56);
        micButton.setGravity(Gravity.CENTER);
        micButton.setBackground(makeBg(Color.parseColor("#F5A623"), dp(90), Color.parseColor("#FFCC66"), dp(2)));
        LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(dp(180), dp(180));
        micLp.topMargin = dp(24);
        micLp.bottomMargin = dp(14);
        left.addView(micButton, micLp);
        micButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                appendLog("[UI] старт прослушивания");
                cancelAutoClose();
                VoiceService.startListening(MainActivity.this, "ui_button");
            }
        });

        micLabel = new TextView(this);
        micLabel.setText("Нажмите, чтобы слушать");
        micLabel.setTextColor(Color.WHITE);
        micLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        micLabel.setGravity(Gravity.CENTER);
        left.addView(micLabel);

        TextView micSub = new TextView(this);
        micSub.setText("или используйте голосовую кнопку руля");
        micSub.setTextColor(Color.parseColor("#8B93A1"));
        micSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        micSub.setGravity(Gravity.CENTER);
        micSub.setPadding(0, dp(6), 0, dp(16));
        left.addView(micSub);

        Button btnStop = makeActionButton("Стоп");
        btnStop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                appendLog("[UI] стоп");
                Intent i = new Intent(MainActivity.this, VoiceService.class);
                i.setAction(VoiceService.ACTION_STOP_LISTEN);
                startService(i);
                applyState("idle", "Остановлено");
                scheduleAutoClose();
            }
        });
        left.addView(btnStop);

        Button btnOverlay = makeActionButton("Разрешить поверх окон");
        LinearLayout.LayoutParams ovLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ovLp.topMargin = dp(10);
        btnOverlay.setLayoutParams(ovLp);
        btnOverlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                requestOverlayPermission();
            }
        });
        left.addView(btnOverlay);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        main.addView(right, rightLp);

        heardText = makeCard(right, "Вы сказали", "—", true, false);
        replyText = makeCard(right, "Ответ помощника", "Готов к работе. Нажмите «Слушать» и скажите команду.", false, true);

        LinearLayout cmdPanel = new LinearLayout(this);
        cmdPanel.setOrientation(LinearLayout.VERTICAL);
        cmdPanel.setPadding(dp(16), dp(14), dp(16), dp(14));
        cmdPanel.setBackground(makeBg(Color.parseColor("#171A20"), dp(18), Color.parseColor("#2A2F3A"), 1));
        LinearLayout.LayoutParams cmdLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        cmdLp.topMargin = dp(12);
        right.addView(cmdPanel, cmdLp);

        TextView cmdTitle = new TextView(this);
        cmdTitle.setText("Команды (можно нажать для проверки)");
        cmdTitle.setTextColor(Color.WHITE);
        cmdTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        cmdTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        cmdPanel.addView(cmdTitle);

        addChips(cmdPanel, "Машина", new String[] {"Открой окно водителя", "Закрой все окна", "Открой люк", "Закрой шторку"});
        addChips(cmdPanel, "Климат и медиа", new String[] {"Включи климат", "Сделай теплее", "Включи радио", "Громче / Тише"});
        addChips(cmdPanel, "Приложения", new String[] {"Открой навигатор", "Открой камеру", "В навигаторе построй маршрут домой"});

        LinearLayout logPanel = new LinearLayout(this);
        logPanel.setOrientation(LinearLayout.VERTICAL);
        logPanel.setPadding(dp(12), dp(10), dp(12), dp(10));
        logPanel.setBackground(makeBg(Color.parseColor("#12151B"), dp(12), Color.parseColor("#242933"), 1));
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(110));
        logLp.topMargin = dp(10);
        cmdPanel.addView(logPanel, logLp);

        TextView logTitle = new TextView(this);
        logTitle.setText("Журнал");
        logTitle.setTextColor(Color.parseColor("#8B93A1"));
        logTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        logPanel.addView(logTitle);

        log = new TextView(this);
        log.setText("Готово. Нажмите «Слушать» или кнопку руля.");
        log.setTextColor(Color.parseColor("#AEB6C5"));
        log.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        ScrollView sv = new ScrollView(this);
        sv.addView(log);
        logPanel.addView(sv);

        LinearLayout.LayoutParams mainLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        mainLp.topMargin = dp(8);
        root.addView(main, mainLp);

        setContentView(root);
        applyState("idle", "Ожидание команды");
        ensureOverlayPermissionHint();
    }

    private void ensureOverlayPermissionHint() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            appendLog("[UI] Нужно разрешение: поверх других приложений (для работы поверх окон)");
            Toast.makeText(this, "Дайте разрешение \"Поверх других приложений\"", Toast.LENGTH_LONG).show();
        }
    }

    private void requestOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (!Settings.canDrawOverlays(this)) {
                try {
                    Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName()));
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(intent);
                } catch (Throwable t) {
                    appendLog("[ERR] overlay permission: " + t.getMessage());
                }
            } else {
                Toast.makeText(this, "Разрешение уже есть", Toast.LENGTH_SHORT).show();
                appendLog("[UI] Overlay permission already granted");
            }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleAutoListenIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(VoiceService.ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= 33) {
            // 0x4 = RECEIVER_NOT_EXPORTED
            registerReceiver(statusReceiver, f, null, null, 4);
        } else {
            registerReceiver(statusReceiver, f);
        }
        handleAutoListenIntent(getIntent());
    }

    private void handleAutoListenIntent(Intent intent) {
        if (intent == null) return;
        if (!intent.getBooleanExtra("autoListen", false)) return;
        String source = intent.getStringExtra("source");
        appendLog("[UI] автозапуск прослушивания (" + (source == null ? "intent" : source) + ")");
        VoiceService.startListening(this, source == null ? "ui_auto" : source);
        // consume flag to avoid repeated triggers on resume
        intent.removeExtra("autoListen");
        setIntent(intent);
    }

    @Override
    protected void onPause() {
        try { unregisterReceiver(statusReceiver); } catch (Throwable ignored) {}
        super.onPause();
    }

    private void scheduleAutoClose() {
        uiHandler.removeCallbacks(autoCloseRunnable);
        uiHandler.postDelayed(autoCloseRunnable, 10000);
    }

    private void cancelAutoClose() {
        uiHandler.removeCallbacks(autoCloseRunnable);
    }

    private void applyState(String st, String tx) {
        if (st == null) st = "idle";
        String lower = st.toLowerCase();
        if ("listening".equals(lower) || "loading_model".equals(lower) || "result".equals(lower)) {
            cancelAutoClose();
        } else if ("handled".equals(lower) || "error".equals(lower) || "no_model".equals(lower)) {
            scheduleAutoClose();
        }
        if ("listening".equals(lower)) {
            setStatus("Слушаю", "#2ECC71");
            setMic("#2ECC71", "#7EE2A8", "#06210F");
            setLed("#2ECC71", "Подсветка панели: слушает (зелёный)");
            micLabel.setText("Говорите команду...");
            if (!TextUtils.isEmpty(tx)) replyText.setText(tx);
        } else if ("loading_model".equals(lower)) {
            setStatus("Загрузка модели", "#F5A623");
            setMic("#F5A623", "#FFCC66", "#1A1203");
            setLed("#F5A623", "Подсветка панели: инициализация (янтарный)");
            micLabel.setText("Загрузка модели...");
            if (!TextUtils.isEmpty(tx)) replyText.setText(tx);
        } else if ("error".equals(lower) || "no_model".equals(lower)) {
            setStatus("Ошибка", "#E05A4F");
            setMic("#E05A4F", "#F08A82", "#FFFFFF");
            setLed("#E05A4F", "Подсветка панели: ошибка (красный)");
            micLabel.setText("Нажмите, чтобы попробовать снова");
            if (!TextUtils.isEmpty(tx)) replyText.setText(tx);
        } else if ("result".equals(lower)) {
            setStatus("Распознано", "#4DA3FF");
            setMic("#4DA3FF", "#8CC2FF", "#FFFFFF");
            setLed("#4DA3FF", "Подсветка панели: распознавание (синий)");
            micLabel.setText("Обработка команды...");
            if (!TextUtils.isEmpty(tx)) heardText.setText(tx);
        } else if ("handled".equals(lower)) {
            setStatus("Готово", "#2ECC71");
            setMic("#F5A623", "#FFCC66", "#1A1203");
            setLed("#35D0C7", "Подсветка панели: ответ (бирюзовый)");
            micLabel.setText("Нажмите, чтобы слушать");
            if (!TextUtils.isEmpty(tx)) replyText.setText(tx);
        } else {
            setStatus("Ожидание", "#8B93A1");
            setMic("#F5A623", "#FFCC66", "#1A1203");
            setLed("#3A3F4A", "Подсветка панели: ожидание");
            micLabel.setText("Нажмите, чтобы слушать");
            if (!TextUtils.isEmpty(tx) && !"Сервис запущен".equals(tx)) replyText.setText(tx);
        }
        if (!TextUtils.isEmpty(tx)) appendLog("[" + st + "] " + tx);
    }

    private void setStatus(String text, String color) {
        statusText.setText(text);
        statusDot.setBackground(makeBg(Color.parseColor(color), dp(5), 0, 0));
        statusPill.setBackground(makeBg(Color.parseColor("#232733"), dp(20), Color.parseColor(color), 1));
    }

    private void setMic(String fill, String stroke, String textColor) {
        micButton.setBackground(makeBg(Color.parseColor(fill), dp(90), Color.parseColor(stroke), dp(2)));
        micButton.setTextColor(Color.parseColor(textColor));
    }

    private void setLed(String color, String label) {
        ledBar.setBackground(makeBg(Color.parseColor(color), dp(6), 0, 0));
        ledLabel.setText(label);
        if ("#3A3F4A".equals(color)) {
            ledLabel.setTextColor(Color.parseColor("#AEB6C5"));
        } else {
            ledLabel.setTextColor(Color.parseColor(color));
        }
    }

    private TextView makeCard(LinearLayout parent, String label, String value, boolean big, boolean second) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(makeBg(Color.parseColor("#171A20"), dp(18), Color.parseColor("#2A2F3A"), 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (second) lp.topMargin = dp(12);
        parent.addView(card, lp);

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextColor(Color.parseColor("#8B93A1"));
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        card.addView(l);

        TextView v = new TextView(this);
        v.setText(value);
        v.setTextColor(Color.WHITE);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, big ? 24 : 16);
        v.setTypeface(Typeface.create(big ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        v.setPadding(0, dp(6), 0, 0);
        card.addView(v);
        return v;
    }

    private void addChips(LinearLayout parent, String label, String[] items) {
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextColor(Color.parseColor("#8B93A1"));
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        l.setPadding(0, dp(10), 0, dp(6));
        parent.addView(l);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        parent.addView(row);

        for (int i = 0; i < items.length; i++) {
            final String text = items[i];
            TextView chip = new TextView(this);
            chip.setText(text);
            chip.setTextColor(Color.parseColor("#E6E9EF"));
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            chip.setPadding(dp(10), dp(8), dp(10), dp(8));
            chip.setBackground(makeBg(Color.parseColor("#232733"), dp(12), Color.parseColor("#3A404D"), 1));
            chip.setMaxLines(1);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setClickable(true);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    heardText.setText(text);
                    appendLog("[UI] тест: " + text);
                    try {
                        CommandRouter.Result r = new CommandRouter(MainActivity.this).handle(text, null);
                        if (r != null && r.reply != null) {
                            replyText.setText(r.reply);
                            appendLog("[CMD] " + r.reply);
                        }
                    } catch (Throwable t) {
                        appendLog("[ERR] " + t.getMessage());
                    }
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            row.addView(chip, lp);
        }
    }

    private Button makeActionButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTextColor(Color.WHITE);
        b.setBackground(makeBg(Color.parseColor("#2A2F3A"), dp(12), Color.parseColor("#3A404D"), 1));
        b.setPadding(dp(24), dp(10), dp(24), dp(10));
        return b;
    }

    private void appendLog(String line) {
        if (log == null) return;
        CharSequence oldCs = log.getText();
        String old = oldCs == null ? "" : oldCs.toString();
        if (old.length() > 4000) old = old.substring(old.length() - 2500);
        log.setText(old + "\n" + line);
    }

    private GradientDrawable makeBg(int color, int radius, int strokeColor, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        if (strokeDp > 0) d.setStroke(dp(strokeDp), strokeColor);
        return d;
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics());
    }
}
