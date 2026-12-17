#!/system/bin/sh
DIR=/data/local/tmp/whdisp
STATE="$DIR/state"
mkdir -p "$STATE"
trap '
  kill "$CHILD" 2>/dev/null || true
  wait "$CHILD" 2>/dev/null || true
  sh "$DIR/run.sh" restore >> "$STATE/watch.log" 2>&1 || true
  rm -f "$STATE/watch.pid" "$STATE/child.pid"
  exit 0
' INT TERM
echo $$ > "$STATE/watch.pid"
sh "$DIR/run.sh" daemon >> "$STATE/watch.log" 2>&1 &
CHILD=$!
echo "$CHILD" > "$STATE/child.pid"
wait "$CHILD"
rm -f "$STATE/watch.pid" "$STATE/child.pid"
