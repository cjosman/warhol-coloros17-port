#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
KIT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"

echo "========================================================================"
echo "  Xiaomi 17T Pro (warhol) - Post-APatch & Vector LSPosed Setup"
echo "========================================================================"
echo ""

command -v adb >/dev/null 2>&1 || { echo "[ERROR] adb not found in PATH."; exit 1; }
adb wait-for-device

if ! adb shell "su -c id" | grep -q "uid=0"; then
    echo "[ERROR] Root (su) not available via ADB. Grant Shell root in APatch Manager first."
    exit 1
fi

echo "[1/4] Installing companion APKs..."
adb install -r "$KIT_DIR/apks/WarholPortFix.apk"
adb install -r "$KIT_DIR/apks/WarholMiuiCamFix.apk"
adb install -r "$KIT_DIR/apks/WarholLive.apk"

echo "[2/4] Pushing APatch module zips to /sdcard/Download/WarholKit/ ..."
adb shell "mkdir -p /sdcard/Download/WarholKit"
adb push "$KIT_DIR/apatch-modules/NeoZygisk.zip" /sdcard/Download/WarholKit/
adb push "$KIT_DIR/apatch-modules/Vector.zip" /sdcard/Download/WarholKit/
adb push "$KIT_DIR/apatch-modules/warhol_perm_init.zip" /sdcard/Download/WarholKit/

echo "[3/4] Installing APatch modules via apd (if available)..."
adb shell "su -c '
if [ -x /data/adb/apd ]; then
    /data/adb/apd module install /sdcard/Download/WarholKit/NeoZygisk.zip
    /data/adb/apd module install /sdcard/Download/WarholKit/Vector.zip
    /data/adb/apd module install /sdcard/Download/WarholKit/warhol_perm_init.zip
else
    echo APD_NOT_FOUND
fi
'"

echo "[4/4] Configuring Vector LSPosed scopes (if Vector is already active)..."
adb shell "su -c '
CLI=/data/adb/modules/zygisk_vector/cli
[ -x "$CLI" ] || CLI=/data/adb/lspd/cli
if [ -x "\$CLI" ]; then
    "\$CLI" modules enable com.warhol.portfix
    "\$CLI" scope add com.warhol.portfix system/0 android/0 com.android.systemui/0 com.android.launcher/0 com.android.settings/0 com.oplus.gesture/0 com.android.contacts/0 com.oplus.audio.effectcenter/0 com.oplus.obrain/0 com.android.nfc/0 com.oplus.safecenter/0 com.oplus.athena/0
    "\$CLI" modules enable com.warhol.miuicamera
    "\$CLI" scope add com.warhol.miuicamera com.android.camera/0
    echo SCOPES_CONFIGURED
else
    echo VECTOR_REBOOT_NEEDED
fi
'"

echo ""
echo "If you saw VECTOR_REBOOT_NEEDED above:"
echo "  1. Reboot once so NeoZygisk + Vector + warhol_perm_init load."
echo "  2. Re-run this script once after reboot to auto-configure LSPosed scopes."
echo "  3. Reboot one final time. Done!"
