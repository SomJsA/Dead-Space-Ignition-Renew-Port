"""Validate descriptor-only FORE relocation on an isolated memory copy.

This is deliberately not an asset writer.  It patches a decoded PS3 payload
in memory using the proven relocation plan, verifies every paired field against
the Xbox target, and emits only a JSON report.  Section layout and GPU payload
bytes are left untouched, so the result is not promoted to a game resource.
"""
from __future__ import annotations

import argparse
import hashlib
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


def rebuild_probe(xbox_zif: Path, ps3_zif: Path) -> dict:
    probe = _load("fore_asset_probe")
    relocation = _load("fore_pointer_relocation")
    plan = relocation.plan(xbox_zif, ps3_zif)
    if not plan["write_allowed"]:
        raise ValueError("relocation plan contains unresolved fields")
    ps3_payload = bytearray(probe.decode_file(ps3_zif, "ps3"))
    original_hash = hashlib.sha256(ps3_payload).hexdigest()
    patches = 0
    for record in plan["records"]:
        ps3_offset = next(
            pair["ps3"]["zif_offset"]
            for pair in _load("fore_stable_records").plan(xbox_zif, ps3_zif)["pairs"]
            if pair["section_ordinal"] == record["section_ordinal"]
            and pair["stable_hash"] == record["stable_hash"]
            and pair["occurrence"] == record["occurrence"]
        )
        for field in record["fields"]:
            if field["kind"] != "anchor_relative":
                continue
            value = int(field["rebased_xbox_value"], 16)
            offset = ps3_offset + (field["raw_word_index"] * 4)
            if offset + 4 > len(ps3_payload):
                raise ValueError(f"relocation offset outside payload: 0x{offset:x}")
            struct.pack_into(">I", ps3_payload, offset, value)
            patches += 1

    # Verify all patched/equal fields against the corresponding Xbox record.
    stable = _load("fore_stable_records")
    pairs = stable.plan(xbox_zif, ps3_zif)["pairs"]
    verified = 0
    for pair in pairs:
        ps3_offset = pair["ps3"]["zif_offset"]
        xbox_words = pair["xbox"]["raw_words_2_to_7"]
        for index, xbox_word in enumerate(xbox_words):
            actual = struct.unpack_from(">I", ps3_payload, ps3_offset + 8 + index * 4)[0]
            if actual != int(xbox_word, 16):
                raise ValueError(
                    f"field mismatch section={pair['section_ordinal']} hash={pair['stable_hash']} "
                    f"word={index + 2}: got 0x{actual:08x}, expected {xbox_word}"
                )
            verified += 1
    return {
        "xbox_zif": str(xbox_zif),
        "ps3_zif": str(ps3_zif),
        "paired_records": len(pairs),
        "anchor_relative_patches": patches,
        "fields_verified": verified,
        "original_ps3_payload_sha256": original_hash,
        "synthetic_patched_payload_sha256": hashlib.sha256(ps3_payload).hexdigest(),
        "source_written": False,
        "game_asset_promoted": False,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--xbox-zif", type=Path, required=True)
    parser.add_argument("--ps3-zif", type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(rebuild_probe(args.xbox_zif, args.ps3_zif), ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
