package com.warhol.portfix;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * System stability, dual-ALS & UI haptics polish hooks for Xiaomi 17T Pro (warhol):
 * 1. Silences continuous NullPointerException stack traces in system_server, SystemUI,
 *    Launcher, and Settings caused by absent OPPO vendor HALs
 *    (IOplusProject in ProjectManager, IPerformance in PerformanceManager).
 * 2. Bridges ColorOS SensorDelegate dual-light-sensor lookup to Xiaomi's native
 *    front (android.sensor.light / tcs3720_als) and rear (xiaomi.sensor.lux_b / sip2326_back) sensors.
 * 3. Remaps OPPO proprietary UI haptic feedback constants (300..320, e.g. 307) in
 *    VibratorManagerService.performHapticFeedbackInternal to standard Android constants
 *    so ColorOS UI switches, sliders, and gestures vibrate cleanly on Xiaomi's vibrator HAL.
 */
public class SystemPolishHook implements IXposedHookLoadPackage {
    private static final String TAG = "[WarholPortFix.Polish] ";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        String pkg = lpparam.packageName;
        boolean isSystem = "android".equals(pkg);
        boolean isUiPkg = "com.android.launcher".equals(pkg)
                || "com.android.systemui".equals(pkg)
                || "com.android.settings".equals(pkg);

        if (!isSystem && !isUiPkg) {
            return;
        }

        ClassLoader cl = lpparam.classLoader;

        // 1. Silence ProjectManager.getProjectService() NPE spam
        Class<?> projMgr = XposedHelpers.findClassIfExists("android.os.ProjectManager", cl);
        if (projMgr != null) {
            XposedBridge.hookAllMethods(projMgr, "getProjectService", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(null);
                }
            });
            XposedBridge.log(TAG + "Hooked ProjectManager.getProjectService in " + pkg);
        }

        // 2. Silence PerformanceManager.getPerformanceService() NPE spam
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

        if (!isSystem) {
            return;
        }

        // 3. Enable dual front + rear ambient light sensor in SensorDelegate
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

        // 4. Remap OPPO proprietary haptic constants (300..320, e.g. 307) to standard Android effects
        Class<?> vibSvc = XposedHelpers.findClassIfExists(
                "com.android.server.vibrator.VibratorManagerService", cl);
        if (vibSvc != null) {
            XposedBridge.hookAllMethods(vibSvc, "performHapticFeedbackInternal", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null) return;
                    // Signature: (int uid, int displayId, String opPkg, int constant, boolean always, String reason, ...)
                    // constant is the 3rd int (index 3)
                    if (param.args.length > 3 && param.args[3] instanceof Integer) {
                        int c = (Integer) param.args[3];
                        if (c >= 300 && c <= 320) {
                            // 307 = light UI tick (switches/sliders/back); map to CLOCK_TICK (4)
                            // others in 300..320 -> CONTEXT_CLICK (6)
                            param.args[3] = (c == 307 || c == 302 || c == 303) ? 4 : 6;
                        }
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked VibratorManagerService.performHapticFeedbackInternal (300..320 remap)");
        }

        // 5. Silence ColorTouchNodeManagerService IOplusTouch NPE spam in system_server
        Class<?> touchNodeSvc = XposedHelpers.findClassIfExists(
                "com.android.server.wm.ColorTouchNodeManagerService", cl);
        if (touchNodeSvc != null) {
            XposedBridge.hookAllMethods(touchNodeSvc, "getOplusTouchService", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(null);
                }
            });
            XposedBridge.log(TAG + "Hooked ColorTouchNodeManagerService.getOplusTouchService (no-op)");
        }
    }
}
