import android.os.*;
import android.util.Xml;
import org.xmlpull.v1.XmlPullParser;
import java.io.*;
import java.util.*;

/**
 * Event-driven Xiaomi IMiCharge v2 & MT6379 charging bridge for ColorOS 17 on warhol.
 *
 * Zero-fork steady-state design:
 *  - Watches /data/system/users/0/ via kernel inotify (FileObserver) for instant (~200ms)
 *    reaction to ColorOS charging settings changes, reading settings_system.xml directly in-process.
 *  - Tracks plug/unplug and SOC via 3 tiny local sysfs reads (2s plugged / 5s unplugged),
 *    calling IMiCharge Binder HAL ONLY on actual state transitions (0 polling IPC, 0 dmesg spam).
 *
 * Bridges:
 *  - Charging Limit (regular_charge_protection_switch_state + open_power_level) -> input_suspend w/ 2% hysteresis + UI sync
 *  - Smart Charging Protection (smart_charge_protection_status) -> 80% hold via input_suspend
 *  - Game Bypass Charging (bypass_charge_state) -> MT6379 hardware primary_chg/bypass_mode (fallback: input_suspend)
 *  - Cool Charging (oplus_battery_cool_charge) -> IMiCharge setCoolModeState (TX 41)
 */
public class ChargeBridge {
    private static final String DESC = "vendor.xiaomi.hardware.micharge.IMiCharge";
    private static final String SVC = DESC + "/default";
    private static final int TX_GET_CAP = 2;
    private static final int TX_GET_FULL = 3;
    private static final int TX_GET_CYCLES = 5;
    private static final int TX_GET_SOH = 8;
    private static final int TX_GET_PWR_MAX = 14;
    private static final int TX_GET_COOL = 15;
    private static final int TX_GET_FAST_STAT = 16;
    private static final int TX_GET_INPUT_SUSPEND = 17;
    private static final int TX_GET_NIGHT = 19;
    private static final int TX_GET_QC_TYPE = 23;
    private static final int TX_GET_USB_I = 28;
    private static final int TX_GET_USB_V = 29;
    private static final int TX_SET_COOL = 41;
    private static final int TX_SET_INPUT_SUSPEND = 42;
    private static final int TX_SET_NIGHT = 44;
    private static final int TX_VERSION = 16777215;

    private static final String SETTINGS_DIR = "/data/system/users/0";
    private static final String XML_SYSTEM = SETTINGS_DIR + "/settings_system.xml";

    private static final String SYS_USB_ONLINE = "/sys/class/power_supply/usb/online";
    private static final String SYS_USB_PRESENT = "/sys/class/power_supply/usb/present";
    private static final String SYS_WLS_ONLINE = "/sys/class/power_supply/wireless/online";
    private static final String SYS_WLS_VOLTAGE = "/sys/class/power_supply/wireless/voltage_now";
    private static final String SYS_CAPACITY = "/sys/class/power_supply/battery/capacity";
    private static final String SYS_STATUS = "/sys/class/power_supply/battery/status";
    private static final String SYS_INPUT_SUSPEND = "/sys/class/power_supply/battery/input_suspend";
    private static final String SYS_BYPASS_MODE = "/sys/class/power_supply/primary_chg/bypass_mode";

    private static final long TICK_PLUGGED_MS = 2000L;
    private static final long TICK_UNPLUGGED_MS = 5000L;

    private static IBinder sBinder;
    private static Handler sHandler;
    private static File sStateDir;
    // Strong static reference so GC never finalizes the inotify watcher
    private static FileObserver sSettingsObserver;

    private static final Map<String, String> sSysCache = new HashMap<>();
    private static long sLastSysMtime = -1L;

    private static boolean sSuspendOwned = false;
    private static boolean sBypassOwned = false;
    private static int sLastCool = -1;
    private static int sLastUiPaused = -1;
    private static String sLastSummary = "";
    private static boolean sLastPlugged = false;
    private static int sLastCap = -1;
    private static int sLastSuspRaw = -1;

    private static IBinder getBinder() throws Exception {
        Class<?> sm = Class.forName("android.os.ServiceManager");
        IBinder b = (IBinder) sm.getMethod("checkService", String.class).invoke(null, SVC);
        if (b == null) throw new IllegalStateException("IMiCharge binder null");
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

    private static String getStr(IBinder b, int tx) throws Exception {
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            in.writeInterfaceToken(DESC);
            if (!b.transact(tx, in, out, 0)) throw new IllegalStateException("tx " + tx + " failed");
            out.readException();
            String s = out.readString();
            return s == null ? "" : s.trim();
        } finally {
            in.recycle();
            out.recycle();
        }
    }

    private static int setStr(IBinder b, int tx, String val) throws Exception {
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            in.writeInterfaceToken(DESC);
            in.writeString(val);
            if (!b.transact(tx, in, out, 0)) throw new IllegalStateException("set tx " + tx + " failed");
            out.readException();
            return out.readInt();
        } finally {
            in.recycle();
            out.recycle();
        }
    }

    private static String readSys(String path) {
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            String s = br.readLine();
            return s == null ? "" : s.trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static int readSysInt(String path, int def) {
        String s = readSys(path);
        if (s.isEmpty()) return def;
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
    }

    private static boolean writeSys(String path, String val) {
        try (FileWriter fw = new FileWriter(path)) {
            fw.write(val);
            fw.flush();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static synchronized void reloadSettingsXmlIfNeeded(boolean force) {
        File f = new File(XML_SYSTEM);
        long mtime = f.lastModified();
        if (!force && mtime > 0 && mtime == sLastSysMtime && !sSysCache.isEmpty()) return;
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
            sSysCache.clear();
            sSysCache.putAll(parsed);
            sLastSysMtime = mtime;
        } catch (Throwable t) {
            log("xml_read_err=" + t);
        }
    }

    private static int getSysSetting(String key, int def) {
        String v = sSysCache.get(key);
        if (v == null || v.isEmpty() || "null".equals(v)) return def;
        try { return Integer.parseInt(v.trim()); } catch (Exception e) { return def; }
    }

    private static void putSystemSettingOnTransition(String key, int val) {
        try {
            java.lang.Process p = new ProcessBuilder("/system/bin/cmd", "settings", "put", "system", key, String.valueOf(val))
                    .redirectErrorStream(true).start();
            p.waitFor();
        } catch (Throwable t) {
            log("put_err " + key + "=" + val + ": " + t);
        }
    }

    private static void syncColorOsProtectionUi(boolean paused) {
        int want = paused ? 1 : 0;
        int curState = getSysSetting("charge_protection_current_state", 0);
        int curStatus = getSysSetting("regular_charge_protection_status", 0);
        if (want == sLastUiPaused && curState == want && curStatus == want) return;
        sLastUiPaused = want;
        if (curState != want) {
            putSystemSettingOnTransition("charge_protection_current_state", want);
            sSysCache.put("charge_protection_current_state", String.valueOf(want));
        }
        if (curStatus != want) {
            putSystemSettingOnTransition("regular_charge_protection_status", want);
            sSysCache.put("regular_charge_protection_status", String.valueOf(want));
        }
    }

    private static boolean isHardwareBypassActive() {
        String s = readSys(SYS_BYPASS_MODE).toLowerCase();
        return s.contains("bypass") && !s.contains("off");
    }

    private static boolean setHardwareBypass(boolean enable) {
        if (!writeSys(SYS_BYPASS_MODE, enable ? "1" : "0")) return false;
        for (int i = 0; i < 4; i++) {
            if (isHardwareBypassActive() == enable) return true;
            SystemClock.sleep(50);
        }
        return isHardwareBypassActive() == enable;
    }

    private static boolean setSuspendVerified(IBinder b, boolean enable) throws Exception {
        String target = enable ? "1" : "0";
        int rc = setStr(b, TX_SET_INPUT_SUSPEND, target);
        if (rc != 0) {
            writeSys(SYS_INPUT_SUSPEND, target);
        }
        for (int i = 0; i < 6; i++) {
            if (target.equals(readSys(SYS_INPUT_SUSPEND))) return true;
            SystemClock.sleep(60);
        }
        return target.equals(getStr(b, TX_GET_INPUT_SUSPEND));
    }

    private static void writeState(File dir, String name, String val) {
        if (dir == null) return;
        try {
            File tmp = new File(dir, name + ".tmp");
            try (FileWriter fw = new FileWriter(tmp)) { fw.write(val + "\n"); }
            tmp.renameTo(new File(dir, name));
        } catch (Exception ignored) {}
    }

    private static void log(String msg) {
        System.out.println(SystemClock.elapsedRealtime() + " " + msg);
        System.out.flush();
    }

    private static boolean isCableOrWirelessPlugged() {
        // usb/online drops to 0 when input_suspend=1, whereas usb/present stays 1 while cable is physically attached!
        if (readSysInt(SYS_USB_PRESENT, 0) == 1 || readSysInt(SYS_USB_ONLINE, 0) == 1) return true;
        if (readSysInt(SYS_WLS_ONLINE, 0) == 1) return true;
        if (sSuspendOwned && readSysInt(SYS_WLS_VOLTAGE, 0) > 3000000) return true;
        return false;
    }

    private static synchronized void evaluate(String trigger, boolean reloadXml) {
        try {
            if (reloadXml) reloadSettingsXmlIfNeeded(false);

            int regSwitch = getSysSetting("regular_charge_protection_switch_state", 0);
            int protLevel = getSysSetting("regular_charge_protection_open_power_level", 80);
            if (protLevel < 50 || protLevel > 95) protLevel = 80;
            int smartStatus = getSysSetting("smart_charge_protection_status", 0);
            int bypassOn = getSysSetting("bypass_charge_state", 0);
            int coolOn = getSysSetting("oplus_battery_cool_charge", 0);

            boolean plugged = isCableOrWirelessPlugged();
            int cap = readSysInt(SYS_CAPACITY, 50);
            int curSuspRaw = readSysInt(SYS_INPUT_SUSPEND, 0);

            sLastPlugged = plugged;
            sLastCap = cap;
            sLastSuspRaw = curSuspRaw;

            // 1. Cool charging mode (only calls HAL on change)
            int wantCool = (coolOn == 1) ? 1 : 0;
            if (wantCool != sLastCool) {
                try {
                    setStr(sBinder, TX_SET_COOL, String.valueOf(wantCool));
                    sLastCool = wantCool;
                    log("cool_mode=" + wantCool + " trigger=" + trigger);
                } catch (Throwable t) {
                    log("cool_mode err=" + t);
                }
            }

            // 2. Game Bypass Charging (MT6379 hardware bypass preferred, input_suspend fallback)
            boolean wantHwBypass = plugged && bypassOn == 1 && cap >= 20;
            boolean bypassFallbackSuspend = false;
            if (wantHwBypass) {
                if (!sBypassOwned && !isHardwareBypassActive()) {
                    if (setHardwareBypass(true)) {
                        sBypassOwned = true;
                        writeState(sStateDir, "owned", "1");
                        log("bypass_mode=1 cap=" + cap + " trigger=" + trigger);
                    } else {
                        bypassFallbackSuspend = true;
                    }
                } else if (isHardwareBypassActive()) {
                    sBypassOwned = true;
                }
            } else if (sBypassOwned || isHardwareBypassActive()) {
                boolean ok = setHardwareBypass(false);
                sBypassOwned = false;
                log("bypass_mode=0 ok=" + ok + " cap=" + cap + " plugged=" + plugged + " trigger=" + trigger);
            }

            // 3. Regular Charging Limit & Smart Charging Protection
            boolean protEnabled = (regSwitch == 1) || (smartStatus == 1);
            int effLimit = (regSwitch == 1 && smartStatus == 1)
                    ? Math.min(protLevel, 80)
                    : (smartStatus == 1 ? 80 : protLevel);

            boolean wantLimitSuspend = false;
            String reason = "normal";
            if (wantHwBypass && !bypassFallbackSuspend) {
                reason = "hw_bypass(cap=" + cap + ")";
            } else if (bypassFallbackSuspend) {
                wantLimitSuspend = true;
                reason = "bypass_susp(cap=" + cap + ")";
            } else if (plugged && protEnabled) {
                if (cap >= effLimit || (sSuspendOwned && cap > effLimit - 2)) {
                    wantLimitSuspend = true;
                    reason = "limit(" + cap + ">=" + effLimit + ")";
                }
            }

            boolean curSusp = (curSuspRaw == 1);
            if (wantLimitSuspend) {
                if (!curSusp) {
                    boolean ok = setSuspendVerified(sBinder, true);
                    if (ok) {
                        sSuspendOwned = true;
                        sLastSuspRaw = 1;
                        writeState(sStateDir, "owned", "1");
                        log("suspend=1 reason=" + reason + " trigger=" + trigger);
                    }
                } else if (!sSuspendOwned) {
                    sSuspendOwned = true;
                    writeState(sStateDir, "owned", "1");
                }
                if (protEnabled) syncColorOsProtectionUi(true);
            } else {
                if (sSuspendOwned || (curSusp && "1".equals(readSys(new File(sStateDir, "owned").getPath())))) {
                    boolean ok = setSuspendVerified(sBinder, false);
                    sSuspendOwned = false;
                    sLastSuspRaw = 0;
                    log("restore=0 ok=" + ok + " cap=" + cap + " plugged=" + plugged + " trigger=" + trigger);
                }
                if (!sBypassOwned) {
                    writeState(sStateDir, "owned", "0");
                }
                syncColorOsProtectionUi(false);
            }

            String summary = "plugged=" + plugged
                    + " cap=" + cap
                    + " prot=" + (protEnabled ? 1 : 0) + "@" + effLimit
                    + " bypass=" + bypassOn
                    + " hw_bypass=" + (sBypassOwned ? 1 : 0)
                    + " suspend=" + (sSuspendOwned ? 1 : 0)
                    + " cool=" + wantCool
                    + " reason=" + reason;
            if (!summary.equals(sLastSummary)) {
                writeState(sStateDir, "status", summary);
                sLastSummary = summary;
            }
        } catch (Throwable t) {
            log("eval_err=" + t);
        }
    }

    private static void restoreAll(IBinder b) {
        try {
            boolean sOk = setSuspendVerified(b, false);
            boolean bOk = true;
            if (isHardwareBypassActive()) bOk = setHardwareBypass(false);
            try { setStr(b, TX_SET_COOL, "0"); } catch (Throwable ignored) {}
            writeState(sStateDir, "owned", "0");
            log("restore_all suspend_ok=" + sOk + " bypass_ok=" + bOk);
        } catch (Throwable t) {
            log("restore_err=" + t);
        }
    }

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "info";
        IBinder b = getBinder();
        int ver = getVersion(b);
        if (ver != 2) throw new IllegalStateException("Unexpected IMiCharge version: " + ver);
        sBinder = b;

        if ("info".equals(mode)) {
            reloadSettingsXmlIfNeeded(true);
            System.out.println("IMiCharge_ver=" + ver);
            System.out.println("capacity=" + getStr(b, TX_GET_CAP));
            System.out.println("charge_full=" + getStr(b, TX_GET_FULL));
            System.out.println("cycle_count=" + getStr(b, TX_GET_CYCLES));
            System.out.println("soh=" + getStr(b, TX_GET_SOH));
            System.out.println("power_max=" + getStr(b, TX_GET_PWR_MAX));
            System.out.println("fast_status=" + getStr(b, TX_GET_FAST_STAT));
            System.out.println("quick_charge_type=" + getStr(b, TX_GET_QC_TYPE));
            System.out.println("usb_v=" + getStr(b, TX_GET_USB_V));
            System.out.println("usb_i=" + getStr(b, TX_GET_USB_I));
            System.out.println("input_suspend=" + readSys(SYS_INPUT_SUSPEND));
            System.out.println("bypass_mode=" + readSys(SYS_BYPASS_MODE));
            System.out.println("cool_mode=" + getStr(b, TX_GET_COOL));
            System.out.println("night_charging=" + getStr(b, TX_GET_NIGHT));
            System.out.println("xml_prot=" + getSysSetting("regular_charge_protection_switch_state", 0)
                    + "@" + getSysSetting("regular_charge_protection_open_power_level", 80)
                    + " bypass=" + getSysSetting("bypass_charge_state", 0)
                    + " cool=" + getSysSetting("oplus_battery_cool_charge", 0));
            return;
        }

        if ("test".equals(mode)) {
            String before = readSys(SYS_INPUT_SUSPEND);
            System.out.println("before suspend=" + before + " bypass=" + readSys(SYS_BYPASS_MODE));
            if (!"0".equals(before)) {
                System.out.println("Already suspended, aborting test safely");
                return;
            }
            boolean onOk = setSuspendVerified(b, true);
            System.out.println("after_on ok=" + onOk + " sysfs=" + readSys(SYS_INPUT_SUSPEND) + " status=" + readSys(SYS_STATUS));
            Thread.sleep(600);
            boolean offOk = setSuspendVerified(b, false);
            System.out.println("after_off ok=" + offOk + " sysfs=" + readSys(SYS_INPUT_SUSPEND) + " status=" + readSys(SYS_STATUS));
            return;
        }

        if ("restore".equals(mode)) {
            sStateDir = new File(args.length > 1 ? args[1] : "/data/local/tmp/whcharge/state");
            restoreAll(b);
            return;
        }

        if ("daemon".equals(mode)) {
            sStateDir = new File(args.length > 1 ? args[1] : "/data/local/tmp/whcharge/state");
            sStateDir.mkdirs();

            if ("1".equals(readSys(new File(sStateDir, "owned").getPath()))) {
                sSuspendOwned = (readSysInt(SYS_INPUT_SUSPEND, 0) == 1);
                sBypassOwned = isHardwareBypassActive();
            }

            if (Looper.myLooper() == null) Looper.prepareMainLooper();
            sHandler = new Handler(Looper.myLooper());

            Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
                public void run() {
                    if (sSuspendOwned || sBypassOwned) {
                        restoreAll(sBinder);
                    }
                }
            }));

            final Runnable debouncedXmlEval = new Runnable() {
                @Override
                public void run() {
                    evaluate("xml_inotify", true);
                }
            };
            final Runnable scheduleXmlEval = new Runnable() {
                @Override
                public void run() {
                    sHandler.removeCallbacks(debouncedXmlEval);
                    sHandler.postDelayed(debouncedXmlEval, 60);
                }
            };

            sSettingsObserver = new FileObserver(SETTINGS_DIR, FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE) {
                @Override
                public void onEvent(int event, String path) {
                    if ("settings_system.xml".equals(path)) {
                        scheduleXmlEval.run();
                    }
                }
            };
            sSettingsObserver.startWatching();

            // Pure local 3-file sysfs check (0 forks, 0 XML reads, 0 Binder IPC unless state changed)
            final Runnable sysfsTick = new Runnable() {
                @Override
                public void run() {
                    boolean plugged = isCableOrWirelessPlugged();
                    int cap = readSysInt(SYS_CAPACITY, 50);
                    int susp = readSysInt(SYS_INPUT_SUSPEND, 0);
                    long mtime = new File(XML_SYSTEM).lastModified();
                    if (plugged != sLastPlugged || cap != sLastCap || susp != sLastSuspRaw) {
                        evaluate("sysfs", mtime != sLastSysMtime);
                    } else if (mtime > 0 && mtime != sLastSysMtime) {
                        evaluate("xml_mtime", true);
                    }
                    sHandler.postDelayed(this, plugged ? TICK_PLUGGED_MS : TICK_UNPLUGGED_MS);
                }
            };

            log("warhol_charge ready IMiCharge v" + ver + " (inotify+sysfs)");
            reloadSettingsXmlIfNeeded(true);
            evaluate("init", false);
            sHandler.postDelayed(sysfsTick, sLastPlugged ? TICK_PLUGGED_MS : TICK_UNPLUGGED_MS);
            Looper.loop();
        }
    }
}
