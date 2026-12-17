#!/system/bin/sh
DIR=/data/local/tmp/whcharge
STATE="$DIR/state"
mkdir -p "$STATE"
trap '
  kill "$CHILD" 2>/dev/null || true
  wait "$CHILD" 2>/dev/null || true
  if [ "$(cat "$STATE/owned" 2>/dev/null)" = "1" ]; then
    CLASSPATH="$DIR/charge.jar" app_process "$DIR" ChargeBridge restore >> "$STATE/log" 2>&1 || true
    echo 0 > "$STATE/owned"
  fi
  rm -f "$STATE/watch.pid" "$STATE/child.pid"
  exit 0
' INT TERM
echo $$ > "$STATE/watch.pid"
sh "$DIR/run.sh" >> "$STATE/log" 2>&1 &
CHILD=$!
echo "$CHILD" > "$STATE/child.pid"
wait "$CHILD"
if [ "$(cat "$STATE/owned" 2>/dev/null)" = "1" ]; then
  CLASSPATH="$DIR/charge.jar" app_process "$DIR" ChargeBridge restore >> "$STATE/log" 2>&1 || true
  echo 0 > "$STATE/owned"
fi
rm -f "$STATE/watch.pid" "$STATE/child.pid"
