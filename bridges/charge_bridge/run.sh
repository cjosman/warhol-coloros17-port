#!/system/bin/sh
DIR=/data/local/tmp/whcharge
STATE="$DIR/state"
mkdir -p "$STATE"
export CLASSPATH="$DIR/charge.jar"
export BOOTCLASSPATH="$BOOTCLASSPATH:$CLASSPATH"
exec app_process /system/bin --nice-name=warhol_charge ChargeBridge "${1:-daemon}" "$STATE"
