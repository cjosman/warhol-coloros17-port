#!/system/bin/sh
set -eu
cd /data/local/tmp/whgame
[ "$(id -u)" = 2000 ]
[ "$(getprop ro.gsid.image_running)" = 1 ]
[ ! -f state/stop ]
mkdir state/active || exit 1
cleanup() {
 if [ -f state/owned ]; then timeout 8 sh run.sh restore; fi
}
trap 'cleanup; rmdir state/active' EXIT
trap 'exit 1' TERM INT
cleanup
sh run.sh watch &
child=$!
echo "$child" >state/pid
while kill -0 "$child" 2>/dev/null; do
 if [ -f state/stop ]; then
  sleep 5
  if kill -0 "$child" 2>/dev/null && [ "$(cat /proc/$child/comm)" = warhol_touch ]; then kill "$child"; fi
  break
 fi
 sleep 4
done
wait "$child"