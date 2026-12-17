#!/system/bin/sh
DIR=/data/local/tmp/whdisp
STATE="$DIR/state"
mkdir -p "$STATE"
export CLASSPATH="$DIR/display.jar"
export BOOTCLASSPATH="$BOOTCLASSPATH:$CLASSPATH"
exec app_process /system/bin --nice-name=warhol_display DisplayBridge "${1:-daemon}" "$STATE"
