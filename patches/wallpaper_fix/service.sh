#!/system/bin/sh
[ "$(getprop ro.gsid.image_running)" = 1 ] || exit 0
MODDIR=${0%/*}
[ -s "$MODDIR/pending" ] || exit 0
exec >> /data/local/tmp/warhol_wallpaper.log 2>&1
read -r boot id hash < "$MODDIR/pending"
[ "$boot" = "$(cat /proc/sys/kernel/random/boot_id)" ] || exit 0
INFO=/data/system/users/0/wallpaper_info.xml
PREFS=/data/user_de/0/com.heytap.colorfulengine/shared_prefs/sp_theme_type_all.xml
COMPONENT=com.heytap.colorfulengine/.wallpaper.service.ColorfulWallpaperService
FALLBACK=com.android.wallpaper.livepicker/.service.video.Changjiang1VideoWallpaper
# Wait for the first unlock, when ColorOS can open the saved theme files.
while [ "$(getprop sys.boot_completed)" != 1 ] || ! dumpsys wallpaper | grep -q '^mCurrentUserIsUnlocked=true'; do
    sleep 3
done
[ "$(am get-current-user)" = 0 ] || exit 0
rm -f "$MODDIR/pending"
wp=$(grep -m1 '^<wp ' "$INFO")
case "$wp" in "<wp id=\"$id\" "*" component=\"$FALLBACK\""*) ;; *) exit 0;; esac
grep -q '^<kwp ' "$INFO" && exit 0
[ "$(sha256sum "$PREFS" | cut -d' ' -f1)" = "$hash" ] || exit 0
stage=$(mktemp -d /data/local/tmp/warhol_wp.XXXXXX) || exit 1
chmod 755 "$stage" || exit 1
jar="$stage/restore.jar"
trap 'rm -f "$jar"; rmdir "$stage"' EXIT
cp "$MODDIR/restore.jar" "$jar" && chmod 444 "$jar" || exit 1
echo "$(date) restoring wallpaper id=$id"
su 1000 -c "CLASSPATH=$jar app_process /system/bin RestoreWallpaper $COMPONENT"