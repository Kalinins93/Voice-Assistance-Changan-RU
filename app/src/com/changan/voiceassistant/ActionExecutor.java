package com.changan.voiceassistant;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.util.Log;

public class ActionExecutor {
    private static final String TAG = "ChanganVoice";
    private final Context ctx;

    public ActionExecutor(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    public void speakThen(ServiceCallback cb, String text) {
        if (cb != null) cb.onSpeak(text);
    }

    public boolean launchApp(String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            Intent i = pm.getLaunchIntentForPackage(pkg);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                Log.i(TAG, "launchApp " + pkg);
                return true;
            }
            Log.w(TAG, "launchApp no intent for " + pkg);
        } catch (Throwable t) {
            Log.e(TAG, "launchApp " + pkg, t);
        }
        return false;
    }

    public boolean launchComponent(String pkg, String cls) {
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName(pkg, cls));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            Log.i(TAG, "launchComponent " + pkg + "/" + cls);
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "launchComponent " + pkg + "/" + cls, t);
        }
        return false;
    }

    public void sendBroadcastAll(String action, String text) {
        sendBroadcastTo(null, action, text);
    }

    public void sendBroadcastTo(String pkg, String action, String text) {
        try {
            Intent i = new Intent(action);
            if (pkg != null) i.setPackage(pkg);
            if (text != null) {
                i.putExtra("text", text);
                i.putExtra("cmd", text);
                i.putExtra("command", text);
                i.putExtra("query", text);
                i.putExtra("keyword", text);
            }
            ctx.sendBroadcast(i);
            Log.i(TAG, "broadcast action=" + action + " pkg=" + pkg + " text=" + text);
        } catch (Throwable t) {
            Log.e(TAG, "broadcast " + action, t);
        }
    }

    public void sendBroadcastWithExtras(String pkg, String action, String text, String station) {
        try {
            Intent i = new Intent(action);
            if (pkg != null) i.setPackage(pkg);
            if (text != null) {
                i.putExtra("text", text);
                i.putExtra("cmd", text);
                i.putExtra("command", text);
                i.putExtra("query", text);
                i.putExtra("keyword", text);
            }
            if (station != null) i.putExtra("station", station);
            ctx.sendBroadcast(i);
            Log.i(TAG, "broadcast action=" + action + " pkg=" + pkg
                    + " station=" + station + " text=" + text);
        } catch (Throwable t) {
            Log.e(TAG, "broadcast " + action, t);
        }
    }

    public void startServiceAction(String pkg, String action, String text) {
        try {
            Intent i = new Intent(action);
            i.setPackage(pkg);
            if (text != null) {
                i.putExtra("text", text);
                i.putExtra("cmd", text);
                i.putExtra("command", text);
            }
            ctx.startService(i);
            Log.i(TAG, "startService action=" + action + " pkg=" + pkg);
        } catch (Throwable t) {
            Log.w(TAG, "startService failed " + pkg + " " + action + ": " + t);
        }
    }

    public void sendToAppWithText(String pkg, String text) {
        // generic "pass command to app" strategy: broadcast + service + launcher
        sendBroadcastTo(pkg, "com.changan.voiceassistant.action.APP_COMMAND", text);
        sendBroadcastTo(pkg, "android.intent.action.VOICE_COMMAND", text);
        startServiceAction(pkg, "com.changan.voiceassistant.action.APP_COMMAND", text);
        Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            launch.putExtra("voice_text", text);
            launch.putExtra("query", text);
            try { ctx.startActivity(launch); } catch (Throwable ignored) {}
        }
    }

    public interface ServiceCallback {
        void onSpeak(String text);
    }
}
