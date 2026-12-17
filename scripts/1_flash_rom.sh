#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
KIT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
INIT_BOOT="$KIT_DIR/init_boot_warhol_fswrap.img"
SUPER_IMG="${1:-$KIT_DIR/super_coloros_global_301.img}"

echo "========================================================================"
echo "  Xiaomi 17T Pro (warhol) - ColorOS 17 Global 301 Permanent ROM Flasher"
echo "========================================================================"
echo ""
echo "[!] WARNING:"
echo "    - ONLY for Xiaomi 17T Pro (codename: warhol, MT6993)."
echo "    - Requires stock HyperOS 4 (Android 16 GRF) vendor on Slot A."
echo "    - Flashing will WIPE ALL USERDATA (fastboot -w)."
echo "    - NEVER flash vbmeta with --disable-verity or --disable-verification."
echo ""

[[ -f "$INIT_BOOT" ]] || { echo "[ERROR] Missing: $INIT_BOOT"; exit 1; }
[[ -f "$SUPER_IMG" ]] || { echo "[ERROR] Missing super image: $SUPER_IMG"; exit 1; }
command -v fastboot >/dev/null 2>&1 || { echo "[ERROR] fastboot not found in PATH."; exit 1; }

fastboot devices
SLOT="$(fastboot getvar current-slot 2>&1 | awk -F': ' '/current-slot/{print $2}' | tr -d '\r\n ')"
echo "Detected active slot: ${SLOT:-unknown}"
if [[ "$SLOT" != "a" ]]; then
    echo "[ERROR] Active slot is '${SLOT:-unknown}', but this super image requires Slot A."
    exit 1
fi

read -r -p "Type YES to flash init_boot_a + super and WIPE userdata: " CONFIRM
if [[ "$CONFIRM" != "YES" ]]; then
    echo "Aborted by user."
    exit 0
fi

echo "[1/3] Flashing init_boot_a (fs_wrap)..."
fastboot flash init_boot_a "$INIT_BOOT"

echo "[2/3] Flashing super (ColorOS 17 Global 301, ~5 minutes)..."
fastboot flash super "$SUPER_IMG"

echo "[3/3] Formatting userdata (fastboot -w)..."
fastboot -w

echo "[DONE] Flash completed cleanly! Rebooting into ColorOS 17 Global 301..."
fastboot reboot
echo "Next: Complete setup, install APatch + patch your stock boot.img, then run scripts/2_setup_post_apatch.sh"
