"""Map the shared FORE section-offset table across Xbox and PS3.

The three resource families use the same section ordinal layout on both
platforms.  The section starts and payload sizes move, so this is a safe
converter map rather than permission to copy bytes between ``.zif`` files.
The tool only decodes and reports; it never writes an original asset.
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import struct
from pathlib import Path


def _codec():
    path = Path(__file__).with_name("fore_asset_probe.py")
    spec = importlib.util.spec_from_file_location("fore_asset_probe", path)
    if spec is None or spec.loader is None:
        raise RuntimeError("cannot load fore_asset_probe.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def _be32(data: bytes, offset: int) -> int:
    return struct.unpack_from(">I", data, offset)[0]


def section_map(path: Path, platform: str) -> dict:
    codec = _codec()
    payload = codec.decode_file(path, platform)
    if len(payload) < 0x70 or payload[:4] != b"FORE":
        raise ValueError(f"{path}: not a decoded FORE payload")
    version = _be32(payload, 0x10)
    if version == 1:
        anchor_offset = 0x54
        table_offset = 0x5C
    elif version == 2:
        anchor_offset = 0x64
        table_offset = 0x68
    else:
        raise ValueError(f"{path}: unsupported FORE version {version}")
    anchor = _be32(payload, anchor_offset)
    if not table_offset < anchor <= len(payload):
        raise ValueError(f"{path}: invalid section table anchor 0x{anchor:x}")

    starts: list[int] = []
    previous = -1
    for offset in range(table_offset, anchor, 4):
        value = _be32(payload, offset)
        if value <= previous or value >= anchor:
            break
        starts.append(value)
        previous = value
    if not starts:
        raise ValueError(f"{path}: empty section offset table")
    ends = starts[1:] + [anchor]
    return {
        "path": str(path),
        "platform": platform,
        "payload_bytes": len(payload),
        "version": version,
        "content_hash": f"{_be32(payload, 0x14):08x}",
        "anchor_offset": f"0x{anchor_offset:04x}",
        "table_offset": f"0x{table_offset:04x}",
        "anchor": anchor,
        "section_count": len(starts),
        "section_starts": starts,
        "section_sizes": [end - start for start, end in zip(starts, ends)],
    }


def compare(xbox: dict, ps3: dict) -> dict:
    if xbox["version"] != ps3["version"]:
        raise ValueError("Xbox/PS3 FORE versions differ")
    if xbox["content_hash"] != ps3["content_hash"]:
        raise ValueError("Xbox/PS3 FORE content hashes differ")
    count = min(xbox["section_count"], ps3["section_count"])
    start_pairs = [
        {"ordinal": i, "xbox": xbox["section_starts"][i], "ps3": ps3["section_starts"][i],
         "delta": ps3["section_starts"][i] - xbox["section_starts"][i]}
        for i in range(count)
    ]
    size_pairs = [
        {"ordinal": i, "xbox": xbox["section_sizes"][i], "ps3": ps3["section_sizes"][i]}
        for i in range(count)
    ]
    return {
        "version": xbox["version"],
        "content_hash": xbox["content_hash"],
        "section_count_equal": xbox["section_count"] == ps3["section_count"],
        "xbox_section_count": xbox["section_count"],
        "ps3_section_count": ps3["section_count"],
        "section_size_mismatch_count": sum(item["xbox"] != item["ps3"] for item in size_pairs),
        "section_start_delta_samples": start_pairs[:4] + start_pairs[-4:],
        "section_size_samples": size_pairs[:4] + size_pairs[-4:],
        "xbox": xbox,
        "ps3": ps3,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--xbox", type=Path, required=True)
    parser.add_argument("--ps3", type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(compare(section_map(args.xbox, "xbox"), section_map(args.ps3, "ps3")),
                     ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
