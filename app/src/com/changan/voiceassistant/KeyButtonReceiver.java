package com.changan.voiceassistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;

public class KeyButtonReceiver extends BroadcastReceiver {
    private static final String TAG = "ChanganVoice";
    // После загрузки ГУ штатные сервисы могут рассылать voice-интенты.
    // Не поднимаем оверлей от таких фоновых запусков (кнопка руля идёт
    // через VoiceEntryActivity и grace-период не затрагивает).
    private static final long BOOT_GRACE_MS = 120_000L;
    private static final String PREFS = "va_boot";
    private static final String KEY_BOOT_AT = "boot_at";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        Log.i(TAG, "recv action=" + action);

        if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            rememberBoot(context);
            Log.i(TAG, "BOOT_COMPLETED -> preload voice model");
            VoiceService.preload(context);
            return;
        }

        if (Intent.ACTION_MEDIA_BUTTON.equals(action)) {
            KeyEvent ev = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
            if (ev != null && ev.getAction() != KeyEvent.ACTION_DOWN) return;
            VoiceService.startListening(context, "media_button");
            return;
        }

        // Только стандартные действия. Tencent/WeCarSpeech (WECARSPEECH_*,
        // Launch, com.incall.action.VOICE_WAKEUP) намеренно не слушаем:
        // они рассылаются при загрузке и открывали оверлей самопроизвольно.
        if ("android.intent.action.VOICE_COMMAND".equals(action)
                || "android.intent.action.ASSIST".equals(action)
                || "android.speech.action.VOICE_SEARCH_HANDS_FREE".equals(action)
                || "android.speech.action.WEB_SEARCH".equals(action)) {
            if (isBootGrace(context)) {
                Log.i(TAG, "ignore voice trigger during boot grace: " + action);
                return;
            }
            // Overlay-only flow: no full-screen activity.
            VoiceService.startListening(context, action);
        }
    }

    private static SharedPreferences prefs(Context ctx) {
        try {
            return ctx.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        } catch (Throwable t) {
            return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        }
    }

    private static void rememberBoot(Context ctx) {
        try {
            prefs(ctx).edit().putLong(KEY_BOOT_AT, SystemClock.elapsedRealtime()).apply();
        } catch (Throwable ignored) {}
    }

    private static boolean isBootGrace(Context ctx) {
        try {
            long bootAt = prefs(ctx).getLong(KEY_BOOT_AT, 0L);
            if (bootAt <= 0L) return false;
            long since = SystemClock.elapsedRealtime() - bootAt;
            // since < 0 — elapsedRealtime сбросился после ребута, а новый
            // BOOT_COMPLETED ещё не пришёл: это тоже загрузка.
            return since < BOOT_GRACE_MS;
        } catch (Throwable t) {
            return false;
        }
    }
}
