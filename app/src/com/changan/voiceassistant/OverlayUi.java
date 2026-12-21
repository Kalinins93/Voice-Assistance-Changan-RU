package com.changan.voiceassistant;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

public class OverlayUi {
    private final Context ctx;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private View root;
    private TextView stateDot;
    private TextView title;
    private TextView body;
    private TextView hint;
    private final Runnable autoHide = this::hide;

    public OverlayUi(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.wm = (WindowManager) this.ctx.getSystemService(Context.WINDOW_SERVICE);
    }

    public boolean canDraw() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return Settings.canDrawOverlays(ctx);
        }
        return true;
    }

    public void show(String state, String text) {
        main.post(() -> {
            if (!canDraw()) return;
            ensure();
            applyState(state, text);
            if (root.getVisibility() != View.VISIBLE) root.setVisibility(View.VISIBLE);
        });
    }

    public void showTerminal(String state, String text, long delayMs) {
        main.post(() -> {
            show(state, text);
            main.removeCallbacks(autoHide);
            main.postDelayed(autoHide, delayMs);
        });
    }

    public void hide() {
        main.post(() -> {
            main.removeCallbacks(autoHide);
            if (root != null) {
                try { wm.removeView(root); } catch (Throwable ignored) {}
                root = null;
            }
        });
    }

    public void touch() {
        main.post(() -> {
            // keep visible while active; cancel pending auto-hide
            main.removeCallbacks(autoHide);
        });
    }

    private void ensure() {
        if (root != null) return;
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setPadding(dp(14), dp(10), dp(16), dp(10));
        card.setBackground(makeBg(Color.parseColor("#EE171A20"), dp(22), Color.parseColor("#3A404D"), 1));
        card.setGravity(Gravity.CENTER_VERTICAL);

        stateDot = new TextView(ctx);
        stateDot.setWidth(dp(12));
        stateDot.setHeight(dp(12));
        stateDot.setBackground(makeBg(Color.parseColor("#8B93A1"), dp(6), 0, 0));
        card.addView(stateDot);

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setPadding(dp(12), 0, 0, 0);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        card.addView(textCol, textLp);

        title = new TextView(ctx);
        title.setText("Голосовой помощник");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textCol.addView(title);

        body = new TextView(ctx);
        body.setTextColor(Color.parseColor("#D7DDE8"));
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        body.setPadding(0, dp(2), 0, 0);
        body.setMaxLines(2);
        body.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(body);

        hint = new TextView(ctx);
        hint.setTextColor(Color.parseColor("#8B93A1"));
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        hint.setPadding(0, dp(2), 0, 0);
        hint.setMaxLines(1);
        hint.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(hint);

        root = card;
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                dp(420),
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(24);
        try {
            wm.addView(root, lp);
        } catch (Throwable t) {
            root = null;
        }
    }

    private void applyState(String state, String text) {
        if (root == null) return;
        String st = state == null ? "idle" : state.toLowerCase();
        String color = "#8B93A1";
        String label = "Ожидание";
        String h = "";
        if ("listening".equals(st)) { color = "#2ECC71"; label = "Слушаю"; h = "Говорите команду"; }
        else if ("loading_model".equals(st)) { color = "#F5A623"; label = "Загрузка модели"; h = "Подождите..."; }
        else if ("result".equals(st)) { color = "#4DA3FF"; label = "Распознано"; h = "Выполняю..."; }
        else if ("handled".equals(st)) { color = "#35D0C7"; label = "Готово"; h = "Закроется через 10 сек"; }
        else if ("error".equals(st) || "no_model".equals(st)) { color = "#E05A4F"; label = "Ошибка"; h = "Закроется через 10 сек"; }
        else if ("idle".equals(st)) { color = "#8B93A1"; label = "Готово"; h = "Закроется через 10 сек"; }
        stateDot.setBackground(makeBg(Color.parseColor(color), dp(6), 0, 0));
        title.setText(label);
        if (!TextUtils.isEmpty(text)) body.setText(text);
        else body.setText("Голосовой помощник");
        hint.setText(h);
        ((LinearLayout) root).setBackground(makeBg(Color.parseColor("#EE171A20"), dp(22), Color.parseColor(color), 2));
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
                ctx.getResources().getDisplayMetrics());
    }
}
