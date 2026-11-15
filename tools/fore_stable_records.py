"""Pair the stable-hash ``0xFFFF0000`` records by FORE section ordinal."""
from __future__ import annotations

import argparse
import importlib.util
import json
import struct
from collections import defaultdict
from pathlib import Path


def _load(name: str):
    path = Path(__file__).with_name(name + ".py")
    spec = importlib.util.spec_from_file_location(name, path)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"cannot load {path}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def _collect(payload: bytes, section: dict) -> list[dict]:
    occurrence = defaultdict(int)
    rows = []
    starts = section["section_starts"]
    for section_ordinal, (start, size) in enumerate(zip(starts, section["section_sizes"])):
        end = start + size
        for offset in range(start, end - 7, 4):
            if struct.unpack_from(">I", payload, offset)[0] != 0xFFFF0000:
                continue
            stable_hash = struct.unpack_from(">I", payload, offset + 4)[0]
            key = (section_ordinal, stable_hash)
            index = occurrence[key]
            occurrence[key] += 1
            rows.append({
                "section_ordinal": section_ordinal,
                "stable_hash": f"0x{stable_hash:08x}",
                "occurrence": index,
                "zif_offset": offset,
                "raw_words_2_to_7": [
                    f"0x{struct.unpack_from('>I', payload, offset + i)[0]:08x}"
                    for i in range(8, 32, 4)
                ],
            })
    return rows


def plan(xbox_zif: Path, ps3_zif: Path) -> dict:
    probe = _load("fore_asset_probe")
    sections = _load("fore_section_map")
    xbox_payload = probe.decode_file(xbox_zif, "xbox")
    ps3_payload = probe.decode_file(ps3_zif, "ps3")
    xbox_section = sections.section_map(xbox_zif, "xbox")
    ps3_section = sections.section_map(ps3_zif, "ps3")
    xbox_rows = _collect(xbox_payload, xbox_section)
    ps3_rows = _collect(ps3_payload, ps3_section)
    keyed_xbox = {(r["section_ordinal"], r["stable_hash"], r["occurrence"]): r for r in xbox_rows}
    keyed_ps3 = {(r["section_ordinal"], r["stable_hash"], r["occurrence"]): r for r in ps3_rows}
    pairs = []
    for key in sorted(keyed_xbox.keys() & keyed_ps3.keys()):
        x = keyed_xbox[key]
        p = keyed_ps3[key]
        pairs.append({
            "section_ordinal": key[0],
            "stable_hash": key[1],
            "occurrence": key[2],
            "xbox": {"zif_offset": x["zif_offset"], "raw_words_2_to_7": x["raw_words_2_to_7"]},
            "ps3": {"zif_offset": p["zif_offset"], "raw_words_2_to_7": p["raw_words_2_to_7"]},
        })
    return {
        "xbox_zif": str(xbox_zif),
        "ps3_zif": str(ps3_zif),
        "section_count": xbox_section["section_count"],
        "xbox_records": len(xbox_rows),
        "ps3_records": len(ps3_rows),
        "paired_by_section_hash_occurrence": len(pairs),
        "pairs": pairs,
        "policy": "stable hash and section ordinal are pairing evidence; raw pointer/offset words remain platform-local",
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--xbox-zif", type=Path, required=True)
    parser.add_argument("--ps3-zif", type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(plan(args.xbox_zif, args.ps3_zif), ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
