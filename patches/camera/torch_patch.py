"""Replace the abort in the confirmed Warhol torch getter with its error path."""
import hashlib
from pathlib import Path
import struct
import sys

source, output = (Path(arg) for arg in sys.argv[1:])
data = bytearray(source.read_bytes())
site, error_path = 0x27B48, 0x27BA0
build_id = bytes.fromhex("580fc7315ed1773ff5ef85662bcb58fb")
if build_id not in data[:0x10000]:
    raise SystemExit("Unexpected Build ID")
for offset, word in ((site, 0x940004CA), (error_path, 0x12800240), (error_path+4, 0xF94013E8)):
    if struct.unpack_from("<I", data, offset)[0] != word:
        raise SystemExit(f"Unexpected instruction at {offset:#x}")
print("Source", hashlib.sha256(data).hexdigest())
branch = 0x14000000 | ((error_path-site)//4)
struct.pack_into("<I", data, site, branch)
with output.open("xb") as stream:
    stream.write(data)
print("Patched", hashlib.sha256(data).hexdigest())
