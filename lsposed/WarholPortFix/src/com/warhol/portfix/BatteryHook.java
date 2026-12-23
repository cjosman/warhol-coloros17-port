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

    private static boolean writeSysStr(String path, String val) {
        java.io.FileWriter fw = null;
        try {
            fw = new java.io.FileWriter(path);
            fw.write(val);
            fw.flush();
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (fw != null) {
                try { fw.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private static String readSysStr(String path) {
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader(path));
            String s = br.readLine();
            return s == null ? "" : s.trim();
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (br != null) {
                try { br.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private static boolean isHardwareBypassActive() {
        String s = readSysStr("/sys/class/power_supply/primary_chg/bypass_mode").toLowerCase();
        return s.contains("bypass") && !s.contains("off");
    }

    private static boolean isWirelessPlugged() {
        return readSysInt("/sys/class/power_supply/wireless/online", 0) == 1;
    }

    private static boolean isPlugged() {
        return readSysInt("/sys/class/power_supply/usb/online", 0) == 1
            || isWirelessPlugged();
    }

    private static int getWirelessWatts() {
        if (!isWirelessPlugged()) return 0;
        long v = readSysInt("/sys/class/power_supply/wireless/rx_vout", 0);
        long i = Math.abs(readSysInt("/sys/class/power_supply/wireless/rx_iout", 0));
        if (v <= 0 || i <= 0) {
            v = readSysInt("/sys/class/power_supply/wireless/voltage_now", 0);
            i = Math.abs(readSysInt("/sys/class/power_supply/wireless/current_now", 0));
        }
        if (v > 100000) v /= 1000;
        if (i > 100000) i /= 1000;
        int w = (int) ((v * i) / 1000000L);
        return (w > 0 && w <= 100) ? w : 0;
    }

    private static boolean isFastCharging() {
        if (!isPlugged()) return false;
        if (isWirelessPlugged()) {
            return getWirelessWatts() >= 15 || readSysInt("/sys/class/power_supply/wireless/tx_adapter", 0) >= 2;
        }
        int qc = readSysInt("/sys/class/power_supply/usb/quick_charge_type", 0);
        int fc = readSysInt("/sys/class/power_supply/bms/fastcharge_mode", 0);
        int pmax = readSysInt("/sys/class/power_supply/usb/power_max", 0);
        return qc > 0 || fc > 0 || pmax >= 18;
    }

    private static int getChargeWatts() {
        if (!isPlugged()) return 0;
        if (isWirelessPlugged()) return getWirelessWatts();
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

    private static void hookZero(Class<?> cls, String method) {
        XposedBridge.hookAllMethods(cls, method, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                param.setResult(0);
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
            // Stop repeated ServiceManager.getService("vendor.oplus.hardware.charger.ICharger/default") spam
            XposedBridge.hookAllMethods(featCls, "connectIChargerService", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(null);
                }
            });
            hooked++;

            // Critical: notifycode=-1 sets all fault bits (0x2/0x20 -> mCharging=false, bit 30 -> "Slow charging"!)
            hookZero(featCls, "getPsyBatteryNotify");
            hookZero(featCls, "getPsyBatteryShortStatus");
            hookZero(featCls, "getBattShortIcOtpStatus");
            hookZero(featCls, "getPsyUsbStatus");
            hookZero(featCls, "getBmsHeatingStatus");
            hooked += 5;

            XposedBridge.hookAllMethods(featCls, "getPsyOtgOnline", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(readSysInt("/sys/class/power_supply/usb/otg_enable", 0));
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getUIsohValue", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    int soh = readSysInt("/sys/class/power_supply/bms/soh", -1);
                    param.setResult((soh >= 1 && soh <= 100) ? soh : -1);
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getPsyBatteryFcc", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    int fcc = readSysInt("/sys/class/power_supply/bms/fcc", -1);
                    param.setResult((fcc >= 1000 && fcc <= 15000) ? fcc : -1);
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getPsyBatteryRm", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    int rm = readSysInt("/sys/class/power_supply/bms/rm", -1);
                    param.setResult(rm >= 0 ? rm : -1);
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getFastCharge", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(isFastCharging() ? 1 : 0);
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getBattPPSChgIng", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(isFastCharging() ? 1 : 0);
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getBattPPSChgPower", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(getChargeWatts());
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getChgConfig", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof Integer)) {
                        param.setResult("-1");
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
                        param.setResult((susp == 1 || isHardwareBypassActive()) ? "1" : "0");
                    } else if (flag == 25) {
                        param.setResult(isHardwareBypassActive() ? "1" : "0");
                    } else {
                        param.setResult("-1");
                    }
                }
            });
            hooked++;

            // Bridge setChgConfig (charging limit, stop/resume, bypass) + silence missing ICharger HAL
            XposedBridge.hookAllMethods(featCls, "setChgConfig", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length >= 2 && param.args[0] instanceof Integer) {
                        int flag = (Integer) param.args[0];
                        String val = param.args[1] != null ? param.args[1].toString().trim() : "";
                        if (flag == 5) {
                            // Stop/resume charging: "4++<isStop>+<lvl>+<type>+<lvl>"
                            if (val.startsWith("4++1")) {
                                writeSysStr("/sys/class/power_supply/battery/input_suspend", "1");
                            } else if (val.startsWith("4++0")) {
                                writeSysStr("/sys/class/power_supply/battery/input_suspend", "0");
                            }
                        } else if (flag == 14) {
                            // Regular charging limit switch: "2++<en>+<lvl>"
                            if (val.startsWith("2++0")) {
                                writeSysStr("/sys/class/power_supply/battery/input_suspend", "0");
                            }
                        } else if (flag == 13) {
                            // Life mode: "3++<en>+<lvl>"
                            if (val.startsWith("3++0")) {
                                writeSysStr("/sys/class/power_supply/battery/input_suspend", "0");
                            }
                        } else if (flag == 25) {
                            // Bypass charging: "1+switch=1" / "1+switch=0" (ChargeBridge also handles uid=0)
                            if (val.contains("switch=1")) {
                                writeSysStr("/sys/class/power_supply/primary_chg/bypass_mode", "1");
                            } else if (val.contains("switch=0")) {
                                writeSysStr("/sys/class/power_supply/primary_chg/bypass_mode", "0");
                            }
                        }
                    }
                    param.setResult(0);
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "setPsyMmiChgEn", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0 && param.args[0] != null) {
                        String val = param.args[0].toString().trim();
                        boolean en = "1".equals(val) || "true".equalsIgnoreCase(val);
                        writeSysStr("/sys/class/power_supply/battery/input_suspend", en ? "0" : "1");
                    }
                    param.setResult(null);
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "setWirelessUserSleepMode", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0 && param.args[0] != null) {
                        String val = param.args[0].toString().trim();
                        boolean sleep = "1".equals(val) || "true".equalsIgnoreCase(val) || "enable".equalsIgnoreCase(val);
                        writeSysStr("/sys/class/power_supply/wireless/set_rx_sleep", sleep ? "1" : "0");
                    }
                    param.setResult(null);
                }
            });
            hooked++;

            // Clean no-ops for OPPO-only charger config setters (return 0 = success, stops HAL spam)
            hookZero(featCls, "setSmartCoolDown");
            hookZero(featCls, "setSmartChgMode");
            hookZero(featCls, "setCustomSelectChgMode");
            hookZero(featCls, "setPsySlowChgEnable");
            hookZero(featCls, "setChargingModeInGsmCall");
            hookZero(featCls, "setBatteryLogPush");
            hookZero(featCls, "setChgOlcConfig");
            hookZero(featCls, "setChgRusConfig");
            hooked += 8;

            XposedBridge.hookAllMethods(featCls, "getPsyChargeTech", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(getChargerTech());
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getPsyFastChgType", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(getChargerTech());
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getWiredOtgOnline", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(readSysInt("/sys/class/power_supply/usb/otg_enable", 0));
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getWirelessAdapterPower", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(getWirelessWatts());
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "getWirelessTXEnable", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    int mode = readSysInt("/sys/class/power_supply/wireless/reverse_chg_mode", 0);
                    int st = readSysInt("/sys/class/power_supply/wireless/reverse_chg_state", 0);
                    if (mode == 1) {
                        param.setResult(st >= 2 ? "charging" : "enable");
                    } else {
                        param.setResult("disable");
                    }
                }
            });
            hooked++;

            XposedBridge.hookAllMethods(featCls, "setWirelessTXEnable", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0 && param.args[0] != null) {
                        String val = param.args[0].toString().trim();
                        boolean en = "1".equals(val) || "enable".equalsIgnoreCase(val) || "true".equalsIgnoreCase(val);
                        writeSysStr("/sys/class/power_supply/wireless/reverse_chg_mode", en ? "1" : "0");
                        param.setResult(null);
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
