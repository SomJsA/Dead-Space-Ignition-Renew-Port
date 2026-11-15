"""Match System Override Xbox pages with PS3 texture records.

System Override uses the same PS3 record layout as Software Hack, while its
Xbox record stores the companion ``.zig`` page offset in word 0 and the
``0xffff0000`` marker in word 7.  This keeps the decode and comparison logic
shared with the common texture boundary without treating a ZIF section as
portable bytes.
"""
from __future__ import annotations

import argparse
import json
import struct
from pathlib import Path

import softwarehack_texture_match_probe as common


def _xbox_records(payload: bytes, starts: list[int], sizes: list[int],
                  payload_size: int) -> list[dict]:
    records = []
    for ordinal, (start, size) in enumerate(zip(starts, sizes)):
        end = start + size
        for at in range(start, end - 59, 4):
            words = struct.unpack_from(">15I", payload, at)
            if words[7] != 0xFFFF0000:
                continue
            offset = words[0]
            if offset < 0x40000 or offset >= payload_size or offset % 0x80:
                continue
            records.append({
                "section": ordinal,
                "offset": offset,
                "format_code": words[9] >> 24,
                "record_offset": at - start,
            })
            break
    return records


def _ps3_records(payload: bytes, starts: list[int], sizes: list[int],
                 payload_size: int) -> list[dict]:
    records = []
    for ordinal, (start, size) in enumerate(zip(starts, sizes)):
        end = start + size
        for at in range(start, end - 31, 4):
            words = struct.unpack_from(">8I", payload, at)
            format_code = words[1] >> 24
            width, height = words[3] >> 16, words[3] & 0xFFFF
            if (words[4] != 0x00010000 or format_code not in common.PS3_FORMATS or
                    width < 4 or height < 4 or width > 4096 or height > 4096 or
                    width % 4 or height % 4 or words[0] < 0x40000 or
                    words[0] >= payload_size):
                continue
            records.append({
                "section": ordinal,
                "offset": words[0],
                "format_code": format_code,
                "format": common.PS3_FORMATS[format_code],
                "width": width,
                "height": height,
                "record_offset": at - start,
            })
            break
    return records


def probe(xbox_zif: Path, xbox_zig: Path, ps3_zif: Path, ps3_zig: Path,
          first_section: int, last_section: int) -> dict:
    xbox_index = common.PROBE.decode_file(xbox_zif, "xbox")
    ps3_index = common.PROBE.decode_file(ps3_zif, "ps3")
    xbox_payload = common.PROBE.decode_file(xbox_zig, "xbox")
    ps3_payload = common.PROBE.decode_file(ps3_zig, "ps3")
    xbox_map = common.SECTIONS.section_map(xbox_zif, "xbox")
    ps3_map = common.SECTIONS.section_map(ps3_zif, "ps3")
    first_section = max(first_section, 0)
    last_section = min(last_section, min(xbox_map["section_count"],
                                         ps3_map["section_count"]) - 1)
    xbox_records = [r for r in _xbox_records(
        xbox_index, xbox_map["section_starts"], xbox_map["section_sizes"],
        len(xbox_payload)) if first_section <= r["section"] <= last_section]
    ps3_records = [r for r in _ps3_records(
        ps3_index, ps3_map["section_starts"], ps3_map["section_sizes"],
        len(ps3_payload)) if first_section <= r["section"] <= last_section]
    ps3_features = []
    for record in ps3_records:
        decoder = getattr(common.CODEC, "decode_ps3_" + record["format"])
        try:
            rgba = decoder(ps3_payload, record["offset"], record["width"], record["height"])
            enriched = dict(record)
            enriched["feature"] = common._feature(rgba, record["width"], record["height"])
            ps3_features.append(enriched)
        except (ValueError, IndexError, struct.error):
            continue
    dimensions = sorted({(r["width"], r["height"]) for r in ps3_features})
    cache = {}
    matches = []
    for xbox in xbox_records:
        candidates = []
        for width, height in dimensions:
            key = (xbox["offset"], width, height)
            try:
                if key not in cache:
                    cache[key] = common._feature(
                        common._decode_xbox(xbox_payload, xbox["offset"], width, height),
                        width, height)
            except (ValueError, IndexError, struct.error):
                continue
            for ps3 in ps3_features:
                if (ps3["width"], ps3["height"]) == (width, height):
                    candidates.append((common._distance(cache[key], ps3["feature"]),
                                       ps3, width, height))
        if not candidates:
            continue
        distance, ps3, width, height = min(candidates, key=lambda item: item[0])
        matches.append({
            "xbox_section": xbox["section"],
            "xbox_offset": f"0x{xbox['offset']:08x}",
            "xbox_format_code": f"0x{xbox['format_code']:02x}",
            "ps3_section": ps3["section"],
            "ps3_offset": f"0x{ps3['offset']:08x}",
            "ps3_format": ps3["format"],
            "ps3_format_code": f"0x{ps3['format_code']:02x}",
            "width": width,
            "height": height,
            "mean_rgb_distance": distance,
            "same_section": xbox["section"] == ps3["section"],
        })
    matches.sort(key=lambda item: item["mean_rgb_distance"])
    return {
        "family": "SystemOverride",
        "sections": [first_section, last_section],
        "xbox_record_count": len(xbox_records),
        "ps3_decodable_record_count": len(ps3_features),
        "dimension_count": len(dimensions),
        "matches": matches,
        "low_distance_matches": [m for m in matches if m["mean_rgb_distance"] <= 8.0],
        "source_written": False,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--xbox-zif", type=Path, required=True)
    parser.add_argument("--xbox-zig", type=Path, required=True)
    parser.add_argument("--ps3-zif", type=Path, required=True)
    parser.add_argument("--ps3-zig", type=Path, required=True)
    parser.add_argument("--first-section", type=int, default=40)
    parser.add_argument("--last-section", type=int, default=68)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    report = probe(args.xbox_zif, args.xbox_zig, args.ps3_zif, args.ps3_zig,
                   args.first_section, args.last_section)
    encoded = json.dumps(report, ensure_ascii=False, indent=2)
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(encoded + "\n", encoding="utf-8")
    print(json.dumps({
        "family": report["family"],
        "xbox_record_count": report["xbox_record_count"],
        "ps3_decodable_record_count": report["ps3_decodable_record_count"],
        "dimension_count": report["dimension_count"],
        "low_distance_matches": report["low_distance_matches"],
        "output": str(args.output) if args.output else None,
    }, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
