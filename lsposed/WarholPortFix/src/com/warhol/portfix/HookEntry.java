package com.warhol.portfix;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;

import java.lang.reflect.Method;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class HookEntry implements IXposedHookLoadPackage {
    private static final String TAG = "[WarholPortFix] ";
    private static final String XIAOMI_FP_SVC = "vendor.xiaomi.hardware.fingerprintextension.IXiaomiFingerprint/default";
    private static final String XIAOMI_FP_DESC = "vendor.xiaomi.hardware.fingerprintextension.IXiaomiFingerprint";

    private static volatile boolean sFpActive = false;
    private static Handler sBgHandler;

    private static synchronized Handler getBgHandler() {
        if (sBgHandler == null) {
            HandlerThread ht = new HandlerThread("WarholFodBg");
            ht.start();
            sBgHandler = new Handler(ht.getLooper());
        }
        return sBgHandler;
    }

    private static void sendExtCmdAsync(final int cmd, final int param) {
        getBgHandler().post(new Runnable() {
            @Override
            public void run() {
                sendExtCmdSync(cmd, param);
            }
        });
    }

    private static void sendExtCmdSync(int cmd, int param) {
        Parcel data = null;
        Parcel reply = null;
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method getService = sm.getMethod("getService", String.class);
            IBinder binder = (IBinder) getService.invoke(null, XIAOMI_FP_SVC);
            if (binder == null) {
                XposedBridge.log(TAG + "IXiaomiFingerprint service is null");
                return;
            }
            data = Parcel.obtain();
            reply = Parcel.obtain();
            data.writeInterfaceToken(XIAOMI_FP_DESC);
            data.writeInt(cmd);
            data.writeInt(param);
            binder.transact(1, data, reply, 0);
            reply.readException();
        } catch (Throwable t) {
            XposedBridge.log(TAG + "extCmd(" + cmd + "," + param + ") err: " + t);
        } finally {
            if (data != null) try { data.recycle(); } catch (Throwable ignored) {}
            if (reply != null) try { reply.recycle(); } catch (Throwable ignored) {}
        }
    }

    private static void armFodAsync() {
        getBgHandler().post(new Runnable() {
            @Override
            public void run() {
                sendExtCmdSync(4, 1);
                sendExtCmdSync(6, 1);
                // CMD_NOTIFY_FOD_LOWBRIGHTNESS_ALLOW_STATE (7): lets Xiaomi FodEngineCore
                // use low-brightness local-HBM capture in dim ambient instead of forcing full 1300nit flash
                sendExtCmdSync(7, 1);
                sendExtCmdSync(1, 1);
            }
        });
    }

    private static void disarmFodAsync() {
        getBgHandler().post(new Runnable() {
            @Override
            public void run() {
                sendExtCmdSync(1, 0);
                sendExtCmdSync(6, 0);
                sendExtCmdSync(4, 0);
            }
        });
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if ("android".equals(lpparam.packageName)) {
            hookAndroidFramework(lpparam.classLoader);
        } else if ("com.android.systemui".equals(lpparam.packageName)) {
            hookSystemUI(lpparam.classLoader);
        } else if ("com.android.settings".equals(lpparam.packageName)) {
            hookSettingsFaceEnroll(lpparam.classLoader);
        } else if ("com.oplus.gesture".equals(lpparam.packageName)) {
            hookGestureRaiseToWake(lpparam.classLoader);
        }
    }

    private void hookAndroidFramework(ClassLoader cl) {
        // 1. BiometricStateCallback
        Class<?> bsc = XposedHelpers.findClassIfExists(
                "com.android.server.biometrics.sensors.BiometricStateCallback", cl);
        if (bsc != null) {
            XposedBridge.hookAllMethods(bsc, "onClientStarted", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0 && param.args[0] != null) {
                        String cname = param.args[0].getClass().getName();
                        if (cname.contains("Fingerprint")) {
                            sFpActive = true;
                            armFodAsync();
                        }
                    }
                }
            });
            XposedBridge.hookAllMethods(bsc, "onClientFinished", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0 && param.args[0] != null) {
                        String cname = param.args[0].getClass().getName();
                        if (cname.contains("Fingerprint")) {
                            sFpActive = false;
                            disarmFodAsync();
                        }
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked BiometricStateCallback (1/4)");
        }

        // 2. FingerprintServiceProviderExtImpl
        Class<?> fpExt = XposedHelpers.findClassIfExists(
                "com.android.server.biometrics.sensors.fingerprint.aidl.FingerprintServiceProviderExtImpl", cl);
        if (fpExt != null) {
            XposedBridge.hookAllMethods(fpExt, "sendFingerprintCmdAndMonitor", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 1) return;
                    int cmdId = ((Integer) param.args[0]).intValue();
                    if (cmdId == 1011) {
                        int mode = 0;
                        if (param.args.length > 1 && param.args[1] instanceof byte[]) {
                            byte[] b = (byte[]) param.args[1];
                            if (b.length > 0) mode = b[0] & 0xFF;
                        }
                        sendExtCmdAsync(3, mode);
                        if (mode == 0 && sFpActive) {
                            armFodAsync();
                        }
                        param.setResult(Integer.valueOf(0));
                    } else if (cmdId == 1018 || cmdId == 1020 || cmdId == 1022) {
                        param.setResult(Integer.valueOf(0));
                    }
                }
            });
            XposedBridge.hookAllMethods(fpExt, "onAcquired", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 2) return;
                    int acq = ((Integer) param.args[0]).intValue();
                    int vnd = ((Integer) param.args[1]).intValue();
                    try {
                        if (acq == 1002 || (acq == 6 && vnd == 22) || (acq == 22 && vnd == 2)) {
                            XposedHelpers.callMethod(param.thisObject, "dispatchTouchDown");
                        } else if (acq == 1003 || (acq == 6 && vnd == 23) || (acq == 23 && vnd == 3)) {
                            XposedHelpers.callMethod(param.thisObject, "dispatchTouchUp");
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "onAcquired bridge err: " + t);
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked FingerprintServiceProviderExtImpl (2/4)");
        }

        // 3. OplusFingerWakeUpAndUnlockController
        Class<?> wakeCtrl = XposedHelpers.findClassIfExists(
                "com.android.server.biometrics.sensors.fingerprint.wakeup.OplusFingerWakeUpAndUnlockController", cl);
        if (wakeCtrl != null) {
            XC_MethodHook sleepHook = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    sendExtCmdAsync(3, 0);
                    if (sFpActive) {
                        armFodAsync();
                    }
                }
            };
            XposedBridge.hookAllMethods(wakeCtrl, "onGoToSleep", sleepHook);
            XposedBridge.hookAllMethods(wakeCtrl, "onGoToSleepFinish", sleepHook);
            XposedBridge.hookAllMethods(wakeCtrl, "onWakeUp", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    sendExtCmdAsync(3, 1);
                }
            });
            XposedBridge.log(TAG + "Hooked OplusFingerWakeUpAndUnlockController (3/4)");
        }

        // 4. FaceAuthenticationClientExtImpl (Xiaomi mifaced AIDL v4 fix)
        Class<?> faceAuthExt = XposedHelpers.findClassIfExists(
                "com.android.server.biometrics.sensors.face.aidl.FaceAuthenticationClientExtImpl", cl);
        if (faceAuthExt != null) {
            XposedBridge.hookAllMethods(faceAuthExt, "startHalOperation", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(null);
                }
            });
            XposedBridge.log(TAG + "Hooked FaceAuthenticationClientExtImpl.startHalOperation (AIDL v4)");
        }
    }

    private void hookSystemUI(ClassLoader cl) {
        Class<?> helper = XposedHelpers.findClassIfExists(
                "com.oplus.systemui.biometrics.finger.udfps.OnScreenFpSwitchHelper", cl);
        if (helper != null) {
            XC_MethodHook forceFields = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        XposedHelpers.setBooleanField(param.thisObject, "showInScreenOff", true);
                        XposedHelpers.setBooleanField(param.thisObject, "continueUsingFp", true);
                    } catch (Throwable ignored) {}
                }
            };
            XposedBridge.hookAllConstructors(helper, forceFields);
            XposedBridge.hookAllMethods(helper, "access$handleShowInScreenOffSwitchChange", forceFields);
            XposedBridge.hookAllMethods(helper, "needEnterDozeForBlindUnlock", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(Boolean.TRUE);
                }
            });
            XposedBridge.log(TAG + "Hooked OnScreenFpSwitchHelper (4/4)");
        }
    }

    private void hookSettingsFaceEnroll(ClassLoader cl) {
        Class<?> faceEnroll = XposedHelpers.findClassIfExists(
                "com.oplus.settings.feature.face.ScreenLockFaceEnrollController", cl);
        if (faceEnroll != null) {
            XposedBridge.hookAllMethods(faceEnroll, "handleEnrollmentHelp", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0 && param.args[0] instanceof Integer) {
                        int acquireCode = ((Integer) param.args[0]).intValue();
                        if (acquireCode >= 1000) {
                            param.setResult(null);
                        }
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked ScreenLockFaceEnrollController.handleEnrollmentHelp");
        }
    }

    private void hookGestureRaiseToWake(ClassLoader cl) {
        Class<?> tiltCls = XposedHelpers.findClassIfExists("ya.z", cl);
        if (tiltCls == null) {
            tiltCls = XposedHelpers.findClassIfExists("com.oplus.gesture.server.ScreenOffGestureService$t", cl);
        }
        if (tiltCls != null) {
            XposedBridge.hookAllMethods(tiltCls, "onSensorChanged", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0 && param.args[0] != null) {
                        float[] values = (float[]) XposedHelpers.getObjectField(param.args[0], "values");
                        if (values != null && values.length > 0 && values[0] == 1.0f) {
                            values[0] = 0.0f;
                        }
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked Raise-to-Wake onSensorChanged (" + tiltCls.getName() + ")");
        } else {
            XposedBridge.log(TAG + "WARNING: tilt listener class not found in com.oplus.gesture");
        }
    }
}
