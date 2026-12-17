#!/system/bin/sh
set -eu
[ "$(getprop ro.gsid.image_running)" = 1 ]
[ "$(getprop ro.hardware)" = mt6993 ]
[ "$(settings get global debug_gamemode_value)" = 0 ]
cd /data/local/tmp/whperf
key=ro.mi.os.soc.vendor
case "$1" in
apply)
 if getprop | grep -q '^\[ro.mi.os.soc.vendor\]'; then exit 3; fi
 cat /proc/sys/kernel/random/boot_id >state/socboot
 resetprop -n "$key" mtk
 [ "$(getprop "$key")" = mtk ];;
undo)
 [ "$(cat state/socboot)" = "$(cat /proc/sys/kernel/random/boot_id)" ]
 [ "$(getprop "$key")" = mtk ]
 [ ! -d state/active ]
 resetprop -n -d "$key"
 [ -z "$(getprop "$key")" ];;
*) exit 4;;
esac
setprop ctl.restart uniperf_halservice
sleep 2
p=$(getprop init.svc_debug_pid.uniperf_halservice)
echo "soc=$(getprop "$key") pid=$p"
getprop init.svc.uniperf_halservice
grep libmtkperf /proc/$p/maps | head -1
logcat -d --pid="$p" | head -10
pidof cameraserver system_server com.android.systemui warhol_touch