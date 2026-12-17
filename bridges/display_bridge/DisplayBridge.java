import android.os.*;
import java.io.*;

public class DisplayBridge {
    private static final String DESC = "vendor.xiaomi.hardware.displayfeature_aidl.IDisplayFeature";
    private static final String SVC = DESC + "/default";
    private static final int TX_SET_FEATURE = 7;
    private static final int TX_VERSION = 16777215;

    // Verified from warhol libdisplayfeatureservice.so + displayfeature.default.so
    private static final int CASE_AUTO_NORMAL = 0;       // MIDSPP mode:42 ppMode:258, C3D LUT 32 (P3 / Natural-Pro)
    private static final int CASE_VIVID_CONTRAST = 1;    // MIDSPP mode:2  ppMode:256, C3D LUT 19 (Vivid / Brilliant)
    private static final int CASE_STANDARD = 2;          // MIDSPP mode:4  ppMode:257, C3D LUT 31 (Standard / sRGB)
    private static final int CASE_VIDEO_MODE = 27;       // HandleVideoMode, C3D LUT 4 (OSIE Video Color Boost)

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

    private static String readSetting(String ns, String key) {
        try {
            java.lang.Process p = new ProcessBuilder("settings", "get", ns, key).start();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String s = br.readLine();
                p.waitFor();
                if (s != null) {
                    s = s.trim();
                    if (!s.isEmpty() && !"null".equals(s)) return s;
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static int readIntSetting(String ns, String key, int def) {
        String s = readSetting(ns, key);
        if (s == null) return def;
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
    }

    private static float readFloatSetting(String ns, String key, float def) {
        String s = readSetting(ns, key);
        if (s == null) return def;
        try { return Float.parseFloat(s); } catch (Exception e) { return def; }
    }

    // Map ColorOS ColorModeConstants -> Xiaomi DisplayEffect caseId
    private static int mapColorModeToCase(int colorMode) {
        switch (colorMode) {
            // Vivid / Saturated / Colorful modes
            case 12: // COLOR_MODE_WCG_VIVID
            case 4:  // COLOR_MODE_COLORFUL4
            case 6:  // COLOR_MODE_COLORFUL
                return CASE_VIVID_CONTRAST;
            // Standard / Soft / Cinema / sRGB modes
            case 10: // COLOR_MODE_WCG_STANDARD
            case 1:  // COLOR_MODE_SOFT
            case 3:  // COLOR_MODE_CINEMA
            case 20: // COLOR_MODE_WCG3_SRGB
                return CASE_STANDARD;
            // Natural / Adaptive / P3 / Vivid-Default modes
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

    private static String caseName(int c) {
        if (c == CASE_AUTO_NORMAL) return "AUTO_P3(lut32)";
        if (c == CASE_VIVID_CONTRAST) return "VIVID(lut19)";
        if (c == CASE_STANDARD) return "STANDARD(lut31)";
        if (c == CASE_VIDEO_MODE) return "VIDEO(lut4)";
        return "CASE_" + c;
    }

    private static void writeState(File dir, String name, String val) {
        try {
            File tmp = new File(dir, name + ".tmp");
            try (FileWriter fw = new FileWriter(tmp)) { fw.write(val + "\n"); }
            tmp.renameTo(new File(dir, name));
        } catch (Exception ignored) {}
    }

    private static void log(File logFile, String msg) {
        long t = SystemClock.elapsedRealtime();
        String line = t + " " + msg;
        if (logFile != null) {
            try (FileWriter fw = new FileWriter(logFile, true)) { fw.write(line + "\n"); } catch (Exception ignored) {}
        } else {
            System.out.println(line);
        }
    }

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "info";
        IBinder b = getBinder();
        int ver = getVersion(b);
        if (ver != 2) throw new IllegalStateException("Unexpected IDisplayFeature version: " + ver);

        if ("info".equals(mode)) {
            int cm = readIntSetting("secure", "oplus_customize_color_mode", 10);
            int osie = readIntSetting("secure", "osie_video_display_switch", 0);
            float lvl = readFloatSetting("secure", "oplus_customize_display_level", 0.5f);
            int cid = mapColorModeToCase(cm);
            System.out.println("IDisplayFeature_ver=" + ver);
            System.out.println("color_mode=" + cm + " -> " + caseName(cid));
            System.out.println("display_level=" + lvl);
            System.out.println("osie_video=" + osie);
            return;
        }

        if ("test".equals(mode)) {
            int curCm = readIntSetting("secure", "oplus_customize_color_mode", 10);
            int curOsie = readIntSetting("secure", "osie_video_display_switch", 0);
            System.out.println("Testing IDisplayFeature v" + ver + " (cur color_mode=" + curCm + " osie=" + curOsie + ")");
            setFeature(b, 0, CASE_STANDARD, 2, 255);
            System.out.println("  applied STANDARD (case 2)");
            Thread.sleep(250);
            setFeature(b, 0, CASE_VIVID_CONTRAST, 2, 255);
            System.out.println("  applied VIVID (case 1)");
            Thread.sleep(250);
            setFeature(b, 0, CASE_VIDEO_MODE, 1, 255);
            System.out.println("  applied VIDEO_ON (case 27=1)");
            Thread.sleep(250);
            setFeature(b, 0, CASE_VIDEO_MODE, 0, 255);
            System.out.println("  applied VIDEO_OFF (case 27=0)");
            Thread.sleep(250);
            int restoreCase = mapColorModeToCase(curCm);
            setFeature(b, 0, restoreCase, 2, 255);
            System.out.println("  restored " + caseName(restoreCase));
            return;
        }

        if ("restore".equals(mode)) {
            setFeature(b, 0, CASE_VIDEO_MODE, 0, 255);
            setFeature(b, 0, CASE_AUTO_NORMAL, 2, 255);
            System.out.println("restore VIDEO=0 AUTO_P3=2 ok");
            return;
        }

        if ("daemon".equals(mode)) {
            final File stateDir = new File(args.length > 1 ? args[1] : "/data/local/tmp/whdisp/state");
            stateDir.mkdirs();
            final File logFile = new File(stateDir, "log");
            final IBinder fBinder = b;
            final boolean[] videoOwned = { false };

            Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
                public void run() {
                    try {
                        if (videoOwned[0]) {
                            setFeature(fBinder, 0, CASE_VIDEO_MODE, 0, 255);
                        }
                        setFeature(fBinder, 0, CASE_AUTO_NORMAL, 2, 255);
                        log(logFile, "shutdown restored AUTO_P3");
                    } catch (Throwable ignored) {}
                }
            }));

            log(logFile, "warhol_display ready IDisplayFeature v" + ver);

            int lastCase = -1;
            int lastModeId = -1;
            int lastOsie = -1;

            while (true) {
                try {
                    int cm = readIntSetting("secure", "oplus_customize_color_mode", 10);
                    float lvl = readFloatSetting("secure", "oplus_customize_display_level", 0.5f);
                    int osie = readIntSetting("secure", "osie_video_display_switch", 0);

                    int wantCase = mapColorModeToCase(cm);
                    int wantModeId = mapTempToModeId(wantCase, lvl);

                    boolean changed = false;
                    if (wantCase != lastCase || wantModeId != lastModeId) {
                        setFeature(b, 0, wantCase, wantModeId, 255);
                        lastCase = wantCase;
                        lastModeId = wantModeId;
                        changed = true;
                        log(logFile, "apply color_mode=" + cm + " -> " + caseName(wantCase) + " modeId=" + wantModeId);
                    }

                    if (osie != lastOsie) {
                        if (osie == 1) {
                            setFeature(b, 0, CASE_VIDEO_MODE, 1, 255);
                            videoOwned[0] = true;
                            log(logFile, "apply osie_video=1 -> VIDEO(lut4)");
                        } else if (lastOsie == 1) {
                            setFeature(b, 0, CASE_VIDEO_MODE, 0, 255);
                            setFeature(b, 0, wantCase, wantModeId, 255);
                            videoOwned[0] = false;
                            log(logFile, "apply osie_video=0 -> restored " + caseName(wantCase));
                        }
                        lastOsie = osie;
                        changed = true;
                    }

                    if (changed) {
                        writeState(stateDir, "status",
                            "color_mode=" + cm + " hal=" + caseName(wantCase) + " temp_mode=" + wantModeId + " osie=" + osie);
                    }
                } catch (Throwable t) {
                    log(logFile, "loop_err=" + t);
                }
                Thread.sleep(2000);
            }
        }
    }
}
