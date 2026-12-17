import android.os.*;
import java.io.*;

public class ChargeBridge {
    private static final String DESC = "vendor.xiaomi.hardware.micharge.IMiCharge";
    private static final String SVC = DESC + "/default";
    private static final int TX_GET_CAP = 2;
    private static final int TX_GET_FULL = 3;
    private static final int TX_GET_CYCLES = 5;
    private static final int TX_GET_SOH = 8;
    private static final int TX_GET_PWR_MAX = 14;
    private static final int TX_GET_FAST_STAT = 16;
    private static final int TX_GET_INPUT_SUSPEND = 17;
    private static final int TX_GET_NIGHT = 19;
    private static final int TX_GET_QC_TYPE = 23;
    private static final int TX_GET_USB_I = 28;
    private static final int TX_GET_USB_V = 29;
    private static final int TX_SET_INPUT_SUSPEND = 42;
    private static final int TX_SET_NIGHT = 44;
    private static final int TX_VERSION = 16777215;

    static {
        // Optional JNI fallback if ServiceManager.checkService returns null
    }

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

    private static int readIntSetting(String ns, String key, int def) {
        try {
            java.lang.Process p = new ProcessBuilder("settings", "get", ns, key).start();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String s = br.readLine();
                p.waitFor();
                if (s != null) {
                    s = s.trim();
                    if (!s.isEmpty() && !"null".equals(s)) return Integer.parseInt(s);
                }
            }
        } catch (Exception ignored) {}
        return def;
    }

    private static boolean setSuspendVerified(IBinder b, boolean enable) throws Exception {
        String target = enable ? "1" : "0";
        int rc = setStr(b, TX_SET_INPUT_SUSPEND, target);
        if (rc != 0) {
            System.out.println("setInputSuspendState(" + target + ") rc=" + rc);
        }
        for (int i = 0; i < 5; i++) {
            String cur = getStr(b, TX_GET_INPUT_SUSPEND);
            if (target.equals(cur)) return true;
            Thread.sleep(80);
        }
        return false;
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
        System.out.println(line);
        if (logFile != null) {
            try (FileWriter fw = new FileWriter(logFile, true)) { fw.write(line + "\n"); } catch (Exception ignored) {}
        }
    }

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "info";
        IBinder b = getBinder();
        int ver = getVersion(b);
        if (ver != 2) throw new IllegalStateException("Unexpected IMiCharge version: " + ver);

        if ("info".equals(mode)) {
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
            System.out.println("input_suspend=" + getStr(b, TX_GET_INPUT_SUSPEND));
            System.out.println("night_charging=" + getStr(b, TX_GET_NIGHT));
            return;
        }

        if ("test".equals(mode)) {
            String before = getStr(b, TX_GET_INPUT_SUSPEND);
            String sysBefore = readSys("/sys/class/power_supply/battery/input_suspend");
            System.out.println("before hal=" + before + " sysfs=" + sysBefore);
            if (!"0".equals(before)) {
                System.out.println("Already suspended, aborting test safely");
                return;
            }
            boolean onOk = setSuspendVerified(b, true);
            String midHal = getStr(b, TX_GET_INPUT_SUSPEND);
            String midSys = readSys("/sys/class/power_supply/battery/input_suspend");
            String midStat = readSys("/sys/class/power_supply/battery/status");
            System.out.println("after_on ok=" + onOk + " hal=" + midHal + " sysfs=" + midSys + " status=" + midStat);
            Thread.sleep(600);
            boolean offOk = setSuspendVerified(b, false);
            String endHal = getStr(b, TX_GET_INPUT_SUSPEND);
            String endSys = readSys("/sys/class/power_supply/battery/input_suspend");
            String endStat = readSys("/sys/class/power_supply/battery/status");
            System.out.println("after_off ok=" + offOk + " hal=" + endHal + " sysfs=" + endSys + " status=" + endStat);
            return;
        }

        if ("restore".equals(mode)) {
            boolean ok = setSuspendVerified(b, false);
            System.out.println("restore input_suspend=0 ok=" + ok);
            return;
        }

        if ("daemon".equals(mode)) {
            File stateDir = new File(args.length > 1 ? args[1] : "/data/local/tmp/whcharge/state");
            stateDir.mkdirs();
            File logFile = new File(stateDir, "log");
            final boolean[] owned = { false };
            final File fStateDir = stateDir;
            final File fLogFile = logFile;
            final IBinder fBinder = b;
            Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
                public void run() {
                    if (owned[0]) {
                        try {
                            boolean ok = setSuspendVerified(fBinder, false);
                            writeState(fStateDir, "owned", "0");
                            log(fLogFile, "shutdown restore=0 ok=" + ok);
                        } catch (Throwable ignored) {}
                    }
                }
            }));

            log(logFile, "warhol_charge ready IMiCharge v" + ver);
            writeState(stateDir, "owned", "0");

            boolean lastWant = false;
            String lastReason = "init";
            while (true) {
                try {
                    int protOn = readIntSetting("system", "charge_protection_current_state", 0);
                    int protLevel = readIntSetting("system", "regular_charge_protection_open_power_level", 80);
                    if (protLevel < 50 || protLevel > 95) protLevel = 80;
                    int bypassOn = readIntSetting("system", "bypass_charge_state", 0);
                    int usbOnline = "1".equals(readSys("/sys/class/power_supply/usb/online")) ? 1 : 0;
                    int wlsOnline = "1".equals(readSys("/sys/class/power_supply/wireless/online")) ? 1 : 0;
                    boolean plugged = (usbOnline == 1 || wlsOnline == 1);
                    int cap = 50;
                    try { cap = Integer.parseInt(getStr(b, TX_GET_CAP)); } catch (Exception ignored) {}
                    String curSusp = getStr(b, TX_GET_INPUT_SUSPEND);

                    boolean wantSuspend = false;
                    String reason = "normal";
                    if (plugged) {
                        if (bypassOn == 1 && cap >= 20) {
                            wantSuspend = true;
                            reason = "bypass(cap=" + cap + ")";
                        } else if (protOn == 1) {
                            if (cap >= protLevel || (owned[0] && cap > protLevel - 2)) {
                                wantSuspend = true;
                                reason = "limit(" + cap + ">=" + protLevel + ")";
                            }
                        }
                    }

                    if (wantSuspend) {
                        if (!"1".equals(curSusp)) {
                            boolean ok = setSuspendVerified(b, true);
                            if (ok) {
                                owned[0] = true;
                                writeState(stateDir, "owned", "1");
                                log(logFile, "suspend=1 reason=" + reason);
                            }
                        } else if (!lastWant) {
                            log(logFile, "already suspended externally reason=" + reason);
                        }
                    } else {
                        if (owned[0]) {
                            boolean ok = setSuspendVerified(b, false);
                            owned[0] = false;
                            writeState(stateDir, "owned", "0");
                            log(logFile, "restore=0 ok=" + ok + " cap=" + cap + " plugged=" + plugged);
                        }
                    }
                    if (!reason.equals(lastReason)) {
                        writeState(stateDir, "status", "plugged=" + plugged + " cap=" + cap + " prot=" + protOn + "@" + protLevel + " bypass=" + bypassOn + " suspend=" + (wantSuspend ? 1 : 0) + " owned=" + (owned[0] ? 1 : 0));
                        lastReason = reason;
                    }
                    lastWant = wantSuspend;
                } catch (Throwable t) {
                    log(logFile, "loop_err=" + t);
                }
                Thread.sleep(3000);
            }
        }
    }
}
