import android.os.*;
import java.io.*;
import java.util.*;

/**
 * Event-driven Xiaomi ITouchFeature bridge for ColorOS 17 on warhol (runs as uid=2000).
 *
 * Zero-polling / zero-fork design:
 *  - Watches /data/local/tmp/whgame/state/ via kernel inotify (FileObserver) for
 *    atomic updates to touch_sync written by DisplayBridge (uid=0) on every settings/screen change.
 *  - Zero ProcessBuilder("cmd settings get") spawns in steady state, ~0.0% idle CPU.
 *
 * Bridges (strictly never touches mode 10 = Touch_Fod_Enable):
 *  - Game Mode (debug_gamemode_value)       -> mode 0 + GameTurbo 10001/10003/10004
 *  - Double-Tap to Wake (double_tap_to_wake)-> mode 14 (TOUCH_DOUBLETAP_MODE)
 *  - Single-Tap AOD (ambient_touch_to_wake) -> mode 34 (TOUCH_SINGLETAP_MODE)
 *  - Edge Mistouch Prevention               -> mode 7  (TOUCH_EDGE_FILTER)
 *  - Glove Mode                             -> mode 40 (TOUCH_GLOVE_MODE)
 */
public final class GameTouch {
    static final int MODE_GAME = 0;
    static final int MODE_EDGE_FILTER = 7;
    static final int MODE_DOUBLETAP = 14;
    static final int MODE_SINGLETAP_AOD = 34;
    static final int MODE_GLOVE = 40;
    static final int MODE_GT_FOLLOWUP = 10001;
    static final int MODE_GT_SHAKING = 10003;
    static final int MODE_GT_MISTOUCH = 10004;

    static native int mode(int v);
    static native int modeEx(int modeId, int v);

    static final String STATE_DIR = "/data/local/tmp/whgame/state";
    static final File mark = new File(STATE_DIR + "/owned");
    static final File stop = new File(STATE_DIR + "/stop");
    static final File syncFile = new File(STATE_DIR + "/touch_sync");

    static Handler handler;
    // Strong static reference so GC never finalizes the inotify watcher
    static FileObserver stateObserver;

    static boolean owned;
    static long lastSyncMtime = -1L;
    static int lastGame = -2;
    static int lastScreen = -1;
    static int lastDtw = -2;
    static int lastAodTap = -2;
    static int lastEdge = -2;
    static int lastGlove = -2;

    static void log(String s) {
        System.out.println(SystemClock.elapsedRealtime() + " " + s);
        System.out.flush();
    }

    static Map<String, Integer> readTouchSync() {
        Map<String, Integer> m = new HashMap<>();
        if (!syncFile.exists()) return m;
        try (BufferedReader br = new BufferedReader(new FileReader(syncFile))) {
            String line;
            while ((line = br.readLine()) != null) {
                int eq = line.indexOf('=');
                if (eq > 0) {
                    String k = line.substring(0, eq).trim();
                    String v = line.substring(eq + 1).trim();
                    try { m.put(k, Integer.parseInt(v)); } catch (Exception ignored) {}
                }
            }
        } catch (Throwable t) {
            log("sync_read_err=" + t);
        }
        return m;
    }

    static int getVal(Map<String, Integer> m, String key, int def) {
        Integer v = m.get(key);
        return v == null ? def : v;
    }

    static int writeVerified(int target) {
        mode(target);
        int consecutive = 0;
        for (int i = 0; i < 15; i++) {
            SystemClock.sleep(60);
            int x = mode(-1);
            consecutive = (x == target) ? consecutive + 1 : 0;
            if (consecutive >= 3) return x;
        }
        return -1;
    }

    static void applyGameTurboExtras(boolean enable) {
        try {
            modeEx(MODE_GT_FOLLOWUP, enable ? 2 : 0);
            modeEx(MODE_GT_SHAKING, enable ? 2 : 0);
            modeEx(MODE_GT_MISTOUCH, enable ? 2 : 0);
        } catch (Throwable ignored) {}
    }

    static synchronized void restore() {
        if (!owned && !mark.exists()) return;
        applyGameTurboExtras(false);
        int x = mode(-1);
        if (x == 1) x = writeVerified(0);
        log("restore=" + x);
        if (x != 0) throw new IllegalStateException("restore failed");
        mark.delete();
        owned = false;
    }

    static synchronized void updateGame(int s) throws Exception {
        if (s == lastGame) return;
        log("ColorOS=" + s + " touch=" + mode(-1));
        if (s == 1) {
            int before = mode(-1);
            if (before == 0) {
                if (!mark.createNewFile()) throw new IOException("stale state");
                owned = true;
                int now = writeVerified(1);
                log("enabled=" + now);
                if (now != 1) throw new IOException("enable failed");
                applyGameTurboExtras(true);
            } else if (before != 1) {
                throw new IOException("invalid mode");
            }
        } else {
            restore();
        }
        lastGame = s;
    }

    static synchronized void evaluate() {
        try {
            if (stop.exists()) {
                restore();
                System.exit(0);
            }
            Map<String, Integer> m = readTouchSync();
            if (m.isEmpty()) return;
            lastSyncMtime = syncFile.lastModified();

            int screen = getVal(m, "screen", 1);
            if (screen == 1 && lastScreen == 0) {
                lastDtw = -2;
                lastAodTap = -2;
                lastEdge = -2;
                lastGlove = -2;
            }
            lastScreen = screen;
            int game = (screen == 1 && getVal(m, "game", 0) == 1) ? 1 : 0;
            updateGame(game);

            int dtw = getVal(m, "dtw", 0);
            if (dtw != lastDtw) {
                int r = modeEx(MODE_DOUBLETAP, dtw);
                log("doubletap=" + dtw + " hal=" + r);
                lastDtw = dtw;
            }

            int aodTap = getVal(m, "aod", 0);
            if (aodTap != lastAodTap) {
                int r = modeEx(MODE_SINGLETAP_AOD, aodTap);
                log("singletap_aod=" + aodTap + " hal=" + r);
                lastAodTap = aodTap;
            }

            int edge = getVal(m, "edge", 0);
            if (edge != lastEdge) {
                int r = modeEx(MODE_EDGE_FILTER, edge);
                log("edge_filter=" + edge + " hal=" + r);
                lastEdge = edge;
            }

            int glove = getVal(m, "glove", 0);
            if (glove != lastGlove) {
                int r = modeEx(MODE_GLOVE, glove);
                log("glove=" + glove + " hal=" + r);
                lastGlove = glove;
            }
        } catch (Throwable t) {
            t.printStackTrace();
            restore();
            System.exit(1);
        }
    }

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Throwable t) {
            t.printStackTrace(System.out);
            System.exit(1);
        }
    }

    static void run(String[] args) throws Exception {
        if (android.os.Process.myUid() != 2000) throw new SecurityException();
        System.load("/data/local/tmp/whgame/libgame.so");
        if (args[0].equals("restore")) {
            restore();
            return;
        }
        Map<String, Integer> init = readTouchSync();
        log("init sync=" + init + " touch=" + mode(-1)
                + " dtw=" + modeEx(MODE_DOUBLETAP, -1)
                + " aod=" + modeEx(MODE_SINGLETAP_AOD, -1)
                + " edge=" + modeEx(MODE_EDGE_FILTER, -1)
                + " glove=" + modeEx(MODE_GLOVE, -1));
        if (args[0].equals("read")) return;
        if (args[0].equals("test")) {
            if (getVal(init, "game", 0) != 0 || mode(-1) != 0 || mark.exists()) throw new IllegalStateException();
            try {
                updateGame(1);
                Thread.sleep(600);
                log("verify=" + mode(-1));
                updateGame(0);
            } finally {
                restore();
            }
            return;
        }
        if (!args[0].equals("watch") || mark.exists()) throw new IllegalStateException();

        if (Looper.myLooper() == null) Looper.prepareMainLooper();
        handler = new Handler(Looper.myLooper());

        final Runnable debouncedEval = new Runnable() {
            @Override
            public void run() { evaluate(); }
        };
        final Runnable scheduleEval = new Runnable() {
            @Override
            public void run() {
                handler.removeCallbacks(debouncedEval);
                handler.postDelayed(debouncedEval, 30);
            }
        };

        stateObserver = new FileObserver(STATE_DIR, FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE | FileObserver.CREATE) {
            @Override
            public void onEvent(int event, String path) {
                if ("touch_sync".equals(path) || "stop".equals(path)) {
                    scheduleEval.run();
                }
            }
        };
        stateObserver.startWatching();

        // Gentle 10s fallback check (zero IPC, zero forks)
        final Runnable safetyTick = new Runnable() {
            @Override
            public void run() {
                if (stop.exists()) {
                    restore();
                    System.exit(0);
                }
                long mt = syncFile.lastModified();
                if (mt > 0 && mt != lastSyncMtime) {
                    evaluate();
                }
                handler.postDelayed(this, 10000);
            }
        };

        log("warhol_touch ready (inotify)");
        evaluate();
        handler.postDelayed(safetyTick, 10000);
        Looper.loop();
    }
}
