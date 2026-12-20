#!/system/bin/sh
umask 022
echo 0 > /sys/fs/selinux/enforce 2>/dev/null || setenforce 0 2>/dev/null || true

# Wait briefly if init.warhol.rc already started warhol_modules
i=0
while [ "$(getprop init.svc.warhol_modules)" = "running" ] && [ "$i" -lt 25 ]; do
    sleep 0.2
    i=$((i + 1))
done

# Always run warhol_modules.sh ONCE cleanly under umask 022 + Permissive (never rely on /dev/wmtWifi)
if [ ! -f /dev/warhol_modules_ran ]; then
    sh /system/bin/warhol_modules.sh 2>/dev/null || true
    touch /dev/warhol_modules_ran
fi

# Prevent init.warhol.rc from re-running warhol_modules.sh later under umask 077
printf '#!/system/bin/sh\nexit 0\n' > /dev/warhol_noop.sh
chmod 0755 /dev/warhol_noop.sh
chcon u:object_r:system_file:s0 /dev/warhol_noop.sh 2>/dev/null || true
mount -o bind /dev/warhol_noop.sh /system/bin/warhol_modules.sh 2>/dev/null || true

# Guarantee FOD / LHBM / disp_feature device node & symlink (needed for FOD!)
mkdir -p /dev/mi_display
chmod 0755 /dev/mi_display
ln -sf /dev/disp_feature /dev/mi_display/disp_feature
chmod 0666 /dev/disp_feature 2>/dev/null || true

# Guarantee FrameworkResOverlay_warhol.apk (config_screenBrightnessDoze=60) is 0444 world-readable and mounted cleanly
if [ -f /dev/warhol_fw_ovl.apk ]; then
    chmod 0444 /dev/warhol_fw_ovl.apk 2>/dev/null || true
    chown 0:0 /dev/warhol_fw_ovl.apk 2>/dev/null || true
    chcon u:object_r:vendor_overlay_file:s0 /dev/warhol_fw_ovl.apk 2>/dev/null || true
    touch -d "2009-01-01 02:00:00" /dev/warhol_fw_ovl.apk 2>/dev/null || true
fi
if ! grep -q FrameworkResOverlay /proc/mounts 2>/dev/null; then
    cp /system/modules/FrameworkResOverlay_warhol.apk /dev/warhol_fw_ovl.apk
    chmod 0444 /dev/warhol_fw_ovl.apk
    chown 0:0 /dev/warhol_fw_ovl.apk
    chcon u:object_r:vendor_overlay_file:s0 /dev/warhol_fw_ovl.apk 2>/dev/null || true
    touch -d "2009-01-01 02:00:00" /dev/warhol_fw_ovl.apk 2>/dev/null || true
    mount -o bind /dev/warhol_fw_ovl.apk /vendor/overlay/FrameworkResOverlay/FrameworkResOverlay.apk 2>/dev/null || true
    mount -o remount,ro,bind /dev/warhol_fw_ovl.apk /vendor/overlay/FrameworkResOverlay/FrameworkResOverlay.apk 2>/dev/null || true
fi
chmod 0444 /vendor/overlay/FrameworkResOverlay/FrameworkResOverlay.apk 2>/dev/null || true

# Run Torch HAL + Wallpaper early hook cleanly under umask 022
if ! grep -q libmtkcam_devicemgr /proc/mounts 2>/dev/null; then
    sh /system/modules/warhol/runtime.sh early 2>/dev/null || true
fi
if [ -f /dev/warhol_torch.so ]; then
    chmod 0444 /dev/warhol_torch.so 2>/dev/null || true
fi

# Prevent init.warhol.rc warhol_permanent_late from racing with service.sh,
# overwriting sustained perf.jar, and getting its bridge children killed on oneshot exit
mount -o bind /dev/warhol_noop.sh /system/modules/warhol/runtime.sh 2>/dev/null || true

# Silence OplusGcSupressionHelper NoSuchMethodException/NPE spam in Launcher & UI
# and enable SurfaceFlinger idle refresh-rate drop (120/144Hz -> 60Hz on static screen)
# Disable OPPO LTPO ADFR, 20fps underscreen-ALS screenshot capture, and absent Action Button
if [ -x /data/adb/ap/bin/resetprop ]; then
    /data/adb/ap/bin/resetprop -n sys.gcsupression.optimize.enable 0 2>/dev/null || true
    /data/adb/ap/bin/resetprop -n persist.oplus.display.vrr.adfr 0 2>/dev/null || true
    /data/adb/ap/bin/resetprop -n persist.oplus.display.vrr 0 2>/dev/null || true
    /data/adb/ap/bin/resetprop -n ro.display.underscreen.lightsensor.support 0 2>/dev/null || true
    /data/adb/ap/bin/resetprop -n ro.oplus.key.actionbutton 0 2>/dev/null || true
    /data/adb/ap/bin/resetprop -n ro.surface_flinger.set_idle_timer_ms 1100 2>/dev/null || true
    /data/adb/ap/bin/resetprop -n ro.surface_flinger.set_touch_timer_ms 1100 2>/dev/null || true
    /data/adb/ap/bin/resetprop -n ro.surface_flinger.use_content_detection_for_refresh_rate true 2>/dev/null || true
else
    setprop sys.gcsupression.optimize.enable 0 2>/dev/null || true
fi
