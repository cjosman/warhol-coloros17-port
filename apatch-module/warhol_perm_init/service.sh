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

# Apply updated sustained-boost warhol_perf jar if bundled in module
MODDIR=${0%/*}
if [ -f "$MODDIR/perf.jar" ]; then
    cp -f "$MODDIR/perf.jar" /data/local/tmp/whperf/perf.jar
    chmod 0644 /data/local/tmp/whperf/perf.jar
    restorecon /data/local/tmp/whperf/perf.jar 2>/dev/null || true
fi

pm disable-user --user 0 com.oplus.ota >/dev/null 2>&1 || true

# Start wallpaper restore + all 4 Xiaomi HAL bridges
if [ -f /data/adb/warhol_wallpaper_runtime/service.sh ]; then
    sh /data/adb/warhol_wallpaper_runtime/service.sh &
fi
sh "$BUNDLE/bridges.sh"
