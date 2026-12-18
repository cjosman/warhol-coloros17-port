package com.warhol.portfix;

import android.hardware.camera2.CameraManager;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Bridges ColorOS 17 SystemUI's 4-step flashlight slider (levels 1..4)
 * to Xiaomi 17T Pro (warhol) Camera 0's 1..100 torch strength scale
 * (FLASH_INFO_STRENGTH_MAXIMUM_LEVEL = 100), and maps HAL callbacks back to 1..4.
 */
public class FlashlightLevelHook implements IXposedHookLoadPackage {
    private static final String TAG = "[WarholPortFix.Flashlight] ";
    private static final int[] UI_TO_HW = { 0, 15, 40, 70, 100 };

    private static int hwToUiLevel(int hwLevel) {
        if (hwLevel <= 0) return 0;
        if (hwLevel <= 4) return hwLevel;
        if (hwLevel <= 25) return 1;
        if (hwLevel <= 55) return 2;
        if (hwLevel <= 85) return 3;
        return 4;
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!"com.android.systemui".equals(lpparam.packageName)) {
            return;
        }

        XposedBridge.hookAllMethods(CameraManager.class, "turnOnTorchWithStrengthLevel", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null || param.args.length < 2) return;
                if (!"0".equals(param.args[0])) return;
                if (!(param.args[1] instanceof Integer)) return;
                int uiLevel = ((Integer) param.args[1]).intValue();
                if (uiLevel >= 1 && uiLevel <= 4) {
                    param.args[1] = Integer.valueOf(UI_TO_HW[uiLevel]);
                }
            }
        });

        Class<?> torchCb = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.policy.FlashlightControllerImpl$2",
                lpparam.classLoader);
        if (torchCb != null) {
            XposedBridge.hookAllMethods(torchCb, "onTorchStrengthLevelChanged", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 2) return;
                    if (!"0".equals(param.args[0])) return;
                    if (!(param.args[1] instanceof Integer)) return;
                    int hwLevel = ((Integer) param.args[1]).intValue();
                    if (hwLevel > 4) {
                        param.args[1] = Integer.valueOf(hwToUiLevel(hwLevel));
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked CameraManager.turnOnTorchWithStrengthLevel + FlashlightControllerImpl$2.onTorchStrengthLevelChanged");
        } else {
            XposedBridge.log(TAG + "Hooked CameraManager.turnOnTorchWithStrengthLevel (TorchCallback class not found)");
        }
    }
}
