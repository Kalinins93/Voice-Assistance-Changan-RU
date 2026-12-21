package com.changan.carctl;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;

public final class CarCtlClient {
    public static void main(String[] args) throws Exception {
        String cmd = "ping";
        if (args.length > 0) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < args.length; i++) { if (i>0) sb.append(' '); sb.append(args[i]); }
            cmd = sb.toString();
        }
        LocalSocket s = new LocalSocket();
        try {
            s.connect(new LocalSocketAddress("changan_carctl"));
            s.setSoTimeout(3000);
            BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), "UTF-8"));
            BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
            bw.write(cmd); bw.write("\n"); bw.flush();
            String line = br.readLine();
            System.out.println(line);
        } finally {
            try { s.close(); } catch (Throwable ignored) {}
        }
    }
}
