package com.warhol.portfix;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * System stability, dual-ALS & haptic polish hooks for Xiaomi 17T Pro (warhol):
 * 1. Silences continuous NullPointerException stack traces in system_server, Launcher,
 *    SystemUI, and Settings caused by absent OPPO vendor HALs (IOplusProject, IPerformance).
 * 2. Bridges ColorOS SensorDelegate dual-light-sensor lookup to Xiaomi's native
 *    front (android.sensor.light / tcs3720_als) and rear (xiaomi.sensor.lux_b / sip2326_back) sensors.
 * 3. Maps unsupported ColorOS haptic feedback constants (300..320, e.g. 307 in Settings/sliders)
 *    to standard AOSP haptic constants supported by Xiaomi's aw86927 linear motor.
 */
public class SystemPolishHook implements IXposedHookLoadPackage {
    private static final String TAG = "[WarholPortFix.Polish] ";

    private static int mapOplusHaptic(int constant) {
        switch (constant) {
            case 303:
            case 306:
                return 3; // KEYBOARD_TAP (medium click)
            case 304:
                return 0; // LONG_PRESS (strong click)
            default:
                return 4; // CLOCK_TICK (crisp light linear tick, incl. 302/305/307/308)
        }
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        String pkg = lpparam.packageName;
        boolean isSystemServer = "android".equals(pkg);
        boolean isUiPkg = "com.android.launcher".equals(pkg)
                || "com.android.systemui".equals(pkg)
                || "com.android.settings".equals(pkg);

        if (!isSystemServer && !isUiPkg) {
            return;
        }

        ClassLoader cl = lpparam.classLoader;

        // 1. Silence ProjectManager & PerformanceManager NPE spam across system_server + UI apps
        Class<?> projMgr = XposedHelpers.findClassIfExists("android.os.ProjectManager", cl);
        if (projMgr != null) {
            XposedBridge.hookAllMethods(projMgr, "getProjectService", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(null);
                }
            });
            if (isSystemServer) {
                XposedBridge.log(TAG + "Hooked ProjectManager.getProjectService (no-op)");
            }
        }

        Class<?> perfMgr = XposedHelpers.findClassIfExists("android.os.PerformanceManager", cl);
        if (perfMgr != null) {
            XposedBridge.hookAllMethods(perfMgr, "getPerformanceService", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(null);
                }
            });
            XposedBridge.log(TAG + "Hooked PerformanceManager.getPerformanceService in " + pkg);
        }

        if (!isSystemServer) {
            return;
        }

        // 2. Enable dual front + rear ambient light sensor in SensorDelegate
        Class<?> sensorDelegate = XposedHelpers.findClassIfExists(
                "com.android.server.display.feature.ambience.events.delegate.SensorDelegate", cl);
        if (sensorDelegate != null) {
            XposedBridge.hookAllMethods(sensorDelegate, "findMainLightSensor", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0) {
                        param.args[0] = "android.sensor.light";
                    }
                }
            });
            XposedBridge.hookAllMethods(sensorDelegate, "findAuxLightSensor", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0) {
                        param.args[0] = "xiaomi.sensor.lux_b";
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked SensorDelegate dual light sensor (tcs3720_als + xiaomi.sensor.lux_b)");
        }

        // 3. Map ColorOS haptic feedback constants (300..320) to standard AOSP haptic constants
        Class<?> vibSvc = XposedHelpers.findClassIfExists(
                "com.android.server.vibrator.VibratorManagerService", cl);
        if (vibSvc != null) {
            XposedBridge.hookAllMethods(vibSvc, "performHapticFeedbackInternal", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 4) return;
                    if (!(param.args[3] instanceof Integer)) return;
                    int constant = ((Integer) param.args[3]).intValue();
                    if (constant >= 300 && constant <= 320) {
                        param.args[3] = Integer.valueOf(mapOplusHaptic(constant));
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked VibratorManagerService.performHapticFeedbackInternal (Oplus 300..320 -> AOSP)");
        }
    }
}
