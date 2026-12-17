"""Copy a byte range from a sparse Android image without unsparsing the image."""
import struct
import sys

image, output, start, size = sys.argv[1:]
start, size = int(start), int(size)
end = start + size
with open(image, "rb") as inp, open(output, "xb") as dst:
    magic, major, _, header, chunk, block, _, entries, _ = struct.unpack("<I4H4I", inp.read(28))
    if (magic, major) != (0xED26FF3A, 1):
        raise ValueError("Unsupported sparse image")
    inp.seek(header)
    position = 0
    for _ in range(entries):
        kind, _, blocks, total = struct.unpack("<2H2I", inp.read(12))
        inp.seek(chunk-12, 1)
        payload = inp.tell()
        after = position + blocks * block
        lo, hi = max(start, position), min(end, after)
        if hi > lo:
            count = hi - lo
            if kind == 0xCAC1:
                inp.seek(payload + lo - position)
                while count:
                    data = inp.read(min(count, 2**20))
                    if not data:
                        raise EOFError("Truncated sparse image")
                    dst.write(data)
                    count -= len(data)
            elif kind == 0xCAC2:
                word = inp.read(4)
                if lo % 4 or count % 4:
                    raise ValueError("Unaligned fill extent")
                data = word * (2**18)
                while count:
                    part = min(len(data), count)
                    dst.write(data[:part])
                    count -= part
            elif kind == 0xCAC3:
                dst.seek(count, 1)
            else:
                raise ValueError(f"Unexpected chunk {kind:#x}")
        if after >= end:
            dst.truncate(size)
            break
        inp.seek(payload + total - chunk)
        position = after
    else:
        raise ValueError("Incomplete range")
