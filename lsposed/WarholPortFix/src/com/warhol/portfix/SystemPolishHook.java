package com.warhol.portfix;

import android.content.Context;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * System stability, 144Hz, dual-ALS, audio & UI haptics polish hooks for Xiaomi 17T Pro (warhol):
 * 1. Silences continuous NullPointerException stack traces in system_server, SystemUI,
 *    Launcher, and Settings caused by absent OPPO vendor HALs
 *    (IOplusProject in ProjectManager, IPerformance in PerformanceManager).
 * 2. Bridges ColorOS SensorDelegate dual-light-sensor lookup to Xiaomi's native
 *    front (android.sensor.light / tcs3720_als) and rear (xiaomi.sensor.lux_b / sip2326_back) sensors.
 * 3. Remaps OPPO proprietary UI haptic feedback constants (300..320, e.g. 307) in
 *    VibratorManagerService.performHapticFeedbackInternal to standard Android constants.
 * 4. Silences ColorTouchNodeManagerService IOplusTouch NPE spam in system_server.
 * 5. Unlocks native 144 Hz refresh rate when user selects High/144Hz (pickMode=4),
 *    preserving FOD 120Hz, AOD, 60Hz/90Hz modes and per-app low-rate rules.
 * 6. Bridges SystemUI VibrateAbility / OplusVibrateHelper and LinearmotorVibrator
 *    to standard Android Vibrator so volume slider & O-Haptics controls vibrate cleanly.
 * 7. Silences OplusGcSupressionHelper (VMRuntime.SupressionGC) and OplusPredictiveBackController
 *    NoSuchMethodException spam.
 * 8. Stops AEC.AudioxService 3s infinite retry loop (UUID 41f6c0f4), OplusObrain NPE spam,
 *    and OplusWalletObserver (com.oplus.accesscard) NameNotFoundException spam.
 */
public class SystemPolishHook implements IXposedHookLoadPackage {
    private static final String TAG = "[WarholPortFix.Polish] ";

    private static void vibrateFallback(Context ctx, int effectType) {
        if (ctx == null) return;
        try {
            if (Settings.System.getInt(ctx.getContentResolver(),
                    Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) {
                return;
            }
            Vibrator v = ctx.getSystemService(Vibrator.class);
            if (v == null || !v.hasVibrator()) return;
            int predefined;
            if (effectType == 0 || effectType == 1 || effectType == 2
                    || effectType == 152 || effectType == 153 || effectType == 154) {
                predefined = VibrationEffect.EFFECT_TICK;
            } else if (effectType == 3 || effectType == 68 || effectType == 69) {
                predefined = VibrationEffect.EFFECT_HEAVY_CLICK;
            } else {
                predefined = VibrationEffect.EFFECT_CLICK;
            }
            v.vibrate(VibrationEffect.createPredefined(predefined));
        } catch (Throwable ignored) {}
    }

    private static void vibrateWithVibrator(Vibrator v, int effectType) {
        if (v == null) return;
        try {
            if (!v.hasVibrator()) return;
            int predefined = (effectType == 0 || effectType == 1 || effectType == 2
                    || effectType == 152 || effectType == 153 || effectType == 154)
                    ? VibrationEffect.EFFECT_TICK
                    : VibrationEffect.EFFECT_CLICK;
            v.vibrate(VibrationEffect.createPredefined(predefined));
        } catch (Throwable ignored) {}
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        String pkg = lpparam.packageName;
        boolean isSystem = "android".equals(pkg);
        boolean isUiPkg = "com.android.launcher".equals(pkg)
                || "com.android.systemui".equals(pkg)
                || "com.android.settings".equals(pkg);
        boolean isAec = "com.oplus.audio.effectcenter".equals(pkg);
        boolean isObrain = "com.oplus.obrain".equals(pkg);
        boolean isNfc = "com.android.nfc".equals(pkg);

        if (!isSystem && !isUiPkg && !isAec && !isObrain && !isNfc) {
            return;
        }

        ClassLoader cl = lpparam.classLoader;

        // 8a. Stop AEC.AudioxService 3s infinite AudioEffect (41f6c0f4) retry loop
        if (isAec) {
            Class<?> audioxSvc = XposedHelpers.findClassIfExists(
                    "com.oplus.audio.effectcenter.service.AudioxService", cl);
            if (audioxSvc != null) {
                XposedBridge.hookAllMethods(audioxSvc, "t", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        param.setResult(null);
                    }
                });
                XposedBridge.log(TAG + "Hooked AudioxService.t (stopped 3s retry loop)");
            }
            return;
        }

        // 8b. Silence OplusObrain null-service NPE spam in com.oplus.obrain
        if (isObrain) {
            Class<?> obrainH = XposedHelpers.findClassIfExists("com.oplus.obrain.H", cl);
            if (obrainH != null) {
                XposedBridge.hookAllMethods(obrainH, "c", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        param.setResult(null);
                    }
                });
                XposedBridge.log(TAG + "Hooked com.oplus.obrain.H.c (no-op)");
            }
            return;
        }

        // 8c. Silence OplusWalletObserver com.oplus.accesscard NameNotFoundException in com.android.nfc
        if (isNfc) {
            Class<?> walletObs = XposedHelpers.findClassIfExists(
                    "com.oplus.nfc.OplusWalletObserver", cl);
            if (walletObs != null) {
                XposedBridge.hookAllMethods(walletObs, "isSupportOverseaWalletUninstall",
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                param.setResult(Boolean.FALSE);
                            }
                        });
                XposedBridge.log(TAG + "Hooked OplusWalletObserver.isSupportOverseaWalletUninstall (false)");
            }
            return;
        }

        // 1. Silence ProjectManager & PerformanceManager NPEs (android.os.* in ColorOS 17)
        for (String clsName : new String[]{
                "android.os.ProjectManager",
                "com.oplus.hardware.project.ProjectManager"}) {
            Class<?> projMgr = XposedHelpers.findClassIfExists(clsName, cl);
            if (projMgr != null) {
                XposedBridge.hookAllMethods(projMgr, "getProjectService", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        param.setResult(null);
                    }
                });
                XposedBridge.log(TAG + "Hooked " + clsName + ".getProjectService in " + pkg);
            }
        }

        for (String clsName : new String[]{
                "android.os.PerformanceManager",
                "com.oplus.hardware.performance.PerformanceManager"}) {
            Class<?> perfMgr = XposedHelpers.findClassIfExists(clsName, cl);
            if (perfMgr != null) {
                XposedBridge.hookAllMethods(perfMgr, "getPerformanceService", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        param.setResult(null);
                    }
                });
                XposedBridge.log(TAG + "Hooked " + clsName + ".getPerformanceService in " + pkg);
            }
        }

        // 2. Silence OplusGcSupressionHelper (VMRuntime.SupressionGC NoSuchMethodException)
        Class<?> gcSup = XposedHelpers.findClassIfExists(
                "oplus.util.OplusGcSupressionHelper", cl);
        if (gcSup != null) {
            XC_MethodHook noop = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(null);
                }
            };
            XposedBridge.hookAllMethods(gcSup, "callGcSupression", noop);
            XposedBridge.hookAllMethods(gcSup, "callGcDesupression", noop);
            XposedBridge.hookAllMethods(gcSup, "ensureInitialized", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(Boolean.FALSE);
                }
            });
            XposedBridge.log(TAG + "Hooked OplusGcSupressionHelper (no-op) in " + pkg);
        }

        // 3. UI packages: LinearMotor Vibrator fallback
        if (isUiPkg) {
            // Fallback com.oplus.os.LinearmotorVibrator.vibrate(WaveformEffect) to Android Vibrator
            Class<?> lmVib = XposedHelpers.findClassIfExists("com.oplus.os.LinearmotorVibrator", cl);
            if (lmVib != null) {
                XposedBridge.hookAllMethods(lmVib, "vibrate", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args == null || param.args.length != 1 || param.args[0] == null) {
                            return;
                        }
                        if (!"com.oplus.os.WaveformEffect".equals(param.args[0].getClass().getName())) {
                            return;
                        }
                        try {
                            Object svc = XposedHelpers.getObjectField(param.thisObject, "mService");
                            if (svc != null) return;
                            Context ctx = (Context) XposedHelpers.getObjectField(param.thisObject, "mContext");
                            int effectType = 2;
                            try {
                                Object et = XposedHelpers.callMethod(param.args[0], "getEffectType");
                                if (et instanceof Integer) effectType = (Integer) et;
                            } catch (Throwable ignored) {}
                            vibrateFallback(ctx, effectType);
                            param.setResult(null);
                        } catch (Throwable ignored) {}
                    }
                });
                XposedBridge.log(TAG + "Hooked LinearmotorVibrator.vibrate fallback in " + pkg);
            }

            // SystemUI Volume slider VibrateAbility + OplusVibrateHelper
            if ("com.android.systemui".equals(pkg)) {
                Class<?> vibAbility = XposedHelpers.findClassIfExists(
                        "com.oplus.systemui.volume.ability.VibrateAbility", cl);
                if (vibAbility != null) {
                    XposedBridge.hookAllMethods(vibAbility, "onVibrateByLMVibratorW", new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                Context ctx = (Context) XposedHelpers.getObjectField(param.thisObject, "context");
                                int effectType = (param.args != null && param.args.length > 0
                                        && param.args[0] instanceof Integer)
                                        ? (Integer) param.args[0] : 154;
                                vibrateFallback(ctx, effectType);
                                param.setResult(null);
                            } catch (Throwable ignored) {}
                        }
                    });
                    XposedBridge.log(TAG + "Hooked SystemUI VibrateAbility.onVibrateByLMVibratorW");
                }

                Class<?> vibHelper = XposedHelpers.findClassIfExists(
                        "com.oplus.systemui.OplusVibrateHelper", cl);
                if (vibHelper != null) {
                    XposedBridge.hookAllMethods(vibHelper, "access$vibrateByLMVibrator", new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                if (param.args == null || param.args.length < 2 || param.args[0] == null) {
                                    return;
                                }
                                Object helper = param.args[0];
                                int effectType = (param.args[1] instanceof Integer)
                                        ? (Integer) param.args[1] : 2;
                                Vibrator v = (Vibrator) XposedHelpers.callMethod(helper, "getNomalVibrator");
                                vibrateWithVibrator(v, effectType);
                                param.setResult(null);
                            } catch (Throwable ignored) {}
                        }
                    });
                    XposedBridge.log(TAG + "Hooked SystemUI OplusVibrateHelper.access$vibrateByLMVibrator");
                }
            }
        }

        if (!isSystem) {
            return;
        }

        // 4. Bridge ColorOS SensorDelegate dual-ALS lookup to Xiaomi's native front + rear light sensors
        Class<?> sensorDelegate = XposedHelpers.findClassIfExists(
                "com.android.server.display.sensor.SensorDelegate", cl);
        if (sensorDelegate != null) {
            XposedBridge.hookAllMethods(sensorDelegate, "findMainLightSensor", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.getResult() == null && param.args != null && param.args.length >= 1) {
                        try {
                            Object sensor = XposedHelpers.callMethod(
                                    param.thisObject, "findSensor", param.args[0], "android.sensor.light", 5);
                            if (sensor != null) {
                                param.setResult(sensor);
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + "findMainLightSensor fallback err: " + t);
                        }
                    }
                }
            });

            XposedBridge.hookAllMethods(sensorDelegate, "findAuxLightSensor", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length >= 2) {
                        param.args[1] = "xiaomi.sensor.lux_b";
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked SensorDelegate dual-ALS (android.sensor.light + xiaomi.sensor.lux_b)");
        }

        // 5. Remap OPPO proprietary UI haptic feedback constants (300..320) to standard Android constants
        Class<?> vibSvc = XposedHelpers.findClassIfExists(
                "com.android.server.vibrator.VibratorManagerService", cl);
        if (vibSvc != null) {
            XposedBridge.hookAllMethods(vibSvc, "performHapticFeedbackInternal", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 4) return;
                    if (param.args[3] instanceof Integer) {
                        int constant = (Integer) param.args[3];
                        if (constant >= 300 && constant <= 320) {
                            // 307/302/303 = ColorOS light tick/toggle -> CLOCK_TICK (4)
                            // other 300..320 = ColorOS UI press -> KEYBOARD_TAP / VIRTUAL_KEY (6)
                            int mapped = (constant == 307 || constant == 302 || constant == 303) ? 4 : 6;
                            param.args[3] = mapped;
                        }
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked VibratorManagerService.performHapticFeedbackInternal (300..320 remap)");
        }

        // 6. Silence ColorTouchNodeManagerService IOplusTouch NPE spam in system_server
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

        // 7. Unlock native 144 Hz refresh rate when user selects High/144Hz (pickMode == 4)
        //    Keeps FOD (120Hz), AOD, 60Hz/90Hz modes, and per-app low-rate rules intact.
        Class<?> rrCfgInner = XposedHelpers.findClassIfExists(
                "com.android.server.wm.OplusRefreshRateConfigs$Config", cl);
        if (rrCfgInner != null) {
            XposedBridge.hookAllMethods(rrCfgInner, "getDefaultRateId", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length >= 1
                            && param.args[0] instanceof Integer
                            && ((Integer) param.args[0]) == 4) {
                        param.setResult(4); // REFRESH_RATE_144
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked OplusRefreshRateConfigs$Config.getDefaultRateId (pickMode 4 -> 144Hz)");
        }

        Class<?> rrCfg = XposedHelpers.findClassIfExists(
                "com.android.server.wm.OplusRefreshRateConfigs", cl);
        if (rrCfg != null) {
            XposedBridge.hookAllMethods(rrCfg, "getDefaultMaxRate", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object res = param.getResult();
                    if (res instanceof Float && ((Float) res) < 144.0f) {
                        param.setResult(144.0f);
                    }
                }
            });
        }

        Class<?> rrPolicy = XposedHelpers.findClassIfExists(
                "com.android.server.wm.OplusRefreshRatePolicyImpl", cl);
        if (rrPolicy != null) {
            XposedBridge.hookAllMethods(rrPolicy, "getMaxRateIdInLimit144", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        int maxId = XposedHelpers.getIntField(param.thisObject, "mSupportMaxRefreshId");
                        if (maxId == 4) {
                            param.setResult(4);
                        }
                    } catch (Throwable ignored) {}
                }
            });
            XposedBridge.log(TAG + "Hooked OplusRefreshRatePolicyImpl.getMaxRateIdInLimit144 (allow 144Hz)");
        }

        // Promote per-app 120Hz (rateId=3) entries from refresh_rate_config.xml to 144Hz (rateId=4)
        // when user selected High/144Hz (settingMode == 4), keeping 60Hz/90Hz/FOD rules intact.
        Class<?> rrData = XposedHelpers.findClassIfExists(
                "com.android.server.wm.OplusRefreshRateData", cl);
        if (rrData != null) {
            XposedBridge.hookAllMethods(rrData, "getPreferredRefreshRateId", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object res = param.getResult();
                    if (!(res instanceof Integer) || ((Integer) res) != 3) return;
                    if (param.args == null) return;
                    int settingMode = -1;
                    if (param.args.length == 2 && param.args[0] instanceof Integer) {
                        settingMode = (Integer) param.args[0];
                    } else if (param.args.length == 3 && param.args[1] instanceof Integer) {
                        settingMode = (Integer) param.args[1];
                    }
                    if (settingMode == 4) {
                        param.setResult(4);
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked OplusRefreshRateData.getPreferredRefreshRateId (settingMode 4: 120->144Hz)");
        }

        // 9. Fix in-call proximity screen-off: OPPO's TYPE_OPLUS_PSENSOR_QCOM (33171067) collides
        //    with Xiaomi's "offhand" sensor on warhol, causing DisplayPowerProximityStateController
        //    to listen to offhand instead of virtual_prx (Sensor.TYPE_PROXIMITY=8).
        //    Clearing OPLUS_PSENSOR_LIST makes OplusProximitySensorScreenOnOff.registerPSensor()
        //    return false and fall back cleanly to standard TYPE_PROXIMITY (virtual_prx).
        final Class<?> oplusProx = XposedHelpers.findClassIfExists(
                "com.android.server.display.feature.power.OplusProximitySensorScreenOnOff", cl);
        if (oplusProx != null) {
            try {
                Object listObj = XposedHelpers.getStaticObjectField(oplusProx, "OPLUS_PSENSOR_LIST");
                if (listObj instanceof java.util.List) {
                    ((java.util.List<?>) listObj).clear();
                    XposedBridge.log(TAG + "Cleared OplusProximitySensorScreenOnOff.OPLUS_PSENSOR_LIST (fallback to TYPE_PROXIMITY)");
                }
            } catch (Throwable t) {
                XposedBridge.log(TAG + "OPLUS_PSENSOR_LIST clear failed: " + t);
            }
            XposedBridge.hookAllMethods(oplusProx, "registerPSensor", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        Object listObj = XposedHelpers.getStaticObjectField(oplusProx, "OPLUS_PSENSOR_LIST");
                        if (listObj instanceof java.util.List && !((java.util.List<?>) listObj).isEmpty()) {
                            ((java.util.List<?>) listObj).clear();
                        }
                    } catch (Throwable ignored) {}
                }
            });
        }

        // 10. Allow SurfaceFlinger idle timer (1100ms) to drop 120/144Hz -> 60Hz on static screens:
        //     ColorOS calls DisplayModeDirector.AppRequestObserver.setAppRequest with min=120, max=120,
        //     clamping SurfaceFlinger primaryRanges to [120, 120]. Clearing min (>60Hz -> 0f) keeps
        //     full 120/144Hz on touch/scroll while allowing 60Hz idle drop.
        for (String dmdClsName : new String[]{
                "com.android.server.display.mode.DisplayModeDirector$AppRequestObserver",
                "com.android.server.display.mode.DisplayModeDirector"}) {
            Class<?> dmdCls = XposedHelpers.findClassIfExists(dmdClsName, cl);
            if (dmdCls != null) {
                XposedBridge.hookAllMethods(dmdCls, "setAppRequest", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args != null && param.args.length >= 5) {
                            if (param.args[2] instanceof Float && ((Float) param.args[2]) > 60.0f) {
                                param.args[2] = 0.0f;
                            }
                            if (param.args[3] instanceof Float && ((Float) param.args[3]) > 60.0f) {
                                param.args[3] = 0.0f;
                            }
                        }
                    }
                });
                XposedBridge.log(TAG + "Hooked " + dmdClsName + ".setAppRequest (allow 60Hz idle drop)");
            }
        }

        // 11. Unlock native Android cgroup v2 CachedAppOptimizer freezer on stock Xiaomi kernel:
        //     ColorOS CachedAppOptimizerExtImpl.checkFreezeProc() returns false (virtual-freeze)
        //     for all user apps expecting OPPO's kernel hans module, leaving 0 apps frozen.
        //     Returning true lets Android 17's official cgroup v2 freezer work natively.
        Class<?> caoExt = XposedHelpers.findClassIfExists(
                "com.android.server.am.CachedAppOptimizerExtImpl", cl);
        if (caoExt != null) {
            XC_MethodHook returnTrue = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(Boolean.TRUE);
                }
            };
            XposedBridge.hookAllMethods(caoExt, "checkFreezeProc", returnTrue);
            XposedBridge.hookAllMethods(caoExt, "checkUnfreezeProc", returnTrue);
            XposedBridge.log(TAG + "Hooked CachedAppOptimizerExtImpl.checkFreezeProc/checkUnfreezeProc (native cgroup v2 freezer)");
        }
    }
}
