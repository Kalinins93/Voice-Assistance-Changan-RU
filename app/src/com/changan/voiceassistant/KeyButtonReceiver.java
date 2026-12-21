package com.changan.voiceassistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import android.view.KeyEvent;

public class KeyButtonReceiver extends BroadcastReceiver {
    private static final String TAG = "ChanganVoice";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        Log.i(TAG, "recv action=" + action);

        if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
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

        if ("com.tencent.wecarspeech.vframework.WECARSPEECH_VFRAMEWORK_BROADCAST".equals(action)
                || "com.tencent.wecarspeech.Launch".equals(action)
                || "android.intent.action.VOICE_COMMAND".equals(action)
                || "android.intent.action.ASSIST".equals(action)
                || "android.speech.action.VOICE_SEARCH_HANDS_FREE".equals(action)
                || "android.speech.action.WEB_SEARCH".equals(action)
                || "com.incall.action.VOICE_WAKEUP".equals(action)) {
            // Overlay-only flow: no full-screen activity.
            VoiceService.startListening(context, action);
        }
    }
}
