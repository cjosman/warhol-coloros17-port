from pathlib import Path
import hashlib, struct
src = Path(__file__).with_name("libcsextimpl.so")
data = bytearray(src.read_bytes())
if hashlib.sha256(data).hexdigest() != "0558bfed2ea4c3a35782b4a69731e15bff8c87dc7c1b805d2225a5056c9c89dd":
    raise ValueError("Wrong ColorOS build")
# Common and MTK customIntelligentEviction. Preserve config lookup and
# package argument. Default feature_evication_enable to false for ID 6.
for pc in (0x8c98c, 0x11594c):
    delta = 0x3f9b1 - pc
    if not -(1<<20) <= delta < (1<<20):
        raise ValueError("ADR out of range")
    adr = 0x10000000 | ((delta & 3)<<29) | (((delta>>2)&0x7ffff)<<5)
    struct.pack_into("<III", data, pc, adr, 0x71001a9f, 0x1a9f07e1)
src.with_name("libcsextimpl_cam6.so").write_bytes(data)
