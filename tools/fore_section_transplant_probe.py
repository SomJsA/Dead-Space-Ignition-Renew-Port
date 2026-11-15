"""Safely build an isolated Xbox-layout FORE ZIF candidate.

This tool transplants decoded PS3 sections into an Xbox section layout and
applies only an authorized pointer relocation plan. It writes one new Xbox
zlib-wrapped `.zif` at the requested destination; it never modifies either
source asset and refuses unresolved relocation fields. The matching `.zig`
payload still needs its own GPU/geometry conversion.
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import struct
import zlib
from pathlib import Path


def _load(name: str):
    path = Path(__file__).with_name(name + ".py")
    spec = importlib.util.spec_from_file_location(name, path)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"cannot load {path}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def transplant(xbox_zif: Path, ps3_zif: Path, destination: Path) -> dict:
    if destination.exists():
        raise FileExistsError(f"destination already exists: {destination}")
    xbox_zif = xbox_zif.resolve()
    ps3_zif = ps3_zif.resolve()
    destination = destination.resolve()
    for source in (xbox_zif, ps3_zif):
        if destination == source or source in destination.parents:
            raise ValueError("destination must be outside both source files")

    probe = _load("fore_asset_probe")
    sections = _load("fore_section_map")
    stable = _load("fore_stable_records")
    relocation = _load("fore_pointer_relocation")
    xbox_payload = probe.decode_file(xbox_zif, "xbox")
    ps3_payload = probe.decode_file(ps3_zif, "ps3")
    xbox_sections = sections.section_map(xbox_zif, "xbox")
    ps3_sections = sections.section_map(ps3_zif, "ps3")
    if xbox_sections["section_count"] != ps3_sections["section_count"]:
        raise ValueError("section counts differ")
    relocation_plan = relocation.plan(xbox_zif, ps3_zif)
    if not relocation_plan["write_allowed"]:
        raise ValueError("unresolved relocation fields prevent a candidate write")
    stable_plan = stable.plan(xbox_zif, ps3_zif)
    stable_pairs = {
        (pair["section_ordinal"], pair["stable_hash"], pair["occurrence"]): pair
        for pair in stable_plan["pairs"]
    }

    candidate = bytearray(xbox_payload)
    for index, (xbox_start, xbox_size, ps3_start, ps3_size) in enumerate(zip(
            xbox_sections["section_starts"], xbox_sections["section_sizes"],
            ps3_sections["section_starts"], ps3_sections["section_sizes"])):
        chunk = ps3_payload[ps3_start:ps3_start + min(ps3_size, xbox_size)]
        candidate[xbox_start:xbox_start + xbox_size] = chunk + b"\0" * (xbox_size - len(chunk))

    patches = 0
    for record in relocation_plan["records"]:
        key = (record["section_ordinal"], record["stable_hash"], record["occurrence"])
        pair = stable_pairs[key]
        ps3_offset = pair["ps3"]["zif_offset"]
        section = record["section_ordinal"]
        relative = ps3_offset - ps3_sections["section_starts"][section]
        destination_offset = xbox_sections["section_starts"][section] + relative
        for field in record["fields"]:
            if field["kind"] != "anchor_relative":
                continue
            target = int(field["rebased_xbox_value"], 16)
            struct.pack_into(">I", candidate, destination_offset + field["raw_word_index"] * 4, target)
            patches += 1

    verified = 0
    for pair in stable_plan["pairs"]:
        section = pair["section_ordinal"]
        relative = pair["ps3"]["zif_offset"] - ps3_sections["section_starts"][section]
        destination_offset = xbox_sections["section_starts"][section] + relative
        for index, word in enumerate(pair["xbox"]["raw_words_2_to_7"]):
            actual = struct.unpack_from(">I", candidate, destination_offset + 8 + index * 4)[0]
            if actual != int(word, 16):
                raise ValueError(f"descriptor verification failed at section {section}, word {index + 2}")
            verified += 1

    wrapped = zlib.compress(struct.pack(">I", len(candidate)) + candidate, 9)
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_bytes(wrapped)
    return {
        "xbox_zif": str(xbox_zif),
        "ps3_zif": str(ps3_zif),
        "destination": str(destination),
        "section_count": xbox_sections["section_count"],
        "paired_records": len(stable_plan["pairs"]),
        "anchor_relative_patches": patches,
        "fields_verified": verified,
        "wrapped_bytes": len(wrapped),
        "source_written": False,
        "game_asset_promoted": False,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--xbox-zif", type=Path, required=True)
    parser.add_argument("--ps3-zif", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(transplant(args.xbox_zif, args.ps3_zif, args.output), ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
