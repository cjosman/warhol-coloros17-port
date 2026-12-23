import android.os.*;
import android.util.Xml;
import org.xmlpull.v1.XmlPullParser;
import java.io.*;
import java.util.*;

/**
 * Event-driven Xiaomi IDisplayFeature v2 + mi_thermald + GameTouch sync bridge for ColorOS 17 on warhol.
 *
 * Zero-fork design:
 *  - Watches /data/system/users/0/ via kernel inotify (FileObserver) for instant (~200ms)
 *    reaction to ColorOS display, thermal, and touch settings changes, reading settings_*.xml in-process.
 *  - Tracks screen ON/OFF via local /sys/class/leds/lcd-backlight/brightness (0 forks, 0 HAL polling).
 *  - Publishes touch_sync state to /data/local/tmp/whgame/state/touch_sync (0644) so uid=2000
 *    warhol_touch also wakes via FileObserver with zero forks and zero polling!
 *
 * Verified IDisplayFeature v2 cases from warhol displayfeature.default.so:
 *  - case  0 ("Norm"): Auto P3 / Natural-Pro (LUT 32)
 *  - case  1 ("Ehan"): Vivid / Brilliant (LUT 19)
 *  - case  2 ("Stan"): Standard / sRGB (LUT 31)
 *  - case 23 ("CoTe"): Color Temperature (0..255, works across all color modes)
 *  - case 27 ("ViDo"): OSIE Video Color Boost (LUT 4)
 *  - case 32 ("TrTn"): True Tone / Nature Tone (oplus_customize_comfort_color_temperature_enable)
 *  - case 38 ("Dark"): Dark Mode OLED panel optimization
 *  - case 67 ("PQSR"): Video Super Resolution (customize_multimedia_video_super_resolution)
 */
public class DisplayBridge {
    private static final String DESC = "vendor.xiaomi.hardware.displayfeature_aidl.IDisplayFeature";
    private static final String SVC = DESC + "/default";
    private static final int TX_SET_FEATURE = 7;
    private static final int TX_VERSION = 16777215;

    private static final int CASE_AUTO_NORMAL = 0;
    private static final int CASE_VIVID_CONTRAST = 1;
    private static final int CASE_STANDARD = 2;
    private static final int CASE_COLOR_TEMP = 23;
    private static final int CASE_VIDEO_MODE = 27;
    private static final int CASE_TRUE_TONE = 32;
    private static final int CASE_DARK_MODE = 38;
    private static final int CASE_PQ_SUPER_RES = 67;

    private static final String SETTINGS_DIR = "/data/system/users/0";
    private static final String XML_SYSTEM = SETTINGS_DIR + "/settings_system.xml";
    private static final String XML_SECURE = SETTINGS_DIR + "/settings_secure.xml";
    private static final String XML_GLOBAL = SETTINGS_DIR + "/settings_global.xml";

    private static final String SYS_BACKLIGHT = "/sys/class/mi_display/disp-DSI-0/backlight";
    private static final String SYS_THERMAL_SCREEN = "/sys/class/thermal/thermal_message/screen_state";
    private static final String SYS_THERMAL_BALANCE = "/sys/class/thermal/thermal_message/balance_mode";
    private static final String TOUCH_SYNC_DIR = "/data/local/tmp/whgame/state";

    private static IBinder sBinder;
    private static Handler sHandler;
    private static File sStateDir;
    private static File sLogFile;
    // Strong static reference so GC never finalizes the inotify watcher
    private static FileObserver sSettingsObserver;

    private static final Map<String, String> sSysMap = new HashMap<>();
    private static final Map<String, String> sSecMap = new HashMap<>();
    private static final Map<String, String> sGlbMap = new HashMap<>();
    private static long sSysMtime = -1L;
    private static long sSecMtime = -1L;
    private static long sGlbMtime = -1L;

    private static int sLastCase = -1;
    private static int sLastModeId = -1;
    private static int sLastColorTemp = -1;
    private static int sLastOsie = -1;
    private static int sLastTrueTone = -1;
    private static int sLastSuperRes = -1;
    private static int sLastDark = -1;
    private static int sLastScreen = -1;
    private static int sLastBalance = -1;
    private static String sLastTouchSync = "";
    private static boolean sVideoOwned = false;
    private static boolean sSrOwned = false;

    private static IBinder getBinder() throws Exception {
        Class<?> sm = Class.forName("android.os.ServiceManager");
        IBinder b = (IBinder) sm.getMethod("checkService", String.class).invoke(null, SVC);
        if (b == null) throw new IllegalStateException("IDisplayFeature binder null");
        return b;
    }

    private static int getVersion(IBinder b) throws Exception {
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            in.writeInterfaceToken(DESC);
            if (!b.transact(TX_VERSION, in, out, 0)) throw new IllegalStateException("version tx failed");
            out.readException();
            return out.readInt();
        } finally {
            in.recycle();
            out.recycle();
        }
    }

    private static void setFeature(IBinder b, int dispId, int caseId, int modeId, int cookie) throws Exception {
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            in.writeInterfaceToken(DESC);
            in.writeInt(dispId);
            in.writeInt(caseId);
            in.writeInt(modeId);
            in.writeInt(cookie);
            if (!b.transact(TX_SET_FEATURE, in, out, 0)) {
                throw new IllegalStateException("setFeature tx failed: case=" + caseId);
            }
            out.readException();
        } finally {
            in.recycle();
            out.recycle();
        }
    }

    private static void writeSys(String path, String val) {
        try (FileWriter fw = new FileWriter(path)) {
            fw.write(val);
            fw.flush();
        } catch (Throwable ignored) {}
    }

    private static int readSysInt(String path, int def) {
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            String s = br.readLine();
            if (s != null) {
                s = s.trim();
                if (!s.isEmpty()) return Integer.parseInt(s);
            }
        } catch (Throwable ignored) {}
        return def;
    }

    private static long parseSettingsXml(String path, Map<String, String> target, long prevMtime, boolean force) {
        File f = new File(path);
        long mtime = f.lastModified();
        if (!force && mtime > 0 && mtime == prevMtime && !target.isEmpty()) return prevMtime;
        Map<String, String> parsed = new HashMap<>();
        try (FileInputStream fis = new FileInputStream(f)) {
            XmlPullParser p = Xml.newPullParser();
            p.setInput(fis, "UTF-8");
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && "setting".equals(p.getName())) {
                    String name = p.getAttributeValue(null, "name");
                    String val = p.getAttributeValue(null, "value");
                    if (name != null && val != null) {
                        parsed.put(name, val);
                    }
                }
                ev = p.next();
            }
            target.clear();
            target.putAll(parsed);
            return mtime;
        } catch (Throwable t) {
            log("xml_err " + path + ": " + t);
            return prevMtime;
        }
    }

    private static synchronized void reloadAllXml(boolean force) {
        sSysMtime = parseSettingsXml(XML_SYSTEM, sSysMap, sSysMtime, force);
        sSecMtime = parseSettingsXml(XML_SECURE, sSecMap, sSecMtime, force);
        sGlbMtime = parseSettingsXml(XML_GLOBAL, sGlbMap, sGlbMtime, force);
    }

    private static int getMapInt(Map<String, String> m, String key, int def) {
        String v = m.get(key);
        if (v == null || v.isEmpty() || "null".equals(v)) return def;
        try { return Integer.parseInt(v.trim()); } catch (Exception e) { return def; }
    }

    private static float getMapFloat(Map<String, String> m, String key, float def) {
        String v = m.get(key);
        if (v == null || v.isEmpty() || "null".equals(v)) return def;
        try { return Float.parseFloat(v.trim()); } catch (Exception e) { return def; }
    }

    private static int getSecureInt(String key, int def) { return getMapInt(sSecMap, key, def); }
    private static float getSecureFloat(String key, float def) { return getMapFloat(sSecMap, key, def); }
    private static int getSystemInt(String key, int def) { return getMapInt(sSysMap, key, def); }
    private static int getGlobalInt(String key, int def) { return getMapInt(sGlbMap, key, def); }

    private static int mapColorModeToCase(int colorMode) {
        switch (colorMode) {
            case 12: // COLOR_MODE_WCG_VIVID
            case 4:  // COLOR_MODE_COLORFUL4
            case 6:  // COLOR_MODE_COLORFUL
                return CASE_VIVID_CONTRAST;
            case 10: // COLOR_MODE_WCG_STANDARD
            case 1:  // COLOR_MODE_SOFT
            case 3:  // COLOR_MODE_CINEMA
            case 20: // COLOR_MODE_WCG3_SRGB
                return CASE_STANDARD;
            case 11: // COLOR_MODE_WCG_NATURE
            case 0:  // COLOR_MODE_VIVID
            case 2:  // COLOR_MODE_ADAPTIVE
            case 21: // COLOR_MODE_WCG3_P3
            default:
                return CASE_AUTO_NORMAL;
        }
    }

    private static int mapTempToModeId(int caseId, float level) {
        if (caseId != CASE_AUTO_NORMAL) return 2;
        if (level < 0.35f) return 3; // Cool
        if (level > 0.65f) return 1; // Warm
        return 2; // Normal
    }

    private static int mapLevelToColorTemp(float level) {
        float clamped = Math.max(0.0f, Math.min(1.0f, level));
        return Math.round(clamped * 255.0f);
    }

    private static String caseName(int c) {
        if (c == CASE_AUTO_NORMAL) return "AUTO_P3(lut32)";
        if (c == CASE_VIVID_CONTRAST) return "VIVID(lut19)";
        if (c == CASE_STANDARD) return "STANDARD(lut31)";
        if (c == CASE_VIDEO_MODE) return "VIDEO(lut4)";
        return "CASE_" + c;
    }

    private static void writeState(File dir, String name, String val, boolean worldReadable) {
        if (dir == null) return;
        try {
            if (!dir.exists()) dir.mkdirs();
            File tmp = new File(dir, name + ".tmp");
            try (FileWriter fw = new FileWriter(tmp)) { fw.write(val + "\n"); }
            if (worldReadable) {
                tmp.setReadable(true, false);
            }
            tmp.renameTo(new File(dir, name));
        } catch (Exception ignored) {}
    }

    private static void log(String msg) {
        long t = SystemClock.elapsedRealtime();
        String line = t + " " + msg;
        if (sLogFile != null) {
            try (FileWriter fw = new FileWriter(sLogFile, true)) { fw.write(line + "\n"); } catch (Exception ignored) {}
        } else {
            System.out.println(line);
        }
    }

    private static void publishTouchSync(int screenOn, int gameMode) {
        int dtw = (getSecureInt("double_tap_to_wake", 0) == 1
                || getSystemInt("oplus_customize_gesture_double_click_wake_up", 0) == 1
                || getSecureInt("oplus_customize_gesture_double_click_wake_up", 0) == 1) ? 1 : 0;
        int aodEn = getSecureInt("Setting_AodEnable", 0);
        int aodTap = (aodEn == 1 && getGlobalInt("ambient_touch_to_wake", 0) == 1) ? 1 : 0;
        int edge = (getSecureInt("gesture_mistouch_prevention_enable", 0) == 1) ? 1 : 0;
        int glove = (getSystemInt("oplus_customize_glove_mode_enabled", 0) == 1
                || getSecureInt("oplus_glove_mode", 0) == 1) ? 1 : 0;

        String payload = "game=" + (gameMode == 1 ? 1 : 0)
                + "\ndtw=" + dtw
                + "\naod=" + aodTap
                + "\nedge=" + edge
                + "\nglove=" + glove
                + "\nscreen=" + screenOn;
        if (!payload.equals(sLastTouchSync)) {
            writeState(new File(TOUCH_SYNC_DIR), "touch_sync", payload, true);
            sLastTouchSync = payload;
        }
    }

    private static synchronized void applyAll(String trigger, boolean reloadXml) {
        try {
            if (reloadXml) reloadAllXml(false);

            int cm = getSecureInt("oplus_customize_color_mode", 10);
            float lvl = getSecureFloat("oplus_customize_display_level", 0.5f);
            int ctReg = getSystemInt("setting_enable_color_temperature_regulation", 0);
            int osie = getSecureInt("osie_video_display_switch", 0);
            int trueTone = getSystemInt("oplus_customize_comfort_color_temperature_enable", 0);
            int superRes = getSecureInt("customize_multimedia_video_super_resolution", 0);
            int dark = (getSecureInt("ui_night_mode", 1) == 2 || getGlobalInt("dark_mode_state", 0) == 1) ? 1 : 0;

            int highPerf = getSystemInt("high_performance_mode_on", 0);
            int gameMode = getGlobalInt("debug_gamemode_value", 0);
            int wantBalance = (highPerf == 1 || gameMode == 1) ? 1 : 0;

            int screenOn = (readSysInt(SYS_BACKLIGHT, 1) > 0) ? 1 : 0;

            if (screenOn != sLastScreen) {
                writeSys(SYS_THERMAL_SCREEN, String.valueOf(screenOn));
                sLastScreen = screenOn;
            }
            if (wantBalance != sLastBalance) {
                writeSys(SYS_THERMAL_BALANCE, String.valueOf(wantBalance));
                sLastBalance = wantBalance;
                log("thermal balance_mode=" + wantBalance + " (perf=" + highPerf + " game=" + gameMode + ")");
            }

            publishTouchSync(screenOn, gameMode);

            int wantCase = mapColorModeToCase(cm);
            int wantModeId = mapTempToModeId(wantCase, lvl);
            int wantCt = (ctReg == 1 || Math.abs(lvl - 0.5f) > 0.03f) ? mapLevelToColorTemp(lvl) : -1;

            boolean changed = false;
            if (wantCase != sLastCase || wantModeId != sLastModeId) {
                setFeature(sBinder, 0, wantCase, wantModeId, 255);
                sLastCase = wantCase;
                sLastModeId = wantModeId;
                sLastColorTemp = -1;
                changed = true;
                log("apply color_mode=" + cm + " -> " + caseName(wantCase) + " modeId=" + wantModeId + " (" + trigger + ")");
            }

            if (wantCt >= 0 && wantCt != sLastColorTemp) {
                setFeature(sBinder, 0, CASE_COLOR_TEMP, wantCt, 255);
                sLastColorTemp = wantCt;
                changed = true;
                log("apply color_temp=" + wantCt + " (lvl=" + lvl + ")");
            }

            if (trueTone != sLastTrueTone) {
                setFeature(sBinder, 0, CASE_TRUE_TONE, trueTone == 1 ? 1 : 0, 255);
                sLastTrueTone = trueTone;
                changed = true;
                log("apply true_tone=" + trueTone);
            }

            if (dark != sLastDark) {
                setFeature(sBinder, 0, CASE_DARK_MODE, dark, 255);
                sLastDark = dark;
                changed = true;
                log("apply dark_mode=" + dark);
            }

            if (osie != sLastOsie) {
                if (osie == 1) {
                    setFeature(sBinder, 0, CASE_VIDEO_MODE, 1, 255);
                    sVideoOwned = true;
                    log("apply osie_video=1 -> VIDEO(lut4)");
                } else if (sLastOsie == 1) {
                    setFeature(sBinder, 0, CASE_VIDEO_MODE, 0, 255);
                    setFeature(sBinder, 0, wantCase, wantModeId, 255);
                    sVideoOwned = false;
                    log("apply osie_video=0 -> restored " + caseName(wantCase));
                }
                sLastOsie = osie;
                changed = true;
            }

            if (superRes != sLastSuperRes) {
                if (superRes == 1) {
                    setFeature(sBinder, 0, CASE_PQ_SUPER_RES, 1, 255);
                    sSrOwned = true;
                    log("apply super_res=1 -> PQSR");
                } else if (sLastSuperRes == 1) {
                    setFeature(sBinder, 0, CASE_PQ_SUPER_RES, 0, 255);
                    sSrOwned = false;
                    log("apply super_res=0");
                }
                sLastSuperRes = superRes;
                changed = true;
            }

            if (changed) {
                writeState(sStateDir, "status",
                    "color_mode=" + cm + " hal=" + caseName(wantCase)
                    + " temp_mode=" + wantModeId + " ct=" + wantCt
                    + " truetone=" + trueTone + " dark=" + dark
                    + " osie=" + osie + " pqsr=" + superRes
                    + " thermal_bal=" + wantBalance + " screen=" + screenOn, false);
            }
        } catch (Throwable t) {
            log("apply_err=" + t);
        }
    }

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "info";
        IBinder b = getBinder();
        int ver = getVersion(b);
        if (ver != 2) throw new IllegalStateException("Unexpected IDisplayFeature version: " + ver);
        sBinder = b;

        if ("info".equals(mode)) {
            reloadAllXml(true);
            int cm = getSecureInt("oplus_customize_color_mode", 10);
            int osie = getSecureInt("osie_video_display_switch", 0);
            int sr = getSecureInt("customize_multimedia_video_super_resolution", 0);
            int tt = getSystemInt("oplus_customize_comfort_color_temperature_enable", 0);
            int dark = (getSecureInt("ui_night_mode", 1) == 2 || getGlobalInt("dark_mode_state", 0) == 1) ? 1 : 0;
            float lvl = getSecureFloat("oplus_customize_display_level", 0.5f);
            int cid = mapColorModeToCase(cm);
            System.out.println("IDisplayFeature_ver=" + ver);
            System.out.println("color_mode=" + cm + " -> " + caseName(cid));
            System.out.println("display_level=" + lvl);
            System.out.println("true_tone=" + tt);
            System.out.println("dark_mode=" + dark);
            System.out.println("osie_video=" + osie);
            System.out.println("super_res=" + sr);
            return;
        }

        if ("test".equals(mode)) {
            reloadAllXml(true);
            int curCm = getSecureInt("oplus_customize_color_mode", 10);
            int curTt = getSystemInt("oplus_customize_comfort_color_temperature_enable", 0);
            int curDark = (getSecureInt("ui_night_mode", 1) == 2 || getGlobalInt("dark_mode_state", 0) == 1) ? 1 : 0;
            System.out.println("Testing IDisplayFeature v" + ver + " (cm=" + curCm + " tt=" + curTt + " dark=" + curDark + ")");
            setFeature(b, 0, CASE_STANDARD, 2, 255);
            System.out.println("  applied STANDARD (case 2)");
            Thread.sleep(150);
            setFeature(b, 0, CASE_TRUE_TONE, 1, 255);
            setFeature(b, 0, CASE_TRUE_TONE, curTt, 255);
            System.out.println("  tested TRUE_TONE (case 32)");
            setFeature(b, 0, CASE_PQ_SUPER_RES, 1, 255);
            setFeature(b, 0, CASE_PQ_SUPER_RES, 0, 255);
            System.out.println("  tested PQ_SUPER_RES (case 67)");
            setFeature(b, 0, CASE_DARK_MODE, curDark, 255);
            System.out.println("  tested DARK_MODE (case 38)");
            setFeature(b, 0, CASE_VIDEO_MODE, 0, 255);
            int restoreCase = mapColorModeToCase(curCm);
            setFeature(b, 0, restoreCase, 2, 255);
            System.out.println("  restored " + caseName(restoreCase));
            return;
        }

        if ("restore".equals(mode)) {
            setFeature(b, 0, CASE_VIDEO_MODE, 0, 255);
            setFeature(b, 0, CASE_PQ_SUPER_RES, 0, 255);
            setFeature(b, 0, CASE_AUTO_NORMAL, 2, 255);
            writeSys(SYS_THERMAL_BALANCE, "0");
            System.out.println("restore VIDEO=0 PQSR=0 AUTO_P3=2 balance=0 ok");
            return;
        }

        if ("daemon".equals(mode)) {
            sStateDir = new File(args.length > 1 ? args[1] : "/data/local/tmp/whdisp/state");
            sStateDir.mkdirs();
            sLogFile = new File(sStateDir, "log");

            if (Looper.myLooper() == null) Looper.prepareMainLooper();
            sHandler = new Handler(Looper.myLooper());

            Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
                public void run() {
                    try {
                        if (sVideoOwned) setFeature(sBinder, 0, CASE_VIDEO_MODE, 0, 255);
                        if (sSrOwned) setFeature(sBinder, 0, CASE_PQ_SUPER_RES, 0, 255);
                        setFeature(sBinder, 0, CASE_AUTO_NORMAL, 2, 255);
                        writeSys(SYS_THERMAL_BALANCE, "0");
                        log("shutdown restored AUTO_P3 & balance=0");
                    } catch (Throwable ignored) {}
                }
            }));

            final Runnable debouncedApply = new Runnable() {
                @Override
                public void run() {
                    applyAll("xml_inotify", true);
                }
            };
            final Runnable scheduleApply = new Runnable() {
                @Override
                public void run() {
                    sHandler.removeCallbacks(debouncedApply);
                    sHandler.postDelayed(debouncedApply, 50);
                }
            };

            sSettingsObserver = new FileObserver(SETTINGS_DIR, FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE) {
                @Override
                public void onEvent(int event, String path) {
                    if ("settings_system.xml".equals(path)
                            || "settings_secure.xml".equals(path)
                            || "settings_global.xml".equals(path)) {
                        scheduleApply.run();
                    }
                }
            };
            sSettingsObserver.startWatching();

            // Pure local 1-file sysfs backlight check for screen ON/OFF (0 forks, 0 HAL IPC)
            final Runnable screenTick = new Runnable() {
                @Override
                public void run() {
                    int screenOn = (readSysInt(SYS_BACKLIGHT, 1) > 0) ? 1 : 0;
                    if (screenOn != sLastScreen) {
                        applyAll("screen", false);
                    }
                    sHandler.postDelayed(this, screenOn == 1 ? 2000L : 5000L);
                }
            };

            log("warhol_display ready IDisplayFeature v" + ver + " (inotify+sysfs)");
            reloadAllXml(true);
            applyAll("init", false);
            sHandler.postDelayed(screenTick, 2000L);
            Looper.loop();
        }
    }
}
