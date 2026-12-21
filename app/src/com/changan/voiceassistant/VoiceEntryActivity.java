package com.changan.voiceassistant;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/**
 * Невидимый вход для кнопки голоса на руле.
 *
 * Штатный com.wt.dual (Dual_CarInputService) по нажатию кнопки делает
 * startActivity с НЕЯВНЫМ интентом android.speech.action.VOICE_SEARCH_HANDS_FREE
 * ("launch default intent"). Кого система выберет обработчиком, тот и запустится.
 *
 * Поэтому мы объявляем ровно такую же активити, как у голосовых помощников:
 * прозрачная тема, ничего не рисует, сразу поднимает сервис (он покажет оверлей)
 * и закрывается.
 */
public class VoiceEntryActivity extends Activity {

    private static final String TAG = "ChanganVoice";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent intent = getIntent();
        String action = intent != null ? intent.getAction() : null;
        Log.i(TAG, "recv action=" + action + " (VoiceEntryActivity)");

        VoiceService.startListening(this, action != null ? action : "wheel_key");

        finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // На случай, если система успела показать активити до finish() в onCreate.
        finish();
    }
}
