package com.warhol.portfix;

import java.io.BufferedReader;
import java.io.FileReader;
import java.lang.reflect.Field;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class BatteryHook implements IXposedHookLoadPackage {
    private static final String TAG = "WarholPortFix.Battery";

    private static int readSysInt(String path, int def) {
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader(path));
            String s = br.readLine();
            if (s != null) {
                s = s.trim();
                if (!s.isEmpty()) return Integer.parseInt(s);
            }
        } catch (Throwable ignored) {
        } finally {
            if (br != null) {
                try { br.close(); } catch (Throwable ignored) {}
            }
        }
        return def;
    }

    private static boolean isPlugged() {
        return readSysInt("/sys/class/power_supply/usb/online", 0) == 1
            || readSysInt("/sys/class/power_supply/wireless/online", 0) == 1;
    }

    private static boolean isFastCharging() {
        if (!isPlugged()) return false;
        int qc = readSysInt("/sys/class/power_supply/usb/quick_charge_type", 0);
        int fc = readSysInt("/sys/class/power_supply/bms/fastcharge_mode", 0);
        int pmax = readSysInt("/sys/class/power_supply/usb/power_max", 0);
        return qc > 0 || fc > 0 || pmax >= 18;
    }

    private static int getChargeWatts() {
        if (!isPlugged()) return 0;
        int pmax = readSysInt("/sys/class/power_supply/usb/power_max", 0);
        if (pmax <= 0) pmax = readSysInt("/sys/class/power_supply/usb/apdo_max", 0);
        if (pmax > 0 && pmax <= 240) return pmax;

        long v = readSysInt("/sys/class/power_supply/cp_master/cp_vbus", 0);
        long i = Math.abs(readSysInt("/sys/class/power_supply/cp_master/cp_ibus", 0));
        if (v <= 0 || i <= 0) {
            v = readSysInt("/sys/class/power_supply/usb/voltage_now", 0);
            i = Math.abs(readSysInt("/sys/class/power_supply/usb/current_now", 0));
        }
        if (v > 100000) v /= 1000;
        if (i > 100000) i /= 1000;
        int w = (int) ((v * i) / 1000000L);
        return (w > 0 && w <= 240) ? w : 0;
    }

    private static int getChargerVoltageMv() {
        if (!isPlugged()) return 0;
        int v = readSysInt("/sys/class/power_supply/cp_master/cp_vbus", 0);
        if (v <= 0) v = readSysInt("/sys/class/power_supply/usb/voltage_now", 0);
        if (v > 100000) v /= 1000;
        return v > 0 ? v : 5000;
    }

    private static int getChargerTech() {
        if (!isPlugged()) return 0;
        int qc = readSysInt("/sys/class/power_supply/usb/quick_charge_type", 0);
        int w = getChargeWatts();
        if (qc >= 3 || w >= 50) return 3; // SuperVOOC / HyperCharge
        if (isFastCharging()) return 2;   // VOOC / Fast Charge
        return 0;                         // Standard 5V
    }

    private static void hookZeroIfNeg(Class<?> cls, String method) {
        XposedBridge.hookAllMethods(cls, method, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Object res = param.getResult();
                if (!(res instanceof Integer) || ((Integer) res) < 0) {
                    param.setResult(0);
                }
            }
        });
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!"android".equals(lpparam.packageName)) return;

        Class<?> featCls;
        try {
            featCls = XposedHelpers.findClass("com.android.server.OplusBatteryServiceFeature", lpparam.classLoader);
        } catch (Throwable t) {
            XposedBridge.log(TAG + " OplusBatteryServiceFeature not found: " + t);
            return;
        }

        int hooked = 0;

        try {
            // Critical: notifycode=-1 sets all fault bits (0x2/0x20 -> mCharging=false, bit 30 -> "Slow charging"!)
            hookZeroIfNeg(featCls, "getPsyBatteryNotify");
            hookZeroIfNeg(featCls, "getPsyBatteryShortStatus");
            hookZeroIfNeg(featCls, "getBattShortIcOtpStatus");
            hookZeroIfNeg(featCls, "getPsyUsbStatus");
            hookZeroIfNeg(featCls, "getBmsHeatingStatus");
            hooked += 5;

            XposedBridge.hookAllMethods(featCls, "getPsyOtgOnline", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object res = param.getResult();
                    if (!(res instanceof Integer) || ((Integer) res) < 0) {
                        param.setResult(readSysInt("/sys/class/power_supply/usb/otg_enable", 0));
                    }
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getUIsohValue", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object res = param.getResult();
                    if (!(res instanceof Integer) || ((Integer) res) <= 0) {
                        int soh = readSysInt("/sys/class/power_supply/bms/soh", -1);
                        if (soh >= 1 && soh <= 100) param.setResult(soh);
                    }
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getPsyBatteryFcc", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object res = param.getResult();
                    if (!(res instanceof Integer) || ((Integer) res) <= 0) {
                        int fcc = readSysInt("/sys/class/power_supply/bms/fcc", -1);
                        if (fcc >= 1000 && fcc <= 15000) param.setResult(fcc);
                    }
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getPsyBatteryRm", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object res = param.getResult();
                    if (!(res instanceof Integer) || ((Integer) res) <= 0) {
                        int rm = readSysInt("/sys/class/power_supply/bms/rm", -1);
                        if (rm >= 0) param.setResult(rm);
                    }
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getFastCharge", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object res = param.getResult();
                    if (!(res instanceof Integer) || ((Integer) res) <= 0) {
                        param.setResult(isFastCharging() ? 1 : 0);
                    }
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getBattPPSChgIng", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object res = param.getResult();
                    if (!(res instanceof Integer) || ((Integer) res) < 0) {
                        param.setResult(isFastCharging() ? 1 : 0);
                    }
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getBattPPSChgPower", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object res = param.getResult();
                    if (!(res instanceof Integer) || ((Integer) res) <= 0) {
                        param.setResult(getChargeWatts());
                    }
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getChgConfig", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object res = param.getResult();
                    if (res != null && !"-1".equals(res.toString()) && !res.toString().isEmpty()) {
                        return;
                    }
                    if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof Integer)) {
                        return;
                    }
                    int flag = (Integer) param.args[0];
                    if (flag == 0) {
                        param.setResult(String.valueOf(getChargerTech()));
                    } else if (flag == 1 || flag == 4) {
                        param.setResult(String.valueOf(getChargeWatts()));
                    } else if (flag == 6) {
                        param.setResult(isFastCharging() ? "1" : "0");
                    } else if (flag == 24) {
                        int susp = readSysInt("/sys/class/power_supply/battery/input_suspend", 0);
                        param.setResult(susp == 1 ? "1" : "0");
                    }
                }
            });
            hooked++;
        } catch (Throwable t) {
            XposedBridge.log(TAG + " hook OplusBatteryServiceFeature err: " + t);
        }

        // Also populate mChargerVoltage on OplusBatteryService when 0 while plugged
        try {
            Class<?> obsCls = XposedHelpers.findClass("com.android.server.OplusBatteryService", lpparam.classLoader);
            final Field fVol = obsCls.getDeclaredField("mChargerVoltage");
            fVol.setAccessible(true);
            XposedBridge.hookAllMethods(obsCls, "getDataFromHalByOldInterface", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        int cur = fVol.getInt(param.thisObject);
                        if (cur <= 0 && isPlugged()) {
                            fVol.setInt(param.thisObject, getChargerVoltageMv());
                        }
                    } catch (Throwable ignored) {}
                }
            });
            hooked++;
        } catch (Throwable t) {
            XposedBridge.log(TAG + " hook OplusBatteryService err: " + t);
        }

        XposedBridge.log(TAG + ": installed " + hooked + " battery/charging hooks via hookAllMethods");
    }
}
