"""Emit a field-level relocation plan for paired FFFF records.

This is still read-only.  A future PS3-to-Xbox ZIF writer can apply the
``anchor_relative`` rule as ``xbox_anchor + (ps3_value - ps3_anchor)`` and
copy only fields proven equal.  Unresolved fields are reported and must block
an asset write until their grammar is understood.
"""
from __future__ import annotations

import argparse
import importlib.util
import json
from collections import Counter
from pathlib import Path


def _load(name: str):
    path = Path(__file__).with_name(name + ".py")
    spec = importlib.util.spec_from_file_location(name, path)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"cannot load {path}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def plan(xbox_zif: Path, ps3_zif: Path) -> dict:
    stable = _load("fore_stable_records")
    sections = _load("fore_section_map")
    paired = stable.plan(xbox_zif, ps3_zif)
    xbox_section = sections.section_map(xbox_zif, "xbox")
    ps3_section = sections.section_map(ps3_zif, "ps3")
    xbox_anchor = xbox_section["anchor"]
    ps3_anchor = ps3_section["anchor"]
    field_summary: dict[str, Counter] = {str(i): Counter() for i in range(6)}
    rows = []
    for pair in paired["pairs"]:
        fields = []
        for index, (xbox_word, ps3_word) in enumerate(zip(
                pair["xbox"]["raw_words_2_to_7"], pair["ps3"]["raw_words_2_to_7"])):
            xbox_value = int(xbox_word, 16)
            ps3_value = int(ps3_word, 16)
            if xbox_value == ps3_value:
                kind = "equal"
                target = xbox_value
            elif xbox_value >= xbox_anchor and ps3_value >= ps3_anchor and \
                    xbox_value - xbox_anchor == ps3_value - ps3_anchor:
                kind = "anchor_relative"
                target = xbox_anchor + (ps3_value - ps3_anchor)
            else:
                kind = "unresolved"
                target = None
            field_summary[str(index)][kind] += 1
            fields.append({
                "raw_word_index": index + 2,
                "kind": kind,
                "xbox_value": xbox_word,
                "ps3_value": ps3_word,
                "rebased_xbox_value": f"0x{target:08x}" if target is not None else None,
            })
        rows.append({
            "section_ordinal": pair["section_ordinal"],
            "stable_hash": pair["stable_hash"],
            "occurrence": pair["occurrence"],
            "fields": fields,
        })
    return {
        "xbox_zif": str(xbox_zif),
        "ps3_zif": str(ps3_zif),
        "xbox_anchor": f"0x{xbox_anchor:08x}",
        "ps3_anchor": f"0x{ps3_anchor:08x}",
        "paired_records": len(rows),
        "field_summary": {key: dict(value) for key, value in field_summary.items()},
        "unresolved_field_count": sum(value["unresolved"] for value in field_summary.values()),
        "records": rows,
        "write_allowed": all(value["unresolved"] == 0 for value in field_summary.values()),
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--xbox-zif", type=Path, required=True)
    parser.add_argument("--ps3-zif", type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(plan(args.xbox_zif, args.ps3_zif), ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
