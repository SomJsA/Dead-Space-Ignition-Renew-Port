"""Build a read-only FORE conversion plan for one resource family.

The plan is an input contract for a future converter.  It pairs stable
descriptor keys where the evidence supports pairing, records the shared
section ordinal, and preserves platform-local pointer words for later
relocation.  It never writes a source asset or a converted asset.
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import struct
from bisect import bisect_right
from pathlib import Path


def _load(name: str):
    path = Path(__file__).with_name(name + ".py")
    spec = importlib.util.spec_from_file_location(name, path)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"cannot load {path}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def _section_ordinal(section_map: dict, offset: int) -> int:
    starts = section_map["section_starts"]
    index = bisect_right(starts, offset) - 1
    return index if index >= 0 and offset < starts[index] + section_map["section_sizes"][index] else -1


def _descriptor_rows(records: list[dict], section_map: dict) -> list[dict]:
    rows = []
    for ordinal, record in enumerate(records):
        rows.append({
            "ordinal": ordinal,
            "section_ordinal": _section_ordinal(section_map, record["zif_offset"]),
            "zif_offset": record["zif_offset"],
            "format_word": record["format_word"],
            "base_bytes": record["base_bytes"],
            "mip_bytes": record["mip_bytes"],
            "raw_words_11_to_14": record["raw_words_11_to_14"],
            "pointer_candidates": record["pointer_candidates"],
        })
    return rows


def _pair(xbox_rows: list[dict], ps3_rows: list[dict]) -> list[dict]:
    result = []
    used: set[int] = set()
    for x in xbox_rows:
        match = None
        for index, p in enumerate(ps3_rows):
            if index in used:
                continue
            if (x["format_word"], x["base_bytes"], x["mip_bytes"], x["ordinal"]) == (
                p["format_word"], p["base_bytes"], p["mip_bytes"], p["ordinal"]
            ):
                match = (index, p)
                break
        if match is None:
            continue
        index, p = match
        used.add(index)
        result.append({
            "ordinal": x["ordinal"],
            "section_ordinal": x["section_ordinal"],
            "format_word": x["format_word"],
            "base_bytes": x["base_bytes"],
            "mip_bytes": x["mip_bytes"],
            "xbox": {
                "zif_offset": x["zif_offset"],
                "raw_words_11_to_14": x["raw_words_11_to_14"],
                "pointer_candidates": x["pointer_candidates"],
            },
            "ps3": {
                "zif_offset": p["zif_offset"],
                "raw_words_11_to_14": p["raw_words_11_to_14"],
                "pointer_candidates": p["pointer_candidates"],
            },
        })
    return result


def build_plan(xbox_zif: Path, ps3_zif: Path, xbox_zig: Path, ps3_zig: Path,
               flag: int = 0xC0026086) -> dict:
    probe = _load("fore_asset_probe")
    records = _load("fore_resource_records")
    sections = _load("fore_section_map")
    xbox_zif_map = sections.section_map(xbox_zif, "xbox")
    ps3_zif_map = sections.section_map(ps3_zif, "ps3")
    xbox_rows = _descriptor_rows(records.records(
        probe.decode_file(xbox_zif, "xbox"), flag), xbox_zif_map)
    ps3_rows = _descriptor_rows(records.records(
        probe.decode_file(ps3_zif, "ps3"), flag), ps3_zif_map)
    paired = _pair(xbox_rows, ps3_rows)
    paired_ordinals = {row["ordinal"] for row in paired}
    return {
        "xbox_zif": str(xbox_zif),
        "ps3_zif": str(ps3_zif),
        "xbox_zig_bytes": len(probe.decode_file(xbox_zig, "xbox")),
        "ps3_zig_bytes": len(probe.decode_file(ps3_zig, "ps3")),
        "flag": f"0x{flag:08x}",
        "shared_fore_header": {
            "version": xbox_zif_map["version"] == ps3_zif_map["version"],
            "content_hash": xbox_zif_map["content_hash"] == ps3_zif_map["content_hash"],
            "section_count": xbox_zif_map["section_count"] == ps3_zif_map["section_count"],
        },
        "descriptor_counts": {"xbox": len(xbox_rows), "ps3": len(ps3_rows)},
        "paired_records": paired,
        "unpaired_xbox_records": [row for row in xbox_rows if row["ordinal"] not in paired_ordinals],
        "unpaired_ps3_records": [row for row in ps3_rows if row["ordinal"] not in paired_ordinals],
        "conversion_policy": {
            "keep_xbox_zif_section_layout": True,
            "translate_payload_bytes": True,
            "rebase_platform_pointers_only_after_target_decode": True,
            "raw_byte_copy_safe": False,
        },
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--xbox-zif", type=Path, required=True)
    parser.add_argument("--ps3-zif", type=Path, required=True)
    parser.add_argument("--xbox-zig", type=Path, required=True)
    parser.add_argument("--ps3-zig", type=Path, required=True)
    parser.add_argument("--flag", type=lambda value: int(value, 0), default=0xC0026086)
    args = parser.parse_args()
    print(json.dumps(build_plan(args.xbox_zif, args.ps3_zif, args.xbox_zig, args.ps3_zig, args.flag),
                     ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
