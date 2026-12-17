package com.warhol.portfix;

import android.content.Context;
import android.os.UserManager;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class ContactsBootHook implements IXposedHookLoadPackage {
    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam pkg) throws Throwable {
        if (!"com.android.contacts".equals(pkg.packageName)
                || !pkg.packageName.equals(android.app.Application.getProcessName())) return;

        Class<?> appUtil = Class.forName("com.heytap.log.util.AppUtil", false, pkg.classLoader);
        XposedBridge.hookAllMethods(appUtil, "getAppSpContext", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam call) {
                if (!(call.getResult() instanceof Context)) return;
                Context context = (Context) call.getResult();
                UserManager user = (UserManager) context.getSystemService(Context.USER_SERVICE);
                if (user != null && !user.isUserUnlocked() && !context.isDeviceProtectedStorage()) {
                    call.setResult(context.createDeviceProtectedStorageContext());
                }
            }
        });
    }
}

