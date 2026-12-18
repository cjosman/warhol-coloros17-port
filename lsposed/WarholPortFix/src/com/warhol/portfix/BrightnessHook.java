package com.warhol.portfix;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Calibrates ColorOS 17 (Find X9 Pro) brightness output for Xiaomi 17T Pro (warhol):
 * 1. Lowers the high minimum backlight floor (222 -> 28 out of 8191 normal / 10239 HBM)
 *    so dark-room minimum brightness matches stock HyperOS (~1-2 nits).
 * 2. Applies a smooth monotonic gamma curve (gamma = 1.40) across [222, 8191] so
 *    indoor/low-lux auto-brightness is no longer overly bright, while preserving
 *    100% normal max (8191), outdoor HBM (> 8191), and AOD/Doze (< 222).
 */
public class BrightnessHook implements IXposedHookLoadPackage {
    private static final String TAG = "[WarholPortFix.Brightness] ";
    private static final float OPLUS_MIN = 222.0f;
    private static final float OPLUS_NORMAL_MAX = 8191.0f;
    private static final float WARHOL_MIN = 28.0f;
    private static final double GAMMA = 1.40;

    private static float remapBrightness(float brightness) {
        if (Float.isNaN(brightness) || brightness < OPLUS_MIN || brightness >= OPLUS_NORMAL_MAX) {
            return brightness;
        }
        float t = (brightness - OPLUS_MIN) / (OPLUS_NORMAL_MAX - OPLUS_MIN);
        if (t <= 0.0f) {
            return WARHOL_MIN;
        }
        if (t >= 1.0f) {
            return OPLUS_NORMAL_MAX;
        }
        return WARHOL_MIN + (OPLUS_NORMAL_MAX - WARHOL_MIN) * (float) Math.pow(t, GAMMA);
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!"android".equals(lpparam.packageName)) {
            return;
        }

        Class<?> modelCls = XposedHelpers.findClassIfExists(
                "com.android.server.display.model.OplusDisplayBrightnessModel",
                lpparam.classLoader);
        if (modelCls != null) {
            XposedBridge.hookAllMethods(modelCls, "getBacklightFromBrightness", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object res = param.getResult();
                    if (!(res instanceof Float)) return;
                    float orig = ((Float) res).floatValue();
                    float mapped = remapBrightness(orig);
                    if (mapped != orig) {
                        param.setResult(Float.valueOf(mapped));
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked OplusDisplayBrightnessModel.getBacklightFromBrightness (min=" + WARHOL_MIN + ", gamma=" + GAMMA + ")");
        } else {
            XposedBridge.log(TAG + "OplusDisplayBrightnessModel not found");
        }
    }
}
