#!/system/bin/sh
[ "$(getprop ro.gsid.image_running)" = 1 ] || exit 0
MODDIR=${0%/*}
rm -f "$MODDIR/pending"
INFO=/data/system/users/0/wallpaper_info.xml
PREFS=/data/user_de/0/com.heytap.colorfulengine/shared_prefs/sp_theme_type_all.xml
COMPONENT=com.heytap.colorfulengine/.wallpaper.service.ColorfulWallpaperService
[ -s "$INFO" ] && [ -s "$PREFS" ] || exit 0
wp=$(grep -m1 '^<wp ' "$INFO")
case "$wp" in *" component=\"$COMPONENT\""*) ;; *) exit 0;; esac
grep -q '^<kwp ' "$INFO" && exit 0
id=$(echo "$wp" | sed -n 's/^<wp id="\([0-9][0-9]*\)".*/\1/p')
[ -n "$id" ] || exit 0
hash=$(sha256sum "$PREFS" | cut -d' ' -f1)
[ -n "$hash" ] || exit 0
umask 077
printf '%s %s %s\n' "$(cat /proc/sys/kernel/random/boot_id)" "$id" "$hash" > "$MODDIR/pending"