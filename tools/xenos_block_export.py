"""Export one Xenos tiled DXT2/3 block from a decoded Xbox ``.zig``.

This is an inspection tool for the payload-pointer work.  It implements the
same Xenos 2D block address function used by the runtime, applies the title's
8-in-32 endian mode, and decodes the result to a small PNG.  It never changes
an asset and intentionally does not pretend to decode the PS3 stream.
"""
from __future__ import annotations

import argparse
import importlib.util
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


def _row(y: int, width_blocks: int, log2_bpp: int) -> int:
    macro = ((y // 32) * (width_blocks // 32)) << (log2_bpp + 7)
    micro = ((y & 6) << 2) << log2_bpp
    return (macro + ((micro & ~0xF) << 1) + (micro & 0xF) +
            ((y & 8) << (3 + log2_bpp)) + ((y & 1) << 4))


def _column(x: int, y: int, log2_bpp: int, base: int) -> int:
    macro = (x // 32) << (log2_bpp + 7)
    micro = (x & 7) << log2_bpp
    offset = base + macro + ((micro & ~0xF) << 1) + (micro & 0xF)
    return (((offset & ~0x1FF) << 3) + ((offset & 0x1C0) << 2) +
            (offset & 0x3F) + ((y & 16) << 7) +
            (((((y & 8) >> 2) + (x >> 3)) & 3) << 6))


def _swap32(block: bytes) -> bytes:
    return b"".join(block[i:i + 4][::-1] for i in range(0, len(block), 4))


def _decode_dxt23(block: bytes) -> list[tuple[int, int, int, int]]:
    alpha = block[:8]
    color0, color1 = struct.unpack_from("<HH", block, 8)
    indices = struct.unpack_from("<I", block, 12)[0]

    def rgb565(value: int) -> tuple[int, int, int]:
        return ((value >> 11 & 31) * 255 // 31,
                (value >> 5 & 63) * 255 // 63,
                (value & 31) * 255 // 31)

    c0, c1 = rgb565(color0), rgb565(color1)
    palette = [c0, c1,
               tuple((2 * c0[i] + c1[i]) // 3 for i in range(3)),
               tuple((c0[i] + 2 * c1[i]) // 3 for i in range(3))]
    pixels = []
    for index in range(16):
        alpha_nibble = (alpha[index // 2] >> (4 * (index & 1))) & 0xF
        color = palette[(indices >> (2 * index)) & 3]
        pixels.append((*color, alpha_nibble * 17))
    return pixels


def export(path: Path, platform: str, offset: int, width: int, height: int,
           output: Path) -> dict:
    codec = _codec()
    payload = codec.decode_file(path, platform)
    if platform != "xbox":
        raise ValueError("Xenos block export expects the Xbox outer payload")
    if width % 4 or height % 4 or width <= 0 or height <= 0:
        raise ValueError("width and height must be positive multiples of 4")
    block_width = width // 4
    block_height = height // 4
    block_bytes = 16
    output_bytes = bytearray(width * height * 4)
    for y in range(block_height):
        base = _row(y, block_width, 4)
        for x in range(block_width):
            source = offset + (_column(x, y, 4, base) >> 4) * block_bytes
            block = payload[source:source + block_bytes]
            if len(block) != block_bytes:
                raise ValueError(f"block at 0x{source:x} exceeds payload")
            pixels = _decode_dxt23(_swap32(block))
            for py in range(4):
                for px in range(4):
                    destination = (((y * 4 + py) * width + x * 4 + px) * 4)
                    output_bytes[destination:destination + 4] = bytes(
                        pixels[py * 4 + px])
    try:
        from PIL import Image
    except ImportError as exc:
        raise RuntimeError("Pillow is required for PNG export") from exc
    output.parent.mkdir(parents=True, exist_ok=True)
    Image.frombytes("RGBA", (width, height), bytes(output_bytes)).save(output)
    return {
        "source": str(path),
        "platform": platform,
        "payload_bytes": len(payload),
        "offset": f"0x{offset:08x}",
        "width": width,
        "height": height,
        "format": "k_DXT2_3",
        "xenos_endian": "k8in32",
        "output": str(output),
        "source_written": False,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--zig", type=Path, required=True)
    parser.add_argument("--offset", type=lambda value: int(value, 0), required=True)
    parser.add_argument("--width", type=int, required=True)
    parser.add_argument("--height", type=int, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    print(__import__("json").dumps(export(args.zig, "xbox", args.offset,
                                           args.width, args.height, args.output),
                                  ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
