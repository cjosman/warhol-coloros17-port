#!/system/bin/sh
set -eu
D=/data/local/tmp/whgame
[ "$(getprop ro.gsid.image_running)" = 1 ]
[ "$(id -u)" = 2000 ]
cd "$D"
export LD_LIBRARY_PATH="$D"
export CLASSPATH="$D/game.jar"
export BOOTCLASSPATH="$BOOTCLASSPATH:$CLASSPATH"
exec app_process /system/bin --nice-name=warhol_touch GameTouch "$1"