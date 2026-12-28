package com.changan.voiceassistant;

import android.content.Context;
import android.media.AudioManager;
import android.util.Log;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class CommandRouter {
    private static final String TAG = "ChanganVoice";
    private final Context ctx;
    private final ActionExecutor ex;

    private final CarControlClient car;
    public CommandRouter(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.ex = new ActionExecutor(ctx);
        this.car = new CarControlClient();
    }

    public static class Result {
        public final boolean handled;
        public final String reply;
        public Result(boolean handled, String reply) {
            this.handled = handled;
            this.reply = reply;
        }
    }

    public Result handle(String rawText, ActionExecutor.ServiceCallback tts) {
        String t = normalize(rawText);
        Log.i(TAG, "CMD: " + t);
        if (t.isEmpty()) return new Result(false, "Я не расслышала команду.");

        // Named online radio station: "включи радио Европа Плюс", "включи DFM"
        Result station = tryRadioStation(t, tts);
        if (station != null) return station;

        // Pass-through: "в/на <приложение> ...", "открой ... и ..." with command payload
        Result pass = tryPassThrough(t, tts);
        if (pass != null) return pass;

        // Windows
        Result win = tryWindows(t, tts);
        if (win != null) return win;

        // Sunroof / curtain
        Result roof = trySunroof(t, tts);
        if (roof != null) return roof;

        // Climate
        Result climate = tryClimate(t, tts);
        if (climate != null) return climate;

        // Media / radio / volume
        Result media = tryMedia(t, tts);
        if (media != null) return media;

        // Apps / navigation / camera / settings
        Result app = tryApps(t, tts);
        if (app != null) return app;

        if (containsAny(t, "стоп", "отмена", "замолчи", "хватит")) {
            return new Result(true, "Хорошо.");
        }
        if (containsAny(t, "помощь", "что ты умеешь", "что умеешь", "команды")) {
            return new Result(true,
                    "Я умею: открывать и закрывать окна, люк и шторку, управлять климатом, " +
                    "включать радио и музыку, открывать приложения и передавать им команды.");
        }

        return new Result(false, "Команда не распознана: " + rawText);
    }

    /** Онлайн-станции WT Music: каноническое название и алиасы для распознавания. */
    private static final String[][] STATIONS = {
            {"Русское Радио", "русское радио", "русское"},
            {"DFM", "dfm", "дфм", "ди эф эм", "диэфэм", "д ф м"},
            {"Хит FM", "хит фм", "хит", "hit fm", "хит эф эм", "хитfm"},
            {"Дорожное радио", "дорожное радио", "дорожное", "дорога"},
            {"Шансон", "шансон", "радио шансон", "шансон радио"},
            {"Европа Плюс", "европа плюс", "европа", "европу плюс", "европу"},
            {"Радио Дача", "радио дача", "дача", "дачу", "радио дачу"},
            {"Юмор FM", "юмор фм", "юмор", "юмор fm", "юмор эф эм", "юморfm"},
            {"Комедия Радио", "комедия радио", "комедия", "комедию"},
            {"Новое Радио", "новое радио", "новое"},
            {"Маруся ФМ", "маруся фм", "маруся", "марусю", "маруся fm", "маруся эф эм"},
            {"Вести ФМ", "вести фм", "вести", "вести fm", "вести эф эм"}
    };

    private Result tryRadioStation(String t, ActionExecutor.ServiceCallback tts) {
        if (containsAny(t, "выключи", "отключи", "останови", "стоп", "пауза")) return null;
        String station = findStation(t);
        if (station == null) return null;
        ex.sendBroadcastWithExtras("com.wt.music",
                "com.changan.voiceassistant.action.PLAY_RADIO", t, station);
        String reply = "Включаю " + station + ".";
        Log.i(TAG, "radio station: " + station);
        speak(tts, reply);
        return new Result(true, "Радио: " + station);
    }

    private static String findStation(String t) {
        String padded = " " + t + " ";
        String best = null;
        int bestLen = 0;
        for (String[] station : STATIONS) {
            String canonical = station[0];
            for (int i = 1; i < station.length; i++) {
                String alias = station[i];
                if (alias.length() > bestLen && padded.contains(" " + alias + " ")) {
                    bestLen = alias.length();
                    best = canonical;
                }
            }
        }
        return best;
    }

    private Result tryPassThrough(String t, ActionExecutor.ServiceCallback tts) {
        // Examples: "в навигаторе построй маршрут домой", "открой музыку и включи relaxing"
        String appPkg = null;
        String payload = null;

        if (startsWithAny(t, "в навигаторе ", "в нави ", "навигатор ")) {
            appPkg = pickNavPackage();
            payload = stripPrefixes(t, "в навигаторе ", "в нави ", "навигатор ");
        } else if (startsWithAny(t, "в музыке ", "в плеере ")) {
            appPkg = "com.wt.music";
            payload = stripPrefixes(t, "в музыке ", "в плеере ");
        } else if (startsWithAny(t, "в радио ", "на радио ")) {
            appPkg = firstInstalled("com.changan.fmradio", "com.wt.media");
            payload = stripPrefixes(t, "в радио ", "на радио ");
        } else if (startsWithAny(t, "в настройках ")) {
            appPkg = firstInstalled("com.autopai.system.settings", "com.android.settings");
            payload = stripPrefixes(t, "в настройках ");
        } else if (startsWithAny(t, "поиск ", "найди ")) {
            appPkg = pickNavPackage();
            payload = t;
        } else if (containsAny(t, "маршрут до", "поехали в", "построй маршрут")) {
            appPkg = pickNavPackage();
            payload = t;
        }

        if (appPkg != null && payload != null && !payload.trim().isEmpty()) {
            final String p = appPkg;
            final String text = payload.trim();
            ex.sendToAppWithText(p, text);
            speak(tts, "Передаю команду в приложение.");
            return new Result(true, "Передано в " + p + ": " + text);
        }
        return null;
    }

    private Result tryWindows(String t, ActionExecutor.ServiceCallback tts) {
        boolean mentionsWindow = containsAny(t, "окно", "окна", "стекло", "стёкло");
        if (!mentionsWindow) return null;

        boolean open = containsAny(t, "открой", "опусти", "открыть", "опустить");
        boolean close = containsAny(t, "закрой", "подними", "закрыть", "поднять");
        if (open == close) return null; // ambiguous

        String pos = "all";
        if (containsAny(t, "водитель", "левое перед", "переднее левое")) pos = "fl";
        else if (containsAny(t, "пассажир", "правое перед", "переднее правое")) pos = "fr";
        else if (containsAny(t, "левое зад", "заднее левое")) pos = "rl";
        else if (containsAny(t, "правое зад", "заднее правое")) pos = "rr";
        else if (containsAny(t, "левое")) pos = "left";
        else if (containsAny(t, "правое")) pos = "right";
        else if (containsAny(t, "передние")) pos = "front";
        else if (containsAny(t, "задние")) pos = "rear";
        else if (containsAny(t, "все")) pos = "all";

        String action = open ? "OPEN_WINDOW" : "CLOSE_WINDOW";
        carControl(action, "window", pos, t);
        String reply = (open ? "Открываю " : "Закрываю ") + humanWindow(pos) + ".";
        speak(tts, reply);
        return new Result(true, reply);
    }

    private Result trySunroof(String t, ActionExecutor.ServiceCallback tts) {
        boolean mentionsRoof = containsAny(t, "люк", "панорам", "крыша", "крышу");
        boolean mentionsCurtain = containsAny(t, "шторк", "занавес", "солнцезащит");
        if (!mentionsRoof && !mentionsCurtain) return null;

        boolean open = containsAny(t, "открой", "опусти", "сдвинь", "открыть", "опустить");
        boolean close = containsAny(t, "закрой", "подними", "закрыть", "поднять");
        boolean tilt = containsAny(t, "приоткрой", "приподними", "вентиляц");
        if (!open && !close && !tilt) {
            // maybe "люк" means just open settings
            if (mentionsRoof) {
                ex.launchApp(firstInstalled("com.wt.vehiclesetting", "com.autopai.carcenter"));
                speak(tts, "Открываю настройки автомобиля.");
                return new Result(true, "Открыты настройки автомобиля");
            }
            return null;
        }

        String target = mentionsCurtain ? "curtain" : "sunroof";
        String action;
        if (tilt) action = "TILT_SUNROOF";
        else if (open) action = mentionsCurtain ? "OPEN_CURTAIN" : "OPEN_SUNROOF";
        else action = mentionsCurtain ? "CLOSE_CURTAIN" : "CLOSE_SUNROOF";

        carControl(action, target, "all", t);
        String reply;
        if (mentionsCurtain) reply = open ? "Открываю шторку." : "Закрываю шторку.";
        else if (tilt) reply = "Приоткрываю люк.";
        else reply = open ? "Открываю люк." : "Закрываю люк.";
        speak(tts, reply);
        return new Result(true, reply);
    }

    private Result tryClimate(String t, ActionExecutor.ServiceCallback tts) {
        boolean mentionsClimate = containsAny(t, "климат", "кондиционер", "кондей", "печк", "обогрев", "вентилят",
                "температур", "градус", "холод", "тепло", "жарко", "душно", "дуть", "обдув");
        if (!mentionsClimate) return null;

        String action = "CLIMATE";
        String value = "";
        String reply = "Открываю климат.";
        String daemonCmd = null;

        boolean off = containsAny(t, "выключи", "отключи", "выкл");
        int temp = parseTemperature(t);
        if (temp >= 16 && temp <= 32 && !off) {
            // «поставь кондиционер на 25 градусов», «температура двадцать пять»
            action = "CLIMATE_TEMP_SET";
            reply = "Ставлю температуру " + temp + " градусов.";
            daemonCmd = "temp driver " + temp;
        } else if (containsAny(t, "выключи климат", "выключи кондиционер", "выключи печку",
                "климат выкл", "кондиционер выкл")) {
            action = "CLIMATE_OFF"; reply = "Выключаю климат."; daemonCmd = "ac off";
        } else if (containsAny(t, "включи климат", "включи кондиционер", "включи печку",
                "климат вкл", "кондиционер вкл")) {
            action = "CLIMATE_ON"; reply = "Включаю климат."; daemonCmd = "ac on";
        } else if (containsAny(t, "температур выше", "теплее", "потеплее", "прибавь температуру", "сделай теплее", "холодно")) {
            action = "CLIMATE_TEMP_UP"; reply = "Повышаю температуру."; daemonCmd = "temp driver up";
        } else if (containsAny(t, "температур ниже", "холоднее", "похолоднее", "убавь температуру", "сделай холоднее", "жарко", "душно")) {
            action = "CLIMATE_TEMP_DOWN"; reply = "Понижаю температуру."; daemonCmd = "temp driver down";
        } else if (containsAny(t, "авто", "автомат")) {
            action = "CLIMATE_AUTO"; reply = "Включаю авто режим климата."; daemonCmd = "auto on";
        } else if (containsAny(t, "обдув сильнее", "сильнее дуть", "вентилятор сильнее", "сильнее обдув")) {
            action = "CLIMATE_FAN_UP"; reply = "Увеличиваю обдув."; daemonCmd = "fan up";
        } else if (containsAny(t, "обдув слабее", "тише дуть", "вентилятор слабее", "слабее обдув")) {
            action = "CLIMATE_FAN_DOWN"; reply = "Уменьшаю обдув."; daemonCmd = "fan down";
        } else if (containsAny(t, "рециркуляц")) {
            action = "CLIMATE_RECIRC"; reply = "Переключаю рециркуляцию."; daemonCmd = "recirc in";
        }

        boolean ok = false;
        if (daemonCmd != null) {
            CarControlClient.Result r = car.send(daemonCmd);
            ok = r.ok;
            Log.i(TAG, "climate daemon " + daemonCmd + " -> " + r.raw);
            if (!ok) {
                // fallback to legacy broadcast
                carControlLegacy(action, "climate", value, t);
            }
        } else {
            carControlLegacy(action, "climate", value, t);
            ex.launchApp(firstInstalled("com.wt.airconditioner", "com.wt.vehiclesetting", "com.autopai.carcenter"));
        }
        if (daemonCmd != null && !ok) reply = reply + " (команда отправлена, но демон недоступен)";
        speak(tts, reply);
        return new Result(true, reply);
    }

    private Result tryMedia(String t, ActionExecutor.ServiceCallback tts) {
        // Bluetooth-музыка с телефона: должно проверяться раньше «включи музыку»,
        // иначе «включи музыку на телефоне» запустит локальный WT Music.
        if (!containsAny(t, "выключи", "отключи", "останови")
                && containsAny(t, "блютус", "блютуз", "блутус", "блутуз", "blue tooth",
                        "bluetooth", "музыку на телефоне", "музыка на телефоне",
                        "музыку с телефона", "музыка с телефона", "телефонную музыку",
                        "музыку по телефону", "музыка по телефону", "аудио с телефона")) {
            ex.sendBroadcastTo("com.wt.music", "com.changan.voiceassistant.action.BT_MUSIC", t);
            speak(tts, "Включаю музыку с телефона.");
            Log.i(TAG, "bt music requested");
            return new Result(true, "Bluetooth музыка");
        }
        if (containsAny(t, "включи музыку", "музыку включи", "включи песн", "запусти музыку")) {
            ex.sendBroadcastTo("com.wt.music", "com.changan.voiceassistant.action.PLAY_MUSIC", t);
            ex.launchApp("com.wt.music");
            speak(tts, "Включаю музыку.");
            return new Result(true, "Музыка");
        }
        if (containsAny(t, "выключи музыку", "останови музыку", "пауза", "стоп музыка")) {
            ex.sendBroadcastTo("com.wt.music", "com.changan.voiceassistant.action.PAUSE_MUSIC", t);
            ex.sendBroadcastAll("com.android.music.musicservicecommand", "pause");
            speak(tts, "Ставлю на паузу.");
            return new Result(true, "Пауза");
        }
        if (containsAny(t, "следующ", "след трек", "следующая песн", "дальше")) {
            ex.sendBroadcastTo("com.wt.music", "com.changan.voiceassistant.action.NEXT_TRACK", t);
            ex.sendBroadcastAll("com.android.music.musicservicecommand", "next");
            speak(tts, "Следующий трек.");
            return new Result(true, "Следующий");
        }
        if (containsAny(t, "предыдущ", "пред трек", "назад трек")) {
            ex.sendBroadcastTo("com.wt.music", "com.changan.voiceassistant.action.PREV_TRACK", t);
            ex.sendBroadcastAll("com.android.music.musicservicecommand", "previous");
            speak(tts, "Предыдущий трек.");
            return new Result(true, "Предыдущий");
        }
        if (containsAny(t, "радиостанц", "интернет радио", "онлайн радио", "радио в музыке", "радиостанцию в музыке")) {
            ex.sendBroadcastTo("com.wt.music", "com.changan.voiceassistant.action.PLAY_RADIO", t);
            ex.sendBroadcastTo("com.wt.music", "com.changan.voiceassistant.action.PLAY_MUSIC", t);
            ex.sendToAppWithText("com.wt.music", t);
            speak(tts, "Включаю радиостанцию в музыке.");
            return new Result(true, "Радио в музыке");
        }
        if (containsAny(t, "включи радио", "радио включи", "включи fm", "включи фм")) {
            String radio = firstInstalled("com.changan.fmradio", "com.wt.media");
            ex.sendBroadcastTo(radio, "com.changan.voiceassistant.action.RADIO_ON", t);
            ex.launchApp(radio);
            speak(tts, "Включаю радио.");
            return new Result(true, "Радио");
        }
        if (containsAny(t, "выключи радио", "радио выключи", "выключи fm", "выключи фм")) {
            String radio = firstInstalled("com.changan.fmradio", "com.wt.media");
            ex.sendBroadcastTo(radio, "com.changan.voiceassistant.action.RADIO_OFF", t);
            speak(tts, "Выключаю радио.");
            return new Result(true, "Радио выкл");
        }
        if (containsAny(t, "громче", "прибавь громк", "прибавь звук", "громкость выше",
                "увеличь громк", "увеличь звук", "добавь громк", "добавь звук")) {
            boolean ok = applyVolume(1);
            Log.i(TAG, "volume up -> " + ok);
            speak(tts, "Делаю громче.");
            return new Result(true, "Громче");
        }
        if (containsAny(t, "тише", "убавь громк", "убавь звук", "громкость ниже",
                "уменьши громк", "уменьши звук", "сбавь громк", "сбавь звук")) {
            boolean ok = applyVolume(-1);
            Log.i(TAG, "volume down -> " + ok);
            speak(tts, "Делаю тише.");
            return new Result(true, "Тише");
        }
        return null;
    }

    /**
     * Меняет реальную громкость ГУ: сначала вендорский wt_audio_service
     * (+1 громче / -1 тише), затем обычный STREAM_MUSIC как fallback.
     */
    private boolean applyVolume(int direction) {
        if (CarVolumeController.step(ctx, direction)) {
            Log.i(TAG, "volume " + (direction > 0 ? "up" : "down") + " via wt_audio_service");
            return true;
        }
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        direction > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER,
                        AudioManager.FLAG_SHOW_UI);
                Log.i(TAG, "volume " + (direction > 0 ? "up" : "down") + " via AudioManager");
                return true;
            }
        } catch (Throwable t) {
            Log.e(TAG, "adjustStreamVolume failed", t);
        }
        return false;
    }

    private Result tryApps(String t, ActionExecutor.ServiceCallback tts) {
        if (containsAny(t, "навигац", "навигатор", "маршрут", "карта", "карты")) {
            String nav = pickNavPackage();
            ex.launchApp(nav);
            speak(tts, "Открываю навигацию.");
            return new Result(true, "Навигация: " + nav);
        }
        if (containsAny(t, "камер")) {
            ex.launchApp(firstInstalled("com.wt.carcamera", "com.chinatsp.dvrcamera", "com.android.camera2"));
            speak(tts, "Открываю камеру.");
            return new Result(true, "Камера");
        }
        if (containsAny(t, "настрой")) {
            ex.launchApp(firstInstalled("com.autopai.system.settings", "com.autopai.carcenter", "com.android.settings"));
            speak(tts, "Открываю настройки.");
            return new Result(true, "Настройки");
        }
        if (containsAny(t, "телефон", "звонк", "позвони")) {
            ex.launchApp(firstInstalled("com.autopai.car.dialer", "com.android.dialer"));
            speak(tts, "Открываю телефон.");
            return new Result(true, "Телефон");
        }
        if (containsAny(t, "музык", "плеер")) {
            ex.launchApp("com.wt.music");
            speak(tts, "Открываю музыку.");
            return new Result(true, "Музыка");
        }
        if (containsAny(t, "браузер", "интернет")) {
            ex.launchApp(firstInstalled("mark.via.gp", "com.android.chrome", "org.chromium.webview_shell"));
            speak(tts, "Открываю браузер.");
            return new Result(true, "Браузер");
        }
        if (containsAny(t, "carplay", "карплей", "автокит", "autokit")) {
            ex.launchApp(firstInstalled("cn.manstep.phonemirrorBox", "com.zjinnova.zlink"));
            speak(tts, "Открываю AutoKit.");
            return new Result(true, "AutoKit");
        }
        if (containsAny(t, "ютуб", "youtube")) {
            ex.launchApp(firstInstalled("com.google.android.youtube", "app.revanced.android.youtube", "com.liskovsoft.smarttubetv"));
            speak(tts, "Открываю YouTube.");
            return new Result(true, "YouTube");
        }
        boolean wantVk = containsAny(t, "вк видео", "в к видео", "вк видос", "видео вк",
                "вконтакте", "vk видео", "vk video", "vk") || containsWord(t, "вк");
        boolean wantTv = containsAny(t, "телик", "телек", "тилек", "лайм", "lime",
                "телевизор") || containsWord(t, "тв");
        if (wantVk || wantTv) {
            StringBuilder opened = new StringBuilder();
            if (wantVk && ex.launchApp("com.vk.vkvideo")) {
                opened.append("VK Видео");
            }
            if (wantTv) {
                boolean tvOk = ex.launchApp("limehd.ru.lite");
                if (!tvOk) {
                    tvOk = ex.launchComponent("limehd.ru.lite", "limehd.ru.ctv.MainActivity");
                }
                if (tvOk) {
                    if (opened.length() > 0) opened.append(" и ");
                    opened.append("Телик");
                }
            }
            if (opened.length() > 0) {
                speak(tts, "Открываю " + opened + ".");
                return new Result(true, "Приложение: " + opened);
            }
        }
        if (containsAny(t, "климат", "кондиционер")) {
            ex.launchApp(firstInstalled("com.wt.airconditioner", "com.wt.vehiclesetting"));
            speak(tts, "Открываю климат.");
            return new Result(true, "Климат");
        }
        if (containsAny(t, "авто", "машин", "car center", "кар центр")) {
            ex.launchApp(firstInstalled("com.autopai.carcenter", "com.wt.vehiclesetting"));
            speak(tts, "Открываю настройки автомобиля.");
            return new Result(true, "Авто");
        }
        return null;
    }

    private boolean carControl(String action, String target, String position, String raw) {
        // Real control via root carctl daemon (abstract LocalSocket changan_carctl).
        String cmd = null;
        if ("window".equals(target)) {
            String pos = position == null ? "all" : position;
            if ("left".equals(pos)) pos = "left";
            if ("right".equals(pos)) pos = "right";
            if ("OPEN_WINDOW".equals(action)) cmd = "window " + pos + " open";
            else if ("CLOSE_WINDOW".equals(action)) cmd = "window " + pos + " close";
        } else if ("sunroof".equals(target)) {
            if ("OPEN_SUNROOF".equals(action)) cmd = "sunroof open";
            else if ("CLOSE_SUNROOF".equals(action)) cmd = "sunroof close";
            else if ("TILT_SUNROOF".equals(action)) cmd = "sunroof tilt";
        } else if ("curtain".equals(target)) {
            if ("OPEN_CURTAIN".equals(action)) cmd = "shade open";
            else if ("CLOSE_CURTAIN".equals(action)) cmd = "shade close";
        }
        if (cmd != null) {
            CarControlClient.Result r = car.send(cmd);
            Log.i(TAG, "carControl daemon cmd=" + cmd + " -> " + r.raw);
            if (r.ok) return true;
            Log.w(TAG, "carControl daemon failed, fallback to broadcasts: " + r.raw);
        }
        carControlLegacy(action, target, position, raw);
        return false;
    }

    private void carControlLegacy(String action, String target, String position, String raw) {
        // Legacy broadcasts for WT/Autopai stack (kept as fallback).
        String[] pkgs = new String[] {
                "com.wt.vehiclesetting",
                "com.wt.airconditioner",
                "com.autopai.carcenter",
                "com.autopai.wtservice",
                "com.incall.apps.aiservice",
                "com.incall.apps.commonservice",
                "com.wt.carcontrol"
        };
        for (String pkg : pkgs) {
            try {
                android.content.Intent i = new android.content.Intent("com.changan.voiceassistant.action.CAR_CONTROL");
                i.setPackage(pkg);
                i.putExtra("action", action);
                i.putExtra("target", target);
                i.putExtra("position", position);
                i.putExtra("raw", raw);
                ctx.sendBroadcast(i);
            } catch (Throwable ignored) {}
        }
        ex.sendBroadcastAll("com.wt.action.CAR_CONTROL", raw);
        ex.sendBroadcastTo("com.wt.vehiclesetting", "com.wt.vehiclesetting." + action, raw);
        ex.sendBroadcastTo("com.autopai.wtservice", "com.autopai.wtservice." + action, raw);
        Log.i(TAG, "carControlLegacy action=" + action + " target=" + target + " pos=" + position);
    }

    private String humanWindow(String pos) {
        if ("fl".equals(pos)) return "левое переднее окно";
        if ("fr".equals(pos)) return "правое переднее окно";
        if ("rl".equals(pos)) return "левое заднее окно";
        if ("rr".equals(pos)) return "правое заднее окно";
        if ("left".equals(pos)) return "левые окна";
        if ("right".equals(pos)) return "правые окна";
        if ("front".equals(pos)) return "передние окна";
        if ("rear".equals(pos)) return "задние окна";
        return "окна";
    }

    private String pickNavPackage() {
        return firstInstalled("ru.yandex.yandexnavi", "com.yandex.navigator", "ru.yandex.yandexmaps", "com.autonavi.amapauto");
    }

    private String firstInstalled(String... pkgs) {
        PackageManagerLike pm = new PackageManagerLike(ctx);
        for (String p : pkgs) {
            if (pm.isInstalled(p)) return p;
        }
        return pkgs[0];
    }

    private void speak(ActionExecutor.ServiceCallback tts, String text) {
        try { if (tts != null) tts.onSpeak(text); } catch (Throwable ignored) {}
    }

    /**
     * Достаёт целевую температуру 16..32 из фразы: цифрами («на 25 градусов»)
     * или словами («на двадцать пять градусов»). Возвращает -1, если числа нет.
     */
    private static int parseTemperature(String t) {
        if (t == null || t.isEmpty()) return -1;
        Matcher m = Pattern.compile("(?<!\\d)(\\d{1,2})(?!\\d)").matcher(t);
        while (m.find()) {
            try {
                int v = Integer.parseInt(m.group(1));
                if (v >= 16 && v <= 32) return v;
            } catch (Throwable ignored) {}
        }
        String[] tokens = t.split("\\s+");
        int tens = -1;
        for (String tok : tokens) {
            int tensValue = tensNumber(tok);
            if (tensValue > 0) {
                if (tens >= 16 && tens <= 32) return tens;
                tens = tensValue;
                continue;
            }
            int unit = unitNumber(tok);
            if (unit >= 0) {
                if (tens > 0) {
                    int v = tens + unit;
                    if (v >= 16 && v <= 32) return v;
                    tens = -1;
                }
                continue;
            }
            int teen = teenNumber(tok);
            if (teen > 0) {
                if (tens >= 16 && tens <= 32) return tens;
                return teen;
            }
            if (tens >= 16 && tens <= 32) return tens;
            tens = -1;
        }
        return (tens >= 16 && tens <= 32) ? tens : -1;
    }

    private static int tensNumber(String w) {
        if ("двадцать".equals(w)) return 20;
        if ("тридцать".equals(w)) return 30;
        return -1;
    }

    private static int teenNumber(String w) {
        if ("шестнадцать".equals(w)) return 16;
        if ("семнадцать".equals(w)) return 17;
        if ("восемнадцать".equals(w)) return 18;
        if ("девятнадцать".equals(w)) return 19;
        return -1;
    }

    private static int unitNumber(String w) {
        if ("ноль".equals(w)) return 0;
        if ("один".equals(w) || "одна".equals(w)) return 1;
        if ("два".equals(w) || "две".equals(w)) return 2;
        if ("три".equals(w)) return 3;
        if ("четыре".equals(w)) return 4;
        if ("пять".equals(w)) return 5;
        if ("шесть".equals(w)) return 6;
        if ("семь".equals(w)) return 7;
        if ("восемь".equals(w)) return 8;
        if ("девять".equals(w)) return 9;
        return -1;
    }

    private static String normalize(String s) {
        if (s == null) return "";
        String t = s.toLowerCase(Locale.forLanguageTag("ru"));
        t = t.replace('ё', 'е');
        t = t.replaceAll("[^a-zа-я0-9\\s]+", " ");
        t = t.replaceAll("\\s+", " ").trim();
        return t;
    }

    private static boolean containsAny(String t, String... needles) {
        for (String n : needles) if (t.contains(n)) return true;
        return false;
    }

    /** Ищет слово целиком: «вк» не должен срабатывать на «включи». */
    private static boolean containsWord(String t, String word) {
        return (" " + t + " ").contains(" " + word + " ");
    }

    private static boolean startsWithAny(String t, String... needles) {
        for (String n : needles) if (t.startsWith(n)) return true;
        return false;
    }

    private static String stripPrefixes(String t, String... prefixes) {
        for (String p : prefixes) if (t.startsWith(p)) return t.substring(p.length()).trim();
        return t;
    }

    static class PackageManagerLike {
        private final Context ctx;
        PackageManagerLike(Context ctx) { this.ctx = ctx; }
        boolean isInstalled(String pkg) {
            try {
                ctx.getPackageManager().getPackageInfo(pkg, 0);
                return true;
            } catch (Throwable t) {
                return false;
            }
        }
    }
}
