"""Match Hardware Crack Xbox/PS3 texture pages by decoded image content."""
from __future__ import annotations

import argparse
import importlib.util
import json
import struct
from pathlib import Path


def _load(path: Path, name: str):
    spec = importlib.util.spec_from_file_location(name, path)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"cannot load {path}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


ROOT = Path(__file__).parent
PROBE = _load(ROOT / "fore_asset_probe.py", "fore_asset_probe")
SECTIONS = _load(ROOT / "fore_section_map.py", "fore_section_map")
TRANSCODE = _load(ROOT / "texture_block_transcode_probe.py", "texture_block_transcode_probe")
XENOS = _load(ROOT / "xenos_block_export.py", "xenos_block_export")


def _dimensions(payload: bytes, start: int, size: int) -> int | None:
    for at in range(start, min(start + size, start + 128), 4):
        value = struct.unpack_from(">I", payload, at)[0]
        high, low = value >> 16, value & 0xFFFF
        if high == low and high in (0x100, 0x200, 0x400, 0x800):
            return high
    return None


def _offsets(payload: bytes, start: int, size: int, zig_size: int) -> list[int]:
    result = []
    end = start + size
    for at in range(start, end, 4):
        value = struct.unpack_from(">I", payload, at)[0]
        if value >= 0x400000 and value < zig_size and value % 0x80 == 0:
            result.append(value)
    return sorted(set(result))


def _decode_xbox(payload: bytes, offset: int, width: int) -> bytes:
    block_width = width // 4
    output = bytearray(width * width * 4)
    for by in range(block_width):
        base = XENOS._row(by, block_width, 4)
        for bx in range(block_width):
            source = offset + (XENOS._column(bx, by, 4, base) >> 4) * 16
            block = payload[source:source + 16]
            if len(block) != 16:
                raise ValueError("Xbox block exceeds payload")
            block = XENOS._swap32(block)
            pixels = XENOS._decode_dxt23(block)
            for py in range(4):
                for px in range(4):
                    at = ((by * 4 + py) * width + bx * 4 + px) * 4
                    output[at:at + 4] = bytes(pixels[py * 4 + px])
    return bytes(output)


def _feature(rgba: bytes, width: int) -> object:
    from PIL import Image
    return Image.frombytes("RGBA", (width, width), rgba).convert("RGB").resize(
        (32, 32), Image.Resampling.BILINEAR)


def _distance(left: object, right: object) -> float:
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
    xbox_pages = []
    ps3_pages = []
    for ordinal in range(first_section, last_section + 1):
        xd, pd = _dimensions(xbox_index, xbox_map["section_starts"][ordinal],
                             xbox_map["section_sizes"][ordinal]), _dimensions(
                                 ps3_index, ps3_map["section_starts"][ordinal],
                                 ps3_map["section_sizes"][ordinal])
        width = pd or xd
        if width is None:
            continue
        for offset in _offsets(xbox_index, xbox_map["section_starts"][ordinal],
                               xbox_map["section_sizes"][ordinal], len(xbox_payload)):
            try:
                rgba = _decode_xbox(xbox_payload, offset, width)
                xbox_pages.append({"section": ordinal, "offset": offset,
                                   "width": width, "feature": _feature(rgba, width)})
            except (ValueError, IndexError):
                pass
        for offset in _offsets(ps3_index, ps3_map["section_starts"][ordinal],
                               ps3_map["section_sizes"][ordinal], len(ps3_payload)):
            try:
                rgba = TRANSCODE.decode_ps3_dxt5(ps3_payload, offset, width, width)
                ps3_pages.append({"section": ordinal, "offset": offset,
                                  "width": width, "feature": _feature(rgba, width)})
            except (ValueError, IndexError):
                pass
    matches = []
    for xbox in xbox_pages:
        candidates = [page for page in ps3_pages if page["width"] == xbox["width"]]
        if not candidates:
            continue
        best = min(candidates, key=lambda page: _distance(xbox["feature"], page["feature"]))
        matches.append({
            "xbox_section": xbox["section"],
            "xbox_offset": f"0x{xbox['offset']:08x}",
            "ps3_section": best["section"],
            "ps3_offset": f"0x{best['offset']:08x}",
            "width": xbox["width"],
            "mean_rgb_distance": _distance(xbox["feature"], best["feature"]),
        })
    return {
        "xbox_zif": str(xbox_zif),
        "ps3_zif": str(ps3_zif),
        "sections": [first_section, last_section],
        "xbox_page_count": len(xbox_pages),
        "ps3_page_count": len(ps3_pages),
        "matches": matches,
        "source_written": False,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--xbox-zif", type=Path, required=True)
    parser.add_argument("--xbox-zig", type=Path, required=True)
    parser.add_argument("--ps3-zif", type=Path, required=True)
    parser.add_argument("--ps3-zig", type=Path, required=True)
    parser.add_argument("--first-section", type=int, default=78)
    parser.add_argument("--last-section", type=int, default=89)
    args = parser.parse_args()
    print(json.dumps(probe(args.xbox_zif, args.xbox_zig, args.ps3_zif, args.ps3_zig,
                           args.first_section, args.last_section),
                     ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
