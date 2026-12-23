@echo off
setlocal EnableDelayedExpansion
title Xiaomi 17T Pro (warhol) - Post-APatch Setup

echo ========================================================================
echo   Xiaomi 17T Pro (warhol) - Post-APatch & Vector LSPosed Setup
echo ========================================================================
echo.
echo Prerequisites:
echo   1. Phone booted into ColorOS 17 Global 301 with USB Debugging enabled.
echo   2. APatch is installed and your stock boot.img has been patched/flashed.
echo   3. Root access (su) is granted to ADB Shell in APatch Manager.
echo.

set "KIT_DIR=%~dp0.."

where adb >nul 2>&1
if errorlevel 1 (
    echo [ERROR] adb not found in PATH. Install Android Platform Tools first.
    pause
    exit /b 1
)

adb wait-for-device
adb shell "su -c id" | findstr /i "uid=0" >nul
if errorlevel 1 (
    echo [ERROR] Root (su) not available via ADB. Open APatch Manager and grant root to Shell, or patch/flash boot.img first.
    pause
    exit /b 1
)

echo [1/4] Installing companion APKs...
adb install -r "%KIT_DIR%\apks\WarholPortFix.apk"
adb install -r "%KIT_DIR%\apks\WarholMiuiCamFix.apk"
adb install -r "%KIT_DIR%\apks\WarholLive.apk"

echo.
echo [2/4] Pushing APatch module zips to /sdcard/Download/WarholKit/ ...
adb shell "mkdir -p /sdcard/Download/WarholKit"
adb push "%KIT_DIR%\apatch-modules\NeoZygisk.zip" /sdcard/Download/WarholKit/
adb push "%KIT_DIR%\apatch-modules\Vector.zip" /sdcard/Download/WarholKit/
adb push "%KIT_DIR%\apatch-modules\warhol_perm_init.zip" /sdcard/Download/WarholKit/

echo.
echo [3/4] Installing APatch modules via apd (if available)...
adb shell "su -c 'if [ -x /data/adb/apd ]; then /data/adb/apd module install /sdcard/Download/WarholKit/NeoZygisk.zip; /data/adb/apd module install /sdcard/Download/WarholKit/Vector.zip; /data/adb/apd module install /sdcard/Download/WarholKit/warhol_perm_init.zip; else echo APD_NOT_FOUND; fi'"

echo.
echo [4/4] Configuring Vector LSPosed scopes (if Vector is already active)...
adb shell "su -c 'CLI=/data/adb/modules/zygisk_vector/cli; [ -x \"$CLI\" ] || CLI=/data/adb/lspd/cli; if [ -x \"$CLI\" ]; then $CLI modules enable com.warhol.portfix; $CLI scope add com.warhol.portfix system/0 android/0 com.android.systemui/0 com.android.launcher/0 com.android.settings/0 com.oplus.gesture/0 com.android.contacts/0 com.oplus.audio.effectcenter/0 com.oplus.obrain/0 com.android.nfc/0 com.oplus.safecenter/0 com.oplus.athena/0; $CLI modules enable com.warhol.miuicamera; $CLI scope add com.warhol.miuicamera com.android.camera/0; echo SCOPES_CONFIGURED; else echo VECTOR_REBOOT_NEEDED; fi'"

echo.
echo ========================================================================
echo If you saw VECTOR_REBOOT_NEEDED above:
echo   1. Reboot your phone once so NeoZygisk + Vector + warhol_perm_init load.
echo   2. Re-run this script once after reboot to auto-configure LSPosed scopes.
echo   3. Reboot one final time. Done!
echo ========================================================================
pause
exit /b 0
