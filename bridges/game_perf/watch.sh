#!/system/bin/sh
set -eu
cd /data/local/tmp/whperf
[ "$(getprop ro.gsid.image_running)" = 1 ]
[ "$(getprop ro.hardware)" = mt6993 ]
[ "$(sha256sum /odm/etc/UniperfHintMapsConfig.xml | cut -d' ' -f1)" = f574d0b05c86b2ae265b4b95748c65f54a9769573e8c9d54019808af2673aba2 ]
uid=$(pm list packages -U com.oplus.cosa | sed -n 's/^package:com.oplus.cosa uid:\([0-9]*\)$/\1/p')
[ -n "$uid" ]
mkdir state/active
mkfifo state/active/events
chmod 644 state/active/events
logcat -b main -T 1 -v epoch --uid="$uid" -e '^gameinfo perf_mode_type -> ' -s 'COSA->HyperGraphicFeature:D' >state/active/events &
logger=$!
cleanup(){
 kill "$logger" 2>/dev/null || true
 rm -f state/active/events
 rmdir state/active
}
trap cleanup EXIT
su 2000 -c 'sh /data/local/tmp/whperf/run.sh watch' <state/active/events