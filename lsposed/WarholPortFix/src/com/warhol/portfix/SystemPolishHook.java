package com.warhol.portfix;

import android.content.Context;
import android.os.IBinder;
import android.os.Parcel;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;

import java.lang.reflect.Method;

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
    private static final String VIB_SVC = "android.hardware.vibrator.IVibrator/default";
    private static final String VIB_DESC = "android.hardware.vibrator.IVibrator";
    private static final int VIB_TX_OFF = 2;
    private static final int VIB_TX_ON = 3;
    private static final int VIB_TX_PERFORM = 4;

    private static volatile IBinder sVibBinder;
    private static final ThreadLocal<Boolean> sInKeepHighRefreshRate = new ThreadLocal<>();

    private static IBinder getXiaomiVibratorBinder() {
        IBinder b = sVibBinder;
        if (b != null && b.pingBinder()) return b;
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method checkService = sm.getMethod("checkService", String.class);
            b = (IBinder) checkService.invoke(null, VIB_SVC);
            if (b != null) sVibBinder = b;
            return b;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int mapOplusEffectToAidl(int effectId) {
        // Standard AOSP Effect enum: 0=CLICK, 1=DOUBLE_CLICK, 2=TICK, 5=HEAVY_CLICK, 21=TEXTURE_TICK
        if (effectId == 0 || effectId == 1 || effectId == 2
                || effectId == 152 || effectId == 153 || effectId == 154
                || effectId == 302 || effectId == 303 || effectId == 307) {
            return 2; // TICK
        }
        if (effectId == 3 || effectId == 68 || effectId == 69 || effectId == 151) {
            return 5; // HEAVY_CLICK
        }
        if (effectId == 4 || effectId == 5 || effectId == 6) {
            return 1; // DOUBLE_CLICK
        }
        return 0; // CLICK
    }

    private static int xiaomiVibPerform(int effectId, byte strength) {
        IBinder b = getXiaomiVibratorBinder();
        if (b == null) return 15;
        int aidlEffect = mapOplusEffectToAidl(effectId);
        byte aidlStrength = (strength < 0) ? 0 : (strength > 2 ? 2 : strength);
        Parcel in = Parcel.obtain();
        Parcel out = Parcel.obtain();
        try {
            in.writeInterfaceToken(VIB_DESC);
            in.writeInt(aidlEffect);
            in.writeByte(aidlStrength);
            in.writeStrongBinder(null);
            if (b.transact(VIB_TX_PERFORM, in, out, 0)) {
                out.readException();
                int ms = out.readInt();
                return ms > 0 ? ms : 15;
            }
        } catch (Throwable ignored) {
        } finally {
            in.recycle();
            out.recycle();
        }
        return 15;
    }

    private static void xiaomiVibOn(int durationMs) {
        IBinder b = getXiaomiVibratorBinder();
        if (b == null) return;
        int clamped = Math.max(5, Math.min(500, durationMs));
        Parcel in = Parcel.obtain();
        Parcel out = Parcel.obtain();
        try {
            in.writeInterfaceToken(VIB_DESC);
            in.writeInt(clamped);
            in.writeStrongBinder(null);
            b.transact(VIB_TX_ON, in, out, 0);
            out.readException();
        } catch (Throwable ignored) {
        } finally {
            in.recycle();
            out.recycle();
        }
    }

    private static void xiaomiVibOff() {
        IBinder b = getXiaomiVibratorBinder();
        if (b == null) return;
        Parcel in = Parcel.obtain();
        Parcel out = Parcel.obtain();
        try {
            in.writeInterfaceToken(VIB_DESC);
            b.transact(VIB_TX_OFF, in, out, 0);
            out.readException();
        } catch (Throwable ignored) {
        } finally {
            in.recycle();
            out.recycle();
        }
    }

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
        boolean isAthena = "com.oplus.athena".equals(pkg);

        if (!isSystem && !isUiPkg && !isAec && !isObrain && !isNfc && !isAthena) {
            return;
        }

        ClassLoader cl = lpparam.classLoader;

        // 8d. Silence Athena missing vendor.oplus.hardware.performance.V1_0.IPerformance ClassNotFoundException spam
        if (isAthena) {
            for (String[] pair : new String[][]{
                    {"com.oplus.athena.client.action.em.r3", "r"},
                    {"h1.e", "h"}}) {
                Class<?> c = XposedHelpers.findClassIfExists(pair[0], cl);
                if (c != null) {
                    XposedBridge.hookAllMethods(c, pair[1], new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            param.setResult(null);
                        }
                    });
                    XposedBridge.log(TAG + "Hooked " + pair[0] + "." + pair[1] + " in com.oplus.athena (no-op)");
                }
            }
            return;
        }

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
        //    Exact ColorOS 17 class: com.android.server.display.feature.ambience.events.delegate.SensorDelegate
        //    Methods: findMainLightSensor(String), findAuxLightSensor(String), findSensorByName(String)
        Class<?> sensorDelegate = XposedHelpers.findClassIfExists(
                "com.android.server.display.feature.ambience.events.delegate.SensorDelegate", cl);
        if (sensorDelegate != null) {
            XposedBridge.hookAllMethods(sensorDelegate, "findMainLightSensor", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.getResult() == null) {
                        try {
                            Object sensor = XposedHelpers.callMethod(
                                    param.thisObject, "findSensorByName", "android.sensor.light");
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
                    if (param.args != null && param.args.length >= 1) {
                        param.args[0] = "xiaomi.sensor.lux_b";
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked SensorDelegate dual-ALS (android.sensor.light + xiaomi.sensor.lux_b)");
        }

        // 5. Remap OPPO proprietary UI haptic feedback constants (300..320) & Gboard TEXT_HANDLE_MOVE (9)
        //    in VibratorManagerService.performHapticFeedbackInternal to standard Android constants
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
                        } else if (constant == 9) {
                            // TEXT_HANDLE_MOVE (9) is unsupported on Xiaomi HAL -> CLOCK_TICK (4) for Gboard
                            param.args[3] = 4;
                        }
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked VibratorManagerService.performHapticFeedbackInternal (300..320 + 9 remap)");
        }

        // 5b. System-wide aw86927 O-Haptics bridge: route OplusVibratorManager directly to Xiaomi's
        //     native android.hardware.vibrator.IVibrator/default HAL and eliminate getExtension error spam
        Class<?> oplusVibMgr = XposedHelpers.findClassIfExists(
                "com.android.server.vibrator.OplusVibratorManager", cl);
        if (oplusVibMgr != null) {
            XC_MethodHook noopVoid = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(null);
                }
            };
            XposedBridge.hookAllMethods(oplusVibMgr, "getOplusVibrator", noopVoid);
            XposedBridge.hookAllMethods(oplusVibMgr, "isAvailable", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(Boolean.TRUE);
                }
            });
            XposedBridge.hookAllMethods(oplusVibMgr, "perform", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    int effectId = (param.args != null && param.args.length > 0 && param.args[0] instanceof Integer)
                            ? (Integer) param.args[0] : 0;
                    byte strength = (param.args != null && param.args.length > 1 && param.args[1] instanceof Byte)
                            ? (Byte) param.args[1] : 1;
                    param.setResult(xiaomiVibPerform(effectId, strength));
                }
            });
            XposedBridge.hookAllMethods(oplusVibMgr, "linearMotorVibratorOn", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    int effectId = (param.args != null && param.args.length > 0 && param.args[0] instanceof Integer)
                            ? (Integer) param.args[0] : 0;
                    int rawStr = (param.args != null && param.args.length > 1 && param.args[1] instanceof Integer)
                            ? (Integer) param.args[1] : 2;
                    byte strength = (rawStr <= 1) ? (byte) 0 : (rawStr == 2 ? (byte) 1 : (byte) 2);
                    xiaomiVibPerform(effectId, strength);
                    param.setResult(null);
                }
            });
            XC_MethodHook offHook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    xiaomiVibOff();
                    param.setResult(null);
                }
            };
            XposedBridge.hookAllMethods(oplusVibMgr, "linearMotorVibratorOff", offHook);
            XposedBridge.hookAllMethods(oplusVibMgr, "off", offHook);
            XposedBridge.hookAllMethods(oplusVibMgr, "stop", offHook);
            XposedBridge.hookAllMethods(oplusVibMgr, "on", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    int ms = (param.args != null && param.args.length > 0 && param.args[0] instanceof Integer)
                            ? (Integer) param.args[0] : 15;
                    xiaomiVibOn(ms);
                    param.setResult(null);
                }
            });
            XC_MethodHook clickFallback = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    xiaomiVibPerform(0, (byte) 1);
                    param.setResult(null);
                }
            };
            XposedBridge.hookAllMethods(oplusVibMgr, "performHe", clickFallback);
            XposedBridge.hookAllMethods(oplusVibMgr, "performEnvelope", clickFallback);
            XposedBridge.hookAllMethods(oplusVibMgr, "performRtp", clickFallback);
            for (String m : new String[]{
                    "init", "setAmplitude", "setDynamicScale", "setF0", "setHapticParam",
                    "setVibratorTouchStyle", "setVmax", "performHeParam", "setPowerOnVibratorSwitch"}) {
                XposedBridge.hookAllMethods(oplusVibMgr, m, noopVoid);
            }
            XposedBridge.log(TAG + "Hooked OplusVibratorManager -> Xiaomi aw86927 IVibrator/default");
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
            // Keep PRIORITY_FOD_SHOW (keepHighRefreshRate) at 120Hz (rateId=3, warhol's native LHBM rate)
            // instead of 144Hz so FOD scan never triggers a 120<->144Hz OLED gamma/brightness flash!
            XposedBridge.hookAllMethods(rrPolicy, "keepHighRefreshRate", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    sInKeepHighRefreshRate.set(Boolean.TRUE);
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    sInKeepHighRefreshRate.set(Boolean.FALSE);
                }
            });
            XposedBridge.hookAllMethods(rrPolicy, "getMaxRateIdInLimit144", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(sInKeepHighRefreshRate.get())) {
                        param.setResult(3); // 120Hz for FOD LHBM stability
                        return;
                    }
                    try {
                        int maxId = XposedHelpers.getIntField(param.thisObject, "mSupportMaxRefreshId");
                        if (maxId == 4) {
                            param.setResult(4);
                        }
                    } catch (Throwable ignored) {}
                }
            });
            XposedBridge.log(TAG + "Hooked OplusRefreshRatePolicyImpl (144Hz UI + 120Hz FOD LHBM lock)");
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

        // 12. Silence missing OPPO vendor HAL logcat spam in system_server:
        //     - HidlDisplayPanelFeature.getService() (170x getHidlDisplayPanelFeatureService error)
        //     - Biometrics Fingerprint & Face HealthMonitor.start/stop (134x false "Daemon is restarting")
        Class<?> hidlPanel = XposedHelpers.findClassIfExists(
                "com.android.server.display.util.HidlDisplayPanelFeature", cl);
        if (hidlPanel != null) {
            XposedBridge.hookAllMethods(hidlPanel, "getService", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(null);
                }
            });
            XposedBridge.hookAllMethods(hidlPanel, "isAvailable", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(Boolean.FALSE);
                }
            });
            XposedBridge.log(TAG + "Hooked HidlDisplayPanelFeature.getService/isAvailable (no-op)");
        }

        XC_MethodHook hmNoop = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                param.setResult(null);
            }
        };
        for (String hmClsName : new String[]{
                "com.android.server.biometrics.sensors.fingerprint.util.HealthMonitor",
                "com.android.server.biometrics.sensors.face.util.HealthMonitor"}) {
            Class<?> hmCls = XposedHelpers.findClassIfExists(hmClsName, cl);
            if (hmCls != null) {
                XposedBridge.hookAllMethods(hmCls, "start", hmNoop);
                XposedBridge.hookAllMethods(hmCls, "stop", hmNoop);
                XposedBridge.log(TAG + "Hooked " + hmClsName + ".start/stop (no-op)");
            }
        }
    }
}
