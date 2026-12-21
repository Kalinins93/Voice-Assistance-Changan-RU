package com.changan.carctl;

import android.net.Credentials;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.IBinder;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.Locale;

/**
 * Root daemon: listens on abstract LocalSocket "changan_carctl" and executes car_service
 * property get/set commands on behalf of whitelisted UIDs (ChanganVoice).
 *
 * Protocol (one command per connection, UTF-8 text line):
 *   ping
 *   get <svc> <propHex> <areaHex>
 *   setint <svc> <propHex> <areaHex> <value>
 *   setbool <svc> <propHex> <areaHex> <0|1>
 *   setfloat <svc> <propHex> <areaHex> <value>
 *   window <fl|fr|rl|rr|left|right|front|rear|all> <open|close|0-100>
 *   sunroof <open|close|tilt|stop>
 *   shade <open|close>
 *   ac <on|off|toggle>
 *   auto <on|off|toggle>
 *   recirc <in|out|auto|toggle>
 *   fan <up|down|0-8>
 *   temp <driver|passenger|front> <up|down|18-32|valueC>
 *
 * Response: "OK ..." or "ERR ...\n"
 */
public final class CarDaemon {
    private static final String SOCKET_NAME = "changan_carctl";
    private static final int UID_ROOT = 0;
    private static final int UID_SHELL = 2000;
    private static final int UID_VOICE = 10084; // com.changan.voiceassistant (verified)

    // Car property IDs / areas (from dumpsys car_service + WT_VehicleSetting/aiservice smali)
    private static final int PROP_WINDOW_POS = 0x13400bc0;
    private static final int PROP_SUNROOF = 0x2140f036;
    private static final int PROP_SUNSHADE = 0x2140f037;
    private static final int AREA_GLOBAL = 0x1000000;
    private static final int PROP_HVAC_AC_ON = 0x15400505;
    private static final int PROP_HVAC_AUTO_ON = 0x1540050a;
    private static final int PROP_HVAC_RECIRC = 0x15400508;
    private static final int PROP_HVAC_FAN_ADJUST = 0x25401908;
    private static final int PROP_HVAC_FAN_DIR = 0x15400501;
    private static final int PROP_HVAC_TEMP_SET = 0x15600503;
    private static final int PROP_HVAC_POWER_ON = 0x15400510;
    private static final int PROP_HVAC_DEFROSTER = 0x13400504;
    private static final int AREA_HVAC_FRONT = 0x4000;
    private static final int AREA_HVAC_REAR = 0x8000;
    private static final int AREA_SEAT_DRIVER = 0x1000;
    private static final int AREA_SEAT_PASS = 0x2000;

    // values
    private static final int HVAC_OFF = 1;
    private static final int HVAC_ON = 2;
    private static final int HVAC_REQUEST = 3;
    private static final int FAN_ADJUST_UP = 9;
    private static final int FAN_ADJUST_DOWN = 10;
    private static final int SUNROOF_OPEN = -2;
    private static final int SUNROOF_CLOSE = -1;
    private static final int SUNROOF_TILT = 0x65;
    private static final int SUNROOF_STOP = 0x66;
    private static final int SHADE_OPEN = 0x64;  // POS_DOWN
    private static final int SHADE_CLOSE = 0;     // POS_UP

    private volatile IBinder carService;
    private volatile IBinder hvac;
    private volatile IBinder cabin;

    public static void main(String[] args) throws Exception {
        new CarDaemon().run();
    }

    private void run() throws Exception {
        log("starting daemon on abstract socket " + SOCKET_NAME);
        LocalServerSocket server = new LocalServerSocket(SOCKET_NAME);
        log("listening");
        while (true) {
            LocalSocket client = null;
            try {
                client = server.accept();
                handleClient(client);
            } catch (Throwable t) {
                log("accept/handle err: " + t);
            } finally {
                try { if (client != null) client.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private void handleClient(LocalSocket client) {
        String resp;
        String cmd = "";
        try {
            Credentials creds = client.getPeerCredentials();
            int uid = creds.getUid();
            int pid = creds.getPid();
            BufferedReader br = new BufferedReader(new InputStreamReader(client.getInputStream(), "UTF-8"));
            BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(client.getOutputStream(), "UTF-8"));
            cmd = br.readLine();
            if (cmd == null) cmd = "";
            cmd = cmd.trim();
            if (!isUidAllowed(uid)) {
                resp = "ERR denied uid=" + uid + " pid=" + pid;
                log(resp + " cmd=" + cmd);
            } else {
                log("uid=" + uid + " pid=" + pid + " cmd=" + cmd);
                resp = execute(cmd);
                log("resp=" + resp);
            }
            bw.write(resp);
            bw.write("\n");
            bw.flush();
        } catch (Throwable t) {
            log("client err cmd=" + cmd + " : " + t);
        }
    }

    private boolean isUidAllowed(int uid) {
        return uid == UID_ROOT || uid == UID_SHELL || uid == UID_VOICE;
    }

    private synchronized void ensureBinders() throws Exception {
        if (carService == null) carService = CarBridge.getService("car_service");
        if (carService == null) throw new IllegalStateException("car_service not found");
        if (hvac == null) hvac = CarBridge.getCarService(carService, "hvac");
        if (cabin == null) cabin = CarBridge.getCarService(carService, "cabin");
    }

    private IBinder svc(String name) throws Exception {
        ensureBinders();
        String n = name.toLowerCase(Locale.US);
        if ("hvac".equals(n)) return hvac;
        if ("cabin".equals(n)) return cabin;
        // fallback: resolve dynamically
        IBinder b = CarBridge.getCarService(carService, name);
        if (b == null) throw new IllegalStateException("service not found: " + name);
        return b;
    }

    private String execute(String cmdLine) {
        try {
            if (cmdLine.isEmpty()) return "ERR empty";
            String[] p = cmdLine.split("\\s+");
            String op = p[0].toLowerCase(Locale.US);
            if ("ping".equals(op)) return "OK pong";
            if ("get".equals(op)) return cmdGet(p);
            if ("setint".equals(op)) return cmdSetInt(p);
            if ("setbool".equals(op)) return cmdSetBool(p);
            if ("setfloat".equals(op)) return cmdSetFloat(p);
            if ("window".equals(op)) return cmdWindow(p);
            if ("sunroof".equals(op)) return cmdSunroof(p);
            if ("shade".equals(op) || "sunshade".equals(op) || "curtain".equals(op)) return cmdShade(p);
            if ("ac".equals(op)) return cmdAc(p);
            if ("auto".equals(op)) return cmdAuto(p);
            if ("recirc".equals(op)) return cmdRecirc(p);
            if ("fan".equals(op)) return cmdFan(p);
            if ("temp".equals(op)) return cmdTemp(p);
            if ("defrost".equals(op)) return cmdDefrost(p);
            return "ERR unknown_cmd " + op;
        } catch (Throwable t) {
            return "ERR " + t;
        }
    }

    private String cmdGet(String[] p) throws Exception {
        if (p.length < 4) return "ERR usage: get <svc> <propHex> <areaHex>";
        IBinder b = svc(p[1]);
        return CarBridge.getProperty(b, CarBridge.parseHex(p[2]), CarBridge.parseInt(p[3]));
    }
    private String cmdSetInt(String[] p) throws Exception {
        if (p.length < 5) return "ERR usage: setint <svc> <propHex> <areaHex> <value>";
        IBinder b = svc(p[1]);
        return CarBridge.setProperty(b, CarBridge.parseHex(p[2]), CarBridge.parseInt(p[3]), Integer.valueOf(CarBridge.parseInt(p[4])));
    }
    private String cmdSetBool(String[] p) throws Exception {
        if (p.length < 5) return "ERR usage: setbool <svc> <propHex> <areaHex> <0|1>";
        IBinder b = svc(p[1]);
        boolean v = !"0".equals(p[4]) && !"false".equalsIgnoreCase(p[4]);
        return CarBridge.setProperty(b, CarBridge.parseHex(p[2]), CarBridge.parseInt(p[3]), Boolean.valueOf(v));
    }
    private String cmdSetFloat(String[] p) throws Exception {
        if (p.length < 5) return "ERR usage: setfloat <svc> <propHex> <areaHex> <value>";
        IBinder b = svc(p[1]);
        return CarBridge.setProperty(b, CarBridge.parseHex(p[2]), CarBridge.parseInt(p[3]), Float.valueOf(Float.parseFloat(p[4])));
    }

    private String cmdWindow(String[] p) throws Exception {
        // window <pos> <open|close|0-100>
        if (p.length < 3) return "ERR usage: window <fl|fr|rl|rr|left|right|front|rear|all> <open|close|0-100>";
        int[] areas = windowAreas(p[1]);
        if (areas.length == 0) return "ERR unknown_window_pos " + p[1];
        int value;
        String a = p[2].toLowerCase(Locale.US);
        if ("open".equals(a)) value = 100;
        else if ("close".equals(a) || "closed".equals(a)) value = 0;
        else value = clamp(CarBridge.parseInt(a), 0, 100);
        IBinder b = svc("cabin");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < areas.length; i++) {
            String r = CarBridge.setProperty(b, PROP_WINDOW_POS, areas[i], Integer.valueOf(value));
            if (sb.length() > 0) sb.append(';');
            sb.append("area=0x").append(Integer.toHexString(areas[i])).append(':').append(r);
            if (r.startsWith("ERR")) return "ERR " + sb.toString();
        }
        return "OK window " + p[1] + " " + value + " " + sb.toString();
    }

    private int[] windowAreas(String pos) {
        String s = pos.toLowerCase(Locale.US);
        if ("fl".equals(s) || "front_left".equals(s) || "driver".equals(s)) return new int[]{0x10};
        if ("fr".equals(s) || "front_right".equals(s) || "passenger".equals(s)) return new int[]{0x40};
        if ("rl".equals(s) || "rear_left".equals(s)) return new int[]{0x100};
        if ("rr".equals(s) || "rear_right".equals(s)) return new int[]{0x400};
        if ("left".equals(s)) return new int[]{0x10, 0x100};
        if ("right".equals(s)) return new int[]{0x40, 0x400};
        if ("front".equals(s)) return new int[]{0x10, 0x40};
        if ("rear".equals(s)) return new int[]{0x100, 0x400};
        if ("all".equals(s)) return new int[]{0x10, 0x40, 0x100, 0x400};
        return new int[0];
    }

    private String cmdSunroof(String[] p) throws Exception {
        if (p.length < 2) return "ERR usage: sunroof <open|close|tilt|stop|0-100>";
        int value;
        String a = p[1].toLowerCase(Locale.US);
        if ("open".equals(a)) value = SUNROOF_OPEN;
        else if ("close".equals(a)) value = SUNROOF_CLOSE;
        else if ("tilt".equals(a) || "vent".equals(a)) value = SUNROOF_TILT;
        else if ("stop".equals(a)) value = SUNROOF_STOP;
        else value = CarBridge.parseInt(a);
        IBinder b = svc("cabin");
        String r = CarBridge.setProperty(b, PROP_SUNROOF, AREA_GLOBAL, Integer.valueOf(value));
        return r.startsWith("OK") ? "OK sunroof " + a + " " + r : r;
    }

    private String cmdShade(String[] p) throws Exception {
        if (p.length < 2) return "ERR usage: shade <open|close|0-100>";
        int value;
        String a = p[1].toLowerCase(Locale.US);
        if ("open".equals(a)) value = SHADE_OPEN;
        else if ("close".equals(a)) value = SHADE_CLOSE;
        else value = clamp(CarBridge.parseInt(a), 0, 100);
        IBinder b = svc("cabin");
        String r = CarBridge.setProperty(b, PROP_SUNSHADE, AREA_GLOBAL, Integer.valueOf(value));
        return r.startsWith("OK") ? "OK shade " + a + " " + r : r;
    }

    private String cmdAc(String[] p) throws Exception {
        if (p.length < 2) return "ERR usage: ac <on|off|toggle>";
        return toggleHvacBool(PROP_HVAC_AC_ON, AREA_HVAC_FRONT, p[1]);
    }
    private String cmdAuto(String[] p) throws Exception {
        if (p.length < 2) return "ERR usage: auto <on|off|toggle>";
        return toggleHvacBool(PROP_HVAC_AUTO_ON, AREA_HVAC_FRONT, p[1]);
    }

    private String toggleHvacBool(int prop, int area, String mode) throws Exception {
        IBinder b = svc("hvac");
        String m = mode.toLowerCase(Locale.US);
        if ("toggle".equals(m) || "request".equals(m)) {
            String r = CarBridge.setProperty(b, prop, area, Integer.valueOf(HVAC_REQUEST));
            return r.startsWith("OK") ? "OK toggle 0x" + Integer.toHexString(prop) + " " + r : r;
        }
        boolean wantOn = "on".equals(m) || "1".equals(m) || "true".equals(m);
        // read current
        String cur = CarBridge.getProperty(b, prop, area);
        boolean isOn = cur.contains("val=2 ") || cur.contains("val=2\n") || cur.endsWith("val=2");
        if (wantOn == isOn) return "OK already " + (isOn ? "on" : "off") + " (" + cur + ")";
        String r = CarBridge.setProperty(b, prop, area, Integer.valueOf(HVAC_REQUEST));
        return r.startsWith("OK") ? "OK " + m + " 0x" + Integer.toHexString(prop) + " " + r : r;
    }

    private String cmdRecirc(String[] p) throws Exception {
        if (p.length < 2) return "ERR usage: recirc <in|out|auto>";
        String a = p[1].toLowerCase(Locale.US);
        int v;
        if ("in".equals(a) || "inner".equals(a) || "inside".equals(a)) v = 0;
        else if ("out".equals(a) || "outer".equals(a) || "outside".equals(a)) v = 1;
        else if ("auto".equals(a)) v = 2;
        else v = CarBridge.parseInt(a);
        IBinder b = svc("hvac");
        String r = CarBridge.setProperty(b, PROP_HVAC_RECIRC, AREA_HVAC_FRONT, Integer.valueOf(v));
        return r.startsWith("OK") ? "OK recirc " + a + " " + r : r;
    }

    private String cmdFan(String[] p) throws Exception {
        if (p.length < 2) return "ERR usage: fan <up|down|0-8>";
        String a = p[1].toLowerCase(Locale.US);
        int v;
        if ("up".equals(a) || "inc".equals(a) || "+".equals(a)) v = FAN_ADJUST_UP;
        else if ("down".equals(a) || "dec".equals(a) || "-".equals(a)) v = FAN_ADJUST_DOWN;
        else v = CarBridge.parseInt(a); // 0=off 1..8 levels as per HvacPropertyValue
        IBinder b = svc("hvac");
        String r = CarBridge.setProperty(b, PROP_HVAC_FAN_ADJUST, AREA_HVAC_FRONT, Integer.valueOf(v));
        return r.startsWith("OK") ? "OK fan " + a + " " + r : r;
    }

    private String cmdTemp(String[] p) throws Exception {
        // temp <driver|passenger|front> <up|down|valueC>
        if (p.length < 3) return "ERR usage: temp <driver|passenger|front> <up|down|18-32>";
        int area = tempArea(p[1]);
        String a = p[2].toLowerCase(Locale.US);
        IBinder b = svc("hvac");
        if ("up".equals(a) || "+".equals(a) || "down".equals(a) || "-".equals(a)) {
            // read current
            String cur = CarBridge.getProperty(b, PROP_HVAC_TEMP_SET, area);
            Float curVal = parseFloatFromGet(cur);
            if (curVal == null) return "ERR cannot_read_temp " + cur;
            float delta = ("up".equals(a) || "+".equals(a)) ? 0.5f : -0.5f;
            float next = curVal.floatValue() + delta;
            if (next < 16f) next = 16f;
            if (next > 32f) next = 32f;
            String r = CarBridge.setProperty(b, PROP_HVAC_TEMP_SET, area, Float.valueOf(next));
            return r.startsWith("OK") ? "OK temp " + p[1] + " " + next + " " + r : r;
        }
        float val = Float.parseFloat(a.replace(',', '.'));
        if (val < 16f) val = 16f;
        if (val > 32f) val = 32f;
        String r = CarBridge.setProperty(b, PROP_HVAC_TEMP_SET, area, Float.valueOf(val));
        return r.startsWith("OK") ? "OK temp " + p[1] + " " + val + " " + r : r;
    }

    private int tempArea(String s) {
        String a = s.toLowerCase(Locale.US);
        if ("driver".equals(a) || "drv".equals(a) || "left".equals(a)) return AREA_SEAT_DRIVER;
        if ("passenger".equals(a) || "pass".equals(a) || "right".equals(a)) return AREA_SEAT_PASS;
        if ("rear".equals(a)) return AREA_HVAC_REAR; // 0x8000 (zone)
        return AREA_SEAT_DRIVER; // front/driver default
    }

    private String cmdDefrost(String[] p) throws Exception {
        // defrost <front|rear> <on|off>
        if (p.length < 3) return "ERR usage: defrost <front|rear> <on|off>";
        String w = p[1].toLowerCase(Locale.US);
        int area = ("rear".equals(w)) ? 2 : 1; // from dump: DEFROSTER areas 1,2
        boolean on = "on".equalsIgnoreCase(p[2]) || "1".equals(p[2]);
        IBinder b = svc("hvac");
        String r = CarBridge.setProperty(b, PROP_HVAC_DEFROSTER, area, Integer.valueOf(on ? HVAC_ON : HVAC_OFF));
        return r.startsWith("OK") ? "OK defrost " + w + " " + p[2] + " " + r : r;
    }

    private static Float parseFloatFromGet(String resp) {
        // "OK 0x15600503 area=4096 val=25.0 status=0 ts=0 (java.lang.Float)"
        if (resp == null) return null;
        int i = resp.indexOf("val=");
        if (i < 0) return null;
        int j = i + 4;
        int k = j;
        while (k < resp.length()) {
            char c = resp.charAt(k);
            if ((c >= '0' && c <= '9') || c == '-' || c == '.' ) { k++; } else break;
        }
        if (k == j) return null;
        try { return Float.valueOf(resp.substring(j, k)); } catch (Throwable t) { return null; }
    }

    private static int clamp(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }

    private static void log(String s) {
        System.out.println("[CarDaemon] " + s);
        System.out.flush();
    }
}
