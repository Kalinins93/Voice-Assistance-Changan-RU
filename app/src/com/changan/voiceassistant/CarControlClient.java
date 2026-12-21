package com.changan.voiceassistant;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.util.Log;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;

/**
 * Client for root carctl daemon (abstract LocalSocket "changan_carctl").
 * Daemon runs as root init service and performs car_service binder calls.
 */
public class CarControlClient {
    private static final String TAG = "ChanganVoice";
    private static final String SOCKET_NAME = "changan_carctl";
    private static final int TIMEOUT_MS = 1500;

    public static class Result {
        public final boolean ok;
        public final String raw;
        public Result(boolean ok, String raw) { this.ok = ok; this.raw = raw; }
    }

    public Result send(String command) {
        LocalSocket s = new LocalSocket();
        try {
            s.connect(new LocalSocketAddress(SOCKET_NAME));
            try { s.setSoTimeout(TIMEOUT_MS); } catch (Throwable ignored) {}
            BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), "UTF-8"));
            BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
            bw.write(command);
            bw.write("\n");
            bw.flush();
            String line = br.readLine();
            if (line == null) line = "ERR empty_response";
            boolean ok = line.startsWith("OK");
            Log.i(TAG, "carctl cmd=" + command + " -> " + line);
            return new Result(ok, line);
        } catch (Throwable t) {
            Log.w(TAG, "carctl cmd=" + command + " failed: " + t);
            return new Result(false, "ERR " + t);
        } finally {
            try { s.close(); } catch (Throwable ignored) {}
        }
    }

    public boolean isAvailable() {
        Result r = send("ping");
        return r.ok;
    }
}
