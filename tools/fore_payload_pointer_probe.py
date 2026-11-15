"""Locate FORE descriptor words that point into the companion ``.zig``.

The FORE index and payload are separate files.  A word inside a decoded
``.zif`` is a useful payload candidate only when it lies beyond the decoded
index size and inside the decoded ``.zig`` size.  This probe reports those
words and conservative ranges up to the next candidate; it never writes or
rewraps either source asset.
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import struct
from pathlib import Path


def _load(name: str):
    path = Path(__file__).with_name(name + ".py")
    spec = importlib.util.spec_from_file_location(name, path)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"cannot load {path}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def _candidates(zif: Path, zig: Path, platform: str, section_ordinal: int | None) -> dict:
    codec = _load("fore_asset_probe")
    sections = _load("fore_section_map")
    zif_payload = codec.decode_file(zif, platform)
    zig_payload = codec.decode_file(zig, platform)
    section_map = sections.section_map(zif, platform)
    rows = []
    ordinals = range(section_map["section_count"])
    if section_ordinal is not None:
        if not 0 <= section_ordinal < section_map["section_count"]:
            raise ValueError("section ordinal outside the FORE table")
        ordinals = (section_ordinal,)
    for ordinal in ordinals:
        start = section_map["section_starts"][ordinal]
        size = section_map["section_sizes"][ordinal]
        end = start + size
        for record_offset in range(start, max(start, end - 3), 4):
            words = []
            for word_offset in range(record_offset, min(end, record_offset + 60), 4):
                value = struct.unpack_from(">I", zif_payload, word_offset)[0]
                if len(zif_payload) <= value < len(zig_payload) and value % 0x10 == 0:
                    words.append({
                        "word_offset": word_offset,
                        "word_index": (word_offset - record_offset) // 4,
                        "zig_offset": value,
                    })
            if words:
                rows.append({
                    "section_ordinal": ordinal,
                    "record_offset": record_offset,
                    "record_flag": f"0x{struct.unpack_from('>I', zif_payload, record_offset)[0]:08x}",
                    "candidates": words,
                })
    unique = sorted({item["zig_offset"] for row in rows for item in row["candidates"]})
    ranges = []
    for index, offset in enumerate(unique):
        next_offset = unique[index + 1] if index + 1 < len(unique) else len(zig_payload)
        if next_offset > offset:
            ranges.append({"zig_offset": offset, "bytes_to_next_candidate": next_offset - offset})
    return {
        "zif": str(zif),
        "zig": str(zig),
        "platform": platform,
        "zif_payload_bytes": len(zif_payload),
        "zig_payload_bytes": len(zig_payload),
        "section_ordinal_filter": section_ordinal,
        "records": rows,
        "unique_zig_offsets": [f"0x{value:08x}" for value in unique],
        "candidate_ranges": ranges,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--xbox-zif", type=Path, required=True)
    parser.add_argument("--xbox-zig", type=Path, required=True)
    parser.add_argument("--ps3-zif", type=Path, required=True)
    parser.add_argument("--ps3-zig", type=Path, required=True)
    parser.add_argument("--section", type=int, default=None)
    args = parser.parse_args()
    result = {
        "xbox": _candidates(args.xbox_zif, args.xbox_zig, "xbox", args.section),
        "ps3": _candidates(args.ps3_zif, args.ps3_zig, "ps3", args.section),
        "source_written": False,
    }
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
