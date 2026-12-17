"""Pack a slot-a Warhol port using the handset's stock liblp geometry."""
import argparse
import hashlib
from pathlib import Path
import struct

from inspect_super import checked

REDIRECT = {"system_a", "system_ext_a", "product_a"}
PTN, EXT, GROUP, DEVICE = "<36s4I", "<QIQI", "<36sIQ", "<QIIQ36sI"


def name(raw):
    return raw.split(b"\0", 1)[0].decode("ascii")


def aligned(n, alignment):
    return (n + alignment - 1) // alignment * alignment


def pack(stock, system, output):
    with stock.open("rb") as stream:
        prefix = stream.read(12288)
        stream.seek(12288)
        meta = stream.read(65536)
    geometry = prefix[4096:8192]
    if struct.unpack_from("<2I", geometry) != (0x616C4467, 52):
        raise ValueError("Unknown geometry")
    checked(geometry[:52], 8)
    checked(prefix[8192:8244], 8)
    if prefix[8192:8192+52] != geometry[:52]:
        raise ValueError("Geometry copies differ")
    limit, slots, block = struct.unpack_from("<3I", geometry, 40)
    if (limit, slots, block) != (65536, 3, 4096):
        raise ValueError("Unexpected geometry")
    magic, major, minor, hsize = struct.unpack_from("<I2HI", meta)
    if (magic, major, minor, hsize) != (0x414C5030, 10, 2, 256):
        raise ValueError("Unknown liblp metadata")
    checked(meta[:hsize], 12)
    size = struct.unpack_from("<I", meta, 44)[0]
    content = meta[hsize:hsize+size]
    if hashlib.sha256(content).digest() != meta[48:80]:
        raise ValueError("Stock table checksum mismatch")

    def table(i, fmt):
        offset, count, width = struct.unpack_from("<3I", meta, 80+i*12)
        if width != struct.calcsize(fmt) or offset+count*width > len(content):
            raise ValueError("Invalid input table")
        return [struct.unpack_from(fmt, content, offset+j*width) for j in range(count)]

    partitions, extents, groups, disks = [table(i, f) for i, f in enumerate((PTN, EXT, GROUP, DEVICE))]
    if len(disks) != 1:
        raise ValueError("Multiple block devices")
    first, alignment, bias, capacity, disk, flags = disks[0]
    if (name(disk), capacity, alignment, bias, flags) != ("super", 13421772800, 1048576, 0, 0):
        raise ValueError("Unexpected stock block device")
    if stock.stat().st_size != capacity:
        raise ValueError("Backup does not cover the full device")
    if system.stat().st_size % block:
        raise ValueError("Unaligned EROFS image")
    offsets, new_extents, new_partitions, group_usage = [], [], [], {}
    cursor = first * 512
    for raw, attr, begin, count, group in partitions:
        part = name(raw)
        segments = []
        for sectors, target, sector, source in extents[begin:begin+count]:
            if target != 0 or source != 0 or (sector+sectors)*512 > capacity:
                raise ValueError(f"Unsupported source extent {part}")
            segments.append((sector*512, sectors*512))
        if part.endswith("_b") and segments:
            raise ValueError("Slot B has data. Preserve it through a separate build")
        if part == "system_a":
            segments = [(0, system.stat().st_size)]
        elif part in REDIRECT:
            segments = []
        length = sum(length for _, length in segments)
        new_partitions.append((raw, attr, len(new_extents), int(bool(length)), group))
        if length:
            cursor = aligned(cursor, alignment)
            new_extents.append((length//512, 0, cursor//512, 0))
            offsets.append((part, cursor, segments))
            group_usage[group] = group_usage.get(group, 0) + length
            print(f"{part} {length} B @ {cursor}", flush=True)
            cursor += length
    if cursor > capacity:
        raise ValueError(f"Needs {cursor} B but super has {capacity} B")
    for i, (_, _, limit_bytes) in enumerate(groups):
        if limit_bytes and group_usage.get(i, 0) > limit_bytes:
            raise ValueError("Group limit exceeded")

    new_meta = bytearray(meta[:hsize])
    content = bytearray()
    for i, (fmt, rows) in enumerate(zip((PTN, EXT, GROUP, DEVICE), (new_partitions,new_extents,groups,disks))):
        struct.pack_into("<3I", new_meta, 80+i*12, len(content), len(rows), struct.calcsize(fmt))
        for row in rows:
            content.extend(struct.pack(fmt, *row))
    struct.pack_into("<I", new_meta, 44, len(content))
    new_meta[48:80] = hashlib.sha256(content).digest()
    new_meta[12:44] = bytes(32)
    new_meta[12:44] = hashlib.sha256(new_meta).digest()
    slot = bytes(new_meta + content).ljust(limit, b"\0")

    with output.open("x+b") as dst, stock.open("rb") as original, system.open("rb") as replacement:
        dst.truncate(capacity)
        dst.write(prefix)
        dst.write(slot * (2*slots))
        for part, pos, segments in offsets:
            source = replacement if part == "system_a" else original
            checksum = hashlib.sha256()
            dst.seek(pos)
            for src_pos, length in segments:
                source.seek(src_pos)
                while length:
                    data = source.read(min(length, 4*2**20))
                    if not data:
                        raise EOFError(part)
                    dst.write(data)
                    checksum.update(data)
                    length -= len(data)
            dst.flush()
            size = dst.tell() - pos
            dst.seek(pos)
            actual = hashlib.sha256()
            while size:
                data = dst.read(min(size, 4*2**20))
                if not data:
                    raise EOFError(part)
                actual.update(data)
                size -= len(data)
            if checksum.digest() != actual.digest():
                raise ValueError(f"Copy mismatch {part}")
            print(f"{part} sha256 {actual.hexdigest()}", flush=True)
    print(f"Unused tail {capacity-cursor} B", flush=True)


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("stock", type=Path)
    p.add_argument("system", type=Path)
    p.add_argument("output", type=Path)
    a = p.parse_args()
    pack(a.stock, a.system, a.output)
