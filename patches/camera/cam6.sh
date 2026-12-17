#!/system/bin/sh
# Run as root in init mount namespace. Only modifies the running DSU.
set -eu
[ "$(getprop ro.gsid.image_running)" = 1 ] || exit 1
dst=/system/system_ext/lib64/libcsextimpl.so
src=/dev/leica_ovl/cam6.so
original=0558bfed2ea4c3a35782b4a69731e15bff8c87dc7c1b805d2225a5056c9c89dd
patched=3dec022548ba29568644c5797ff5fa51cf926560e2baa990bea15fe26e13f44b
digest() { sha256sum "$1" | cut -d' ' -f1; }
case "$1" in
apply)
    [ "$(digest "$dst")" = "$original" ] || exit 2
    [ "$(digest /data/local/tmp/warhol_cam6.so)" = "$patched" ] || exit 3
    mkdir -p /dev/leica_ovl
    cp /data/local/tmp/warhol_cam6.so "$src.new"
    chmod 644 "$src.new"
    chcon u:object_r:system_lib_file:s0 "$src.new"
    mv "$src.new" "$src"
    mount --bind "$src" "$dst"
    expected=$patched ;;
undo)
    [ "$(digest "$dst")" = "$patched" ] || exit 4
    grep -Fq " /leica_ovl/cam6.so $dst " /proc/self/mountinfo || exit 5
    umount "$dst"
    expected=$original ;;
status) sha256sum "$dst" /system/lib64/libcameraservice.so; pidof cameraserver; exit ;;
*) exit 6 ;;
esac
[ "$(digest "$dst")" = "$expected" ]
setprop ctl.restart cameraserver
sleep 3
pidof cameraserver