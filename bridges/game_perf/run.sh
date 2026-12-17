#!/system/bin/sh
set -eu
[ "$(id -u)" = 2000 ]
[ "$(getprop ro.gsid.image_running)" = 1 ]
D=/data/local/tmp/whperf
cd "$D"
export LD_LIBRARY_PATH="$D"
export CLASSPATH="$D/perf.jar:$D/UniperfClient.jar"
export BOOTCLASSPATH="$BOOTCLASSPATH:$CLASSPATH"
exec app_process /system/bin --nice-name=warhol_perf PerfLink "$1"