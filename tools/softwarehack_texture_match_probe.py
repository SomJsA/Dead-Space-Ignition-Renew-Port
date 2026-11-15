"""Match Software Hack texture records across Xbox 360 and PS3.

The FORE section ordinals are shared, but the GPU page offsets and block
formats are platform-specific.  This probe decodes only the texture records
and compares small RGB fingerprints; it never writes a source asset.
"""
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


PROBE = _load("fore_asset_probe")
SECTIONS = _load("fore_section_map")
CODEC = _load("texture_block_transcode_probe")
XENOS = _load("xenos_block_export")

PS3_FORMATS = {0x86: "dxt1", 0x87: "dxt3", 0x88: "dxt5"}


def _dims(packed: int) -> tuple[int, int] | None:
    width, height = packed >> 16, packed & 0xFFFF
    if (width < 4 or height < 4 or width > 4096 or height > 4096 or
            width % 4 or height % 4):
        return None
    return width, height


def _records(payload: bytes, starts: list[int], sizes: list[int], platform: str,
             payload_size: int) -> list[dict]:
    records = []
    for ordinal, (start, size) in enumerate(zip(starts, sizes)):
        end = start + size
        if platform == "xbox":
            for at in range(start, end - 59, 4):
                words = struct.unpack_from(">15I", payload, at)
                if words[3] != 0xFFFF0000:
                    continue
                offset = words[11]
                if offset < 0x40000 or offset >= payload_size or offset % 0x80:
                    continue
                records.append({
                    "section": ordinal,
                    "offset": offset,
                    "format_code": words[5] >> 24,
                    "record_offset": at - start,
                })
                break
        else:
            for at in range(start, end - 31, 4):
                words = struct.unpack_from(">8I", payload, at)
                format_code = words[5] >> 24
                dims = _dims(words[7])
                offset = words[3]
                if (words[0] != 0x00010000 or format_code not in PS3_FORMATS or
                        dims is None or offset < 0x40000 or offset >= payload_size):
                    continue
                records.append({
                    "section": ordinal,
                    "offset": offset,
                    "format_code": format_code,
                    "format": PS3_FORMATS[format_code],
                    "width": dims[0],
                    "height": dims[1],
                    "record_offset": at - start,
                })
                # A section normally has one page; section 214 may contain
                # several, and each is useful to the cross-section matcher.
    return records


def _decode_xbox(payload: bytes, offset: int, width: int, height: int) -> bytes:
    if width % 4 or height % 4:
        raise ValueError("Xbox dimensions must be block aligned")
    block_width, block_height = width // 4, height // 4
    output = bytearray(width * height * 4)
    for by in range(block_height):
        base = XENOS._row(by, block_width, 4)
        for bx in range(block_width):
            source = offset + (XENOS._column(bx, by, 4, base) >> 4) * 16
            block = payload[source:source + 16]
            if len(block) != 16:
                raise ValueError("Xbox Xenos page exceeds payload")
            pixels = XENOS._decode_dxt23(XENOS._swap32(block))
            for py in range(4):
                for px in range(4):
                    at = ((by * 4 + py) * width + bx * 4 + px) * 4
                    output[at:at + 4] = bytes(pixels[py * 4 + px])
    return bytes(output)


def _feature(rgba: bytes, width: int, height: int):
    from PIL import Image
    return Image.frombytes("RGBA", (width, height), rgba).convert("RGB").resize(
        (32, 32), Image.Resampling.BILINEAR)


def _distance(left, right) -> float:
    import numpy as np
    a = np.asarray(left, dtype=np.float32)
    b = np.asarray(right, dtype=np.float32)
    return float(np.mean((a - b) ** 2) ** 0.5)


def probe(xbox_zif: Path, xbox_zig: Path, ps3_zif: Path, ps3_zig: Path,
          first_section: int, last_section: int) -> dict:
    xbox_index = PROBE.decode_file(xbox_zif, "xbox")
    ps3_index = PROBE.decode_file(ps3_zif, "ps3")
    xbox_payload = PROBE.decode_file(xbox_zig, "xbox")
    ps3_payload = PROBE.decode_file(ps3_zig, "ps3")
    xbox_map = SECTIONS.section_map(xbox_zif, "xbox")
    ps3_map = SECTIONS.section_map(ps3_zif, "ps3")
    first_section = max(first_section, 0)
    last_section = min(last_section, min(xbox_map["section_count"],
                                         ps3_map["section_count"]) - 1)
    xbox_records = [record for record in _records(
        xbox_index, xbox_map["section_starts"], xbox_map["section_sizes"],
        "xbox", len(xbox_payload)) if first_section <= record["section"] <= last_section]
    ps3_records = [record for record in _records(
        ps3_index, ps3_map["section_starts"], ps3_map["section_sizes"],
        "ps3", len(ps3_payload)) if first_section <= record["section"] <= last_section]

    ps3_features = []
    for record in ps3_records:
        decoder = getattr(CODEC, "decode_ps3_" + record["format"])
        try:
            rgba = decoder(ps3_payload, record["offset"], record["width"], record["height"])
            record = dict(record)
            record["feature"] = _feature(rgba, record["width"], record["height"])
            ps3_features.append(record)
        except (ValueError, IndexError, struct.error):
            continue

    xbox_cache: dict[tuple[int, int, int], object] = {}
    matches = []
    dimensions = sorted({(r["width"], r["height"]) for r in ps3_features})
    for xbox in xbox_records:
        candidates = []
        for width, height in dimensions:
            key = (xbox["offset"], width, height)
            try:
                if key not in xbox_cache:
                    rgba = _decode_xbox(xbox_payload, xbox["offset"], width, height)
                    xbox_cache[key] = _feature(rgba, width, height)
                xfeature = xbox_cache[key]
            except (ValueError, IndexError, struct.error):
                continue
            for ps3 in ps3_features:
                if (ps3["width"], ps3["height"]) != (width, height):
                    continue
                candidates.append((
                    _distance(xfeature, ps3["feature"]), ps3, width, height))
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
        "family": "SoftwareHack",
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
    parser.add_argument("--first-section", type=int, default=111)
    parser.add_argument("--last-section", type=int, default=214)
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
