"""Read-only probe for Dead Space Ignition FORE resource families.

The Xbox files have a zlib outer wrapper.  The PS3 files use the 64 KiB
chunk stream used by the PS3 project.  This tool deliberately stops at the
container/index level: it does not reinterpret GPU payload bytes and never
writes into an original resource tree.
"""
from __future__ import annotations

import argparse
import json
import struct
import zlib
from pathlib import Path

GROUP = 512 * 1024
CHUNK = 64 * 1024


def decode_ps3(data: bytes) -> bytes:
    if len(data) < 8:
        raise ValueError("truncated PS3 chunk stream")
    expected = struct.unpack_from(">I", data)[0]
    at = 4
    total = 0
    output = bytearray()
    while total < expected:
        group_start = at
        if at + 4 > len(data):
            raise ValueError("missing PS3 group header")
        count = struct.unpack_from(">I", data, at)[0]
        at += 4
        boundary = ((group_start // GROUP) + 1) * GROUP
        if not 0 < count <= 4096 or at + count * 4 > min(len(data), boundary):
            raise ValueError("invalid PS3 chunk table")
        sizes = struct.unpack_from(">" + str(count) + "I", data, at)
        at += count * 4
        for word in sizes:
            size = word & 0x7FFFFFFF
            if not size or at + size > min(len(data), boundary):
                raise ValueError("invalid PS3 chunk size")
            packed = data[at : at + size]
            at += size
            if word & 0x80000000:
                inflater = zlib.decompressobj(-15)
                chunk = inflater.decompress(packed, CHUNK + 1)
                if not inflater.eof or inflater.unused_data or inflater.unconsumed_tail:
                    raise ValueError("invalid PS3 raw-deflate chunk")
            else:
                chunk = packed
            if not 0 < len(chunk) <= CHUNK or total + len(chunk) > expected:
                raise ValueError("invalid PS3 output chunk")
            output.extend(chunk)
            total += len(chunk)
        if total < expected:
            if any(data[at:boundary]):
                raise ValueError("non-zero PS3 group padding")
            at = boundary
    if total != expected or at != len(data):
        raise ValueError("PS3 size or EOF mismatch")
    return bytes(output)


def decode_file(path: Path, platform: str) -> bytes:
    raw = path.read_bytes()
    if platform == "xbox":
        data = zlib.decompress(raw)
        if len(data) < 4:
            raise ValueError("truncated Xbox wrapper")
        expected = struct.unpack_from(">I", data)[0]
        if expected != len(data) - 4:
            raise ValueError("Xbox wrapper size does not match payload")
        return data[4:]
    return decode_ps3(raw)


def probe(path: Path, platform: str) -> dict:
    payload = decode_file(path, platform)
    if len(payload) < 32 or payload[:4] != b"FORE":
        raise ValueError(f"{path}: decoded payload is not FORE")
    words = [struct.unpack_from(">I", payload, at)[0] for at in range(0, len(payload) - 3, 4)]
    powers = {256: 0, 512: 0, 1024: 0, 2048: 0, 4096: 0}
    for word in words:
        if word in powers:
            powers[word] += 1
    return {
        "path": str(path),
        "platform": platform,
        "payload_bytes": len(payload),
        "magic": payload[:4].decode("ascii"),
        "header": {
            "size_a": struct.unpack_from(">I", payload, 4)[0],
            "size_b": struct.unpack_from(">I", payload, 8)[0],
            "endian_marker": payload[12:16].hex(),
            "version": struct.unpack_from(">I", payload, 16)[0],
            "content_hash": f"{struct.unpack_from('>I', payload, 20)[0]:08x}",
            "size_c": struct.unpack_from(">I", payload, 24)[0],
            "metadata_bytes": struct.unpack_from(">I", payload, 28)[0],
        },
        "power_of_two_word_counts": powers,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("platform", choices=("xbox", "ps3"))
    parser.add_argument("path", type=Path)
    args = parser.parse_args()
    print(json.dumps(probe(args.path, args.platform), indent=2))


if __name__ == "__main__":
    main()
