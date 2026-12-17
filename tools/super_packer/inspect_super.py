"""Report liblp geometry and mappings from a raw or Android sparse super image."""
import argparse
import hashlib
import struct


def prefix(source, size):
    with open(source, "rb") as stream:
        header = stream.read(28)
        if header[:4] != b"\x3a\xff\x26\xed":
            stream.seek(0)
            return stream.read(size)
        _, _, _, file_header, chunk_header, block_size, _, chunks, _ = struct.unpack("<I4H4I", header)
        stream.seek(file_header)
        result = bytearray()
        for _ in range(chunks):
            kind, _, blocks, total = struct.unpack("<2H2I", stream.read(12))
            stream.seek(chunk_header - 12, 1)
            payload = total - chunk_header
            count = min(blocks * block_size, size - len(result))
            if kind == 0xCAC1:
                result.extend(stream.read(count))
                stream.seek(payload - count, 1)
            elif kind == 0xCAC2:
                word = stream.read(4)
                result.extend(word * (count // 4))
            elif kind == 0xCAC3:
                result.extend(bytes(count))
            elif kind == 0xCAC4:
                stream.seek(payload, 1)
            else:
                raise ValueError(f"Unexpected sparse chunk {kind:#x}")
            if len(result) >= size:
                return result
        return result


def checked(data, begin):
    expected = data[begin:begin+32]
    copy = bytearray(data)
    copy[begin:begin+32] = bytes(32)
    if hashlib.sha256(copy).digest() != expected:
        raise ValueError("Metadata checksum mismatch")


def report(path):
    data = prefix(path, 1024 * 1024)
    magic, length = struct.unpack_from("<2I", data, 4096)
    if magic != 0x616C4467:
        raise ValueError("Missing liblp geometry")
    checked(data[4096:4096+length], 8)
    maximum, slots, block_size = struct.unpack_from("<3I", data, 4136)
    offset = 12288
    magic, major, minor, length = struct.unpack_from("<I2HI", data, offset)
    if magic != 0x414C5030:
        raise ValueError("Missing liblp slot 0 metadata")
    checked(data[offset:offset+length], 12)
    size = struct.unpack_from("<I", data, offset+44)[0]
    table = data[offset+length:offset+length+size]
    if hashlib.sha256(table).digest() != data[offset+48:offset+80]:
        raise ValueError("Table checksum mismatch")
    def rows(index, fmt):
        start, count, width = struct.unpack_from("<3I", data, offset+80+index*12)
        if struct.calcsize(fmt) != width or start+count*width > len(table):
            raise ValueError("Invalid table descriptor")
        return [struct.unpack_from(fmt, table, start+i*width) for i in range(count)]
    name = lambda raw: raw.split(b"\0", 1)[0].decode()
    print(f"liblp {major}.{minor}, {slots} slots, metadata {maximum} B, block {block_size} B")
    extents = rows(1, "<QIQI")
    for raw, attributes, first, count, group in rows(0, "<36s4I"):
        print(name(raw), sum(e[0]*512 for e in extents[first:first+count]), extents[first:first+count])
    for first, align, off, capacity, raw, flags in rows(3, "<QIIQ36sI"):
        print(name(raw), f"capacity={capacity} first={first} align={align} offset={off} flags={flags}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("image")
    report(parser.parse_args().image)
