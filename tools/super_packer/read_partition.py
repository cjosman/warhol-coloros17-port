"""Resume a read-only partition dump after an ADB reconnect."""
import hashlib
from pathlib import Path
import subprocess
import sys
import time

serial, device, target, total = sys.argv[1:]
total, chunk = int(total), 1024 * 1024
if not device.startswith("/dev/block/by-name/") or not device.rsplit("/", 1)[1].replace("_","").isalnum():
    raise SystemExit("Unexpected partition path")
target = Path(target)
part = target.with_suffix(target.suffix + ".partial")
if target.exists():
    raise SystemExit("Destination already exists")
adb = ["adb", "-s", serial]
position = part.stat().st_size if part.exists() else 0
if not 0 <= position <= total:
    raise SystemExit("Partial dump has unexpected length")
failures = 0
with part.open("r+b" if part.exists() else "xb") as out:
    while position < total and failures < 12:
        position -= position % chunk
        out.truncate(position)
        out.seek(position)
        start = position
        with subprocess.Popen(adb + ["exec-out", f"dd if={device} bs={chunk} skip={position//chunk} 2>/dev/null"], stdout=subprocess.PIPE) as proc:
            while position < total:
                data = proc.stdout.read(min(total-position, chunk))
                if not data:
                    break
                out.write(data)
                position += len(data)
            extra = proc.stdout.read(1)
            result = proc.wait()
            if extra:
                raise SystemExit("Partition output exceeded expected size")
        out.flush()
        if position == total and result == 0:
            break
        if position == total:
            position -= min(total, chunk)
        failures = 0 if position - start >= 64*chunk else failures + 1
        print(f"Reconnecting at {position//chunk} MiB", flush=True)
        time.sleep(3)
    if position != total:
        raise SystemExit("Partition read incomplete")
part.rename(target)
with target.open("rb") as stream:
    print(hashlib.file_digest(stream, "sha256").hexdigest(), target, flush=True)
