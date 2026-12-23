#!/system/bin/sh
# Wait until Android framework (PackageManager, PowerManager, Settings) is fully up
i=0
while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$i" -lt 90 ]; do
    sleep 2
    i=$((i + 1))
done
sleep 6

# Stage runtime directories cleanly with world-readable 0644 files (UID 2000 compatible)
BUNDLE=/system/modules/warhol
for pair in "whgame:2000" "whperf:0" "whcharge:0" "whdisp:0"; do
    name=${pair%:*}
    owner=${pair#*:}
    dir="/data/local/tmp/$name"
    mkdir -p "$dir" "$dir/state"
    cp -f "$BUNDLE/$name/"* "$dir/" 2>/dev/null || true
    chmod 0755 "$dir"
    chmod 0644 "$dir/"* 2>/dev/null || true
    chmod 0700 "$dir/state"
    chown "$owner:$owner" "$dir/state" 2>/dev/null || true
    restorecon -R "$dir" 2>/dev/null || true
done

# Apply updated bridge jars/libs if bundled in module
MODDIR=${0%/*}
for spec in \
    "perf.jar:/data/local/tmp/whperf/perf.jar" \
    "charge.jar:/data/local/tmp/whcharge/charge.jar" \
    "display.jar:/data/local/tmp/whdisp/display.jar" \
    "game.jar:/data/local/tmp/whgame/game.jar" \
    "libgame.so:/data/local/tmp/whgame/libgame.so"; do
    src="$MODDIR/${spec%%:*}"
    dst="${spec#*:}"
    if [ -f "$src" ]; then
        cp -f "$src" "$dst"
        chmod 0644 "$dst"
        restorecon "$dst" 2>/dev/null || true
    fi
done

pm disable-user --user 0 com.oplus.ota >/dev/null 2>&1 || true

# Silence OplusGcSupressionHelper (VMRuntime.SupressionGC NoSuchMethodException) system-wide
if [ -x /data/adb/ap/bin/resetprop ]; then
    /data/adb/ap/bin/resetprop -n sys.gcsupression.optimize.enable 0 2>/dev/null || true
fi

# Enable native Android cgroup v2 cached-apps freezer & standby (ColorOS HANS daemon is inactive on warhol)
settings put global cached_apps_freezer enabled 2>/dev/null || true
device_config put activity_manager_native_boot use_freezer true 2>/dev/null || true
settings put global app_standby_enabled 1 2>/dev/null || true
settings put global adaptive_battery_management_enabled 1 2>/dev/null || true

# UI fluidity: mark top-app/foreground latency-sensitive and cut ZRAM major-fault stalls
echo 1 > /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null || true
echo 1 > /dev/cpuctl/foreground/cpu.uclamp.latency_sensitive 2>/dev/null || true
echo 5 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true
echo 0 > /proc/sys/vm/page-cluster 2>/dev/null || true
echo 40 > /proc/sys/vm/swappiness 2>/dev/null || true

# Disable Xiaomi millet_binder netlink hook (millet daemon is absent on ColorOS; prevents failed netlink overhead)
echo 0 > /sys/module/millet_core/parameters/millet_binder_switch 2>/dev/null || true

# Restore Flux/ColorfulEngine live wallpaper after first unlock if WallpaperManagerService
# fell back to Changjiang1VideoWallpaper on boot (handles both <wp> and <kwp> setups cleanly)
(
    INFO=/data/system/users/0/wallpaper_info.xml
    PREFS=/data/user_de/0/com.heytap.colorfulengine/shared_prefs/sp_theme_type_all.xml
    COMPONENT=com.heytap.colorfulengine/.wallpaper.service.ColorfulWallpaperService
    FALLBACK=com.android.wallpaper.livepicker/.service.video.Changjiang1VideoWallpaper
    RESTORE_JAR=/data/adb/warhol_wallpaper_runtime/restore.jar

    if [ -s "$PREFS" ] && [ -s "$RESTORE_JAR" ] && grep -q 'coz_source_path' "$PREFS" 2>/dev/null; then
        w=0
        while [ "$w" -lt 60 ]; do
            if dumpsys wallpaper 2>/dev/null | grep -q '^mCurrentUserIsUnlocked=true'; then
                break
            fi
            sleep 2
            w=$((w + 1))
        done
        sleep 2
        if [ "$(am get-current-user 2>/dev/null)" = "0" ] && [ -s "$INFO" ]; then
            wp=$(grep -m1 '^<wp ' "$INFO" 2>/dev/null || true)
            case "$wp" in
                *" component=\"$FALLBACK\""*)
                    stage=$(mktemp -d /data/local/tmp/warhol_wp.XXXXXX 2>/dev/null)
                    if [ -n "$stage" ]; then
                        chmod 755 "$stage"
                        cp "$RESTORE_JAR" "$stage/restore.jar" && chmod 444 "$stage/restore.jar"
                        echo "$(date) restoring Flux wallpaper ($COMPONENT)" >> /data/local/tmp/warhol_wallpaper.log
                        /system/modules/warhol/drop_uid 1000 -c "CLASSPATH=$stage/restore.jar app_process /system/bin RestoreWallpaper $COMPONENT" >> /data/local/tmp/warhol_wallpaper.log 2>&1 || true
                        rm -rf "$stage"
                    fi
                    ;;
            esac
        fi
    fi
) &

# Start all 4 Xiaomi HAL bridges
sh "$BUNDLE/bridges.sh"
