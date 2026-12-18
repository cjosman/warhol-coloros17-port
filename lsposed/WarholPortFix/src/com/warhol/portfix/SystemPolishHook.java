package com.warhol.portfix;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * System stability & sensor polish hooks for Xiaomi 17T Pro (warhol):
 * 1. Silences continuous NullPointerException stack traces in system_server caused by
 *    absent OPPO vendor HALs (IOplusProject in ProjectManager, IPerformance in PerformanceManager).
 *    All callers already handle null cleanly.
 * 2. Bridges ColorOS SensorDelegate dual-light-sensor lookup to Xiaomi's native
 *    front (android.sensor.light / tcs3720_als) and rear (xiaomi.sensor.lux_b / sip2326_back) sensors.
 */
public class SystemPolishHook implements IXposedHookLoadPackage {
    private static final String TAG = "[WarholPortFix.Polish] ";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!"android".equals(lpparam.packageName)) {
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
            XposedBridge.log(TAG + "Hooked ProjectManager.getProjectService (no-op)");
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
            XposedBridge.log(TAG + "Hooked PerformanceManager.getPerformanceService (no-op)");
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
    }
}
