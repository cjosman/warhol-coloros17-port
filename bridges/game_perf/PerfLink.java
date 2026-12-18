import android.os.*;
import java.lang.reflect.*;
import java.io.*;
import java.util.concurrent.*;

/**
 * Bridges ColorOS Game Assistant Performance Mode (profile=2) to Xiaomi UniPerf (MTK hint 54).
 * Supports sustained boost renewal while a game is actively running in Performance Mode,
 * with thermal (10-41 C), battery (>=15%), and power-saver safety guards.
 */
public class PerfLink {
    static Object client;
    static Method request, release;
    static long handle;

    static void log(String msg) {
        System.out.println(SystemClock.elapsedRealtime() + " " + msg);
        System.out.flush();
    }

    static void init() throws Exception {
        if (android.os.Process.myUid() != 2000) throw new SecurityException();
        Class<?> cls = Class.forName("com.xiaomi.uniperf.UniperfClient");
        client = cls.getConstructor().newInstance();
        request = cls.getMethod("UniperfHint", long.class, int.class, int.class, int.class, String.class);
        release = cls.getMethod("UniperfRelease", long.class);
        if (!Boolean.TRUE.equals(cls.getMethod("getUniperfservice").invoke(null))) {
            throw new IOException("UniPerf offline");
        }
        Class.forName("com.xiaomi.uniperf.UniperfHandleController");
        log("client ready (sustained mode)");
    }

    static String command(String... args) throws Exception {
        java.lang.Process p = new ProcessBuilder(args).start();
        if (!p.waitFor(2, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            return "";
        }
        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String s = br.readLine();
            return s == null ? "" : s.trim();
        }
    }

    static String setting(String name) throws Exception {
        return command("/system/bin/cmd", "settings", "get", "global", name);
    }

    static String game() throws Exception {
        if (!"1".equals(setting("debug_gamemode_value"))) return "";
        String pkg = setting("debug_gamemode_savegame");
        return pkg.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+") ? pkg : "";
    }

    static boolean romAllowed() throws Exception {
        return "1".equals(command("/system/bin/getprop", "ro.warhol.permanent"))
                || "1".equals(command("/system/bin/getprop", "ro.gsid.image_running"));
    }

    static void boost(String pkg, int ms) throws Exception {
        if (pkg.isEmpty()) return;
        clear();
        long id = (Long) request.invoke(client, 0L, 0x1081, 4, ms, pkg);
        log("game perf request=" + id + " duration=" + ms + " pkg=" + pkg);
        if (id <= 0) throw new IOException("request rejected");
        handle = id;
    }

    static void clear() {
        if (handle <= 0) return;
        try {
            boolean ok = (Boolean) release.invoke(client, handle);
            log("release=" + handle + " result=" + ok);
        } catch (Throwable t) {
            log("release err: " + t.getMessage());
        }
        handle = 0;
    }

    public static void main(String[] args) {
        try {
            init();
            run(args[0]);
        } catch (Throwable e) {
            e.printStackTrace(System.out);
        } finally {
            clear();
        }
    }

    static int battery(String key) throws Exception {
        try (BufferedReader r = new BufferedReader(new FileReader("/sys/class/power_supply/battery/" + key))) {
            return Integer.parseInt(r.readLine().trim());
        }
    }

    static boolean safe() throws Exception {
        int temp = battery("temp"), cap = battery("capacity");
        return temp >= 100 && temp < 410 && cap >= 15 && "0".equals(setting("low_power"));
    }

    static final BlockingQueue<String> events = new ArrayBlockingQueue<>(64);

    static void input() {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(System.in))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.contains("gameinfo perf_mode_type -> ")) events.put(line.trim());
            }
        } catch (Exception e) {
            log("stream closed");
        } finally {
            events.offer("end");
        }
    }

    static void run(String arg) throws Exception {
        if (!"watch".equals(arg)) return;
        if (!"mtk".equals(command("/system/bin/getprop", "ro.mi.os.soc.vendor"))) {
            throw new IOException("missing MTK");
        }
        long start = System.currentTimeMillis();
        Thread input = new Thread(new Runnable() {
            @Override
            public void run() {
                input();
            }
        });
        input.setDaemon(true);
        input.start();

        String current = "";
        int last = -1;
        long renewAt = 0;
        File stop = new File("state/stop");

        while (!stop.exists()) {
            String line = events.poll(last == 2 ? 500 : 2000, TimeUnit.MILLISECONDS);
            if ("end".equals(line)) return;

            // Check if game exited
            if (!current.isEmpty() && !current.equals(game())) {
                clear();
                current = "";
                last = -1;
                renewAt = 0;
                log("session ended");
            }

            // Sustained Performance Mode renewal every 4.5s while game is active & safe
            if (last == 2 && !current.isEmpty()) {
                if (!safe()) {
                    if (handle > 0) {
                        clear();
                        log("paused: thermal or battery guard");
                    }
                } else if (SystemClock.elapsedRealtime() >= renewAt) {
                    if (current.equals(game()) && romAllowed()) {
                        try {
                            boost(current, 5000);
                            renewAt = SystemClock.elapsedRealtime() + 4500;
                        } catch (Throwable t) {
                            log("boost err: " + t.getMessage());
                            renewAt = SystemClock.elapsedRealtime() + 5000;
                        }
                    }
                }
            }

            if (line == null) continue;
            int sep = line.indexOf(' ');
            if (sep < 0) continue;
            long time;
            try {
                time = (long) (Double.parseDouble(line.substring(0, sep)) * 1000);
            } catch (Exception e) {
                continue;
            }
            if (time < start || System.currentTimeMillis() - time > 3000) continue;

            String mode = line.substring(line.lastIndexOf("-> ") + 3).trim();
            int next = "2".equals(mode) ? 2 : "1".equals(mode) ? 1 : "0".equals(mode) ? 0 : -1;
            String pkg = game();
            if (pkg.isEmpty()) {
                clear();
                current = "";
                last = -1;
                renewAt = 0;
                log("outside game");
                continue;
            }
            if (last == next && current.equals(pkg)) continue;

            clear();
            current = pkg;
            last = next;
            renewAt = 0;
            log("profile=" + next + " pkg=" + pkg);

            if (next == 2 && safe() && romAllowed()) {
                boost(pkg, 5000);
                renewAt = SystemClock.elapsedRealtime() + 4500;
            }
        }
    }
}
