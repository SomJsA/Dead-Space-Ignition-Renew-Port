"""Transcode one matched PS3 texture page into an Xbox Xenos page.

This is an isolated proof of the smallest useful conversion unit.  The
Hardware Crack pair currently exercised is PS3 DXT5 linear at ``0x645600``
and Xbox tiled DXT2/3 at ``0x89a000`` (512x512).  The tool writes only a new
Xbox-wrapped ``.zig``; it never edits either source asset or a game tree.
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import struct
import zlib
from pathlib import Path


def _load_codec():
    path = Path(__file__).with_name("fore_asset_probe.py")
    spec = importlib.util.spec_from_file_location("fore_asset_probe", path)
    if spec is None or spec.loader is None:
        raise RuntimeError("cannot load fore_asset_probe.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def _xenos_row(y: int, width_blocks: int, log2_bpp: int) -> int:
    macro = ((y // 32) * (width_blocks // 32)) << (log2_bpp + 7)
    micro = ((y & 6) << 2) << log2_bpp
    return (macro + ((micro & ~0xF) << 1) + (micro & 0xF) +
            ((y & 8) << (3 + log2_bpp)) + ((y & 1) << 4))


def _xenos_column(x: int, y: int, log2_bpp: int, base: int) -> int:
    macro = (x // 32) << (log2_bpp + 7)
    micro = (x & 7) << log2_bpp
    offset = base + macro + ((micro & ~0xF) << 1) + (micro & 0xF)
    return (((offset & ~0x1FF) << 3) + ((offset & 0x1C0) << 2) +
            (offset & 0x3F) + ((y & 16) << 7) +
            (((((y & 8) >> 2) + (x >> 3)) & 3) << 6))


def _rgb565(value: int) -> tuple[int, int, int]:
    return ((value >> 11 & 31) * 255 // 31,
            (value >> 5 & 63) * 255 // 63,
            (value & 31) * 255 // 31)


def _pack_rgb565(red: int, green: int, blue: int) -> int:
    return ((red * 31 // 255) << 11) | ((green * 63 // 255) << 5) | (blue * 31 // 255)


def decode_ps3_dxt5(payload: bytes, offset: int, width: int, height: int) -> bytes:
    block_width = width // 4
    block_height = height // 4
    output = bytearray(width * height * 4)
    for by in range(block_height):
        for bx in range(block_width):
            start = offset + (by * block_width + bx) * 16
            block = payload[start:start + 16]
            if len(block) != 16:
                raise ValueError("PS3 DXT5 block exceeds payload")
            alpha0, alpha1 = block[0], block[1]
            alpha_bits = int.from_bytes(block[2:8], "little")
            if alpha0 > alpha1:
                alphas = [alpha0, alpha1] + [
                    (6 * alpha0 + i * alpha1) // 7 for i in range(1, 7)]
            else:
                alphas = [alpha0, alpha1] + [
                    (4 * alpha0 + i * alpha1) // 5 for i in range(1, 5)] + [0, 255]
            color0, color1 = struct.unpack_from("<HH", block, 8)
            bits = struct.unpack_from("<I", block, 12)[0]
            c0, c1 = _rgb565(color0), _rgb565(color1)
            colors = [c0, c1,
                      tuple((2 * c0[i] + c1[i]) // 3 for i in range(3)),
                      tuple((c0[i] + 2 * c1[i]) // 3 for i in range(3))]
            for py in range(4):
                for px in range(4):
                    index = py * 4 + px
                    alpha = alphas[(alpha_bits >> (3 * index)) & 7]
                    red, green, blue = colors[(bits >> (2 * index)) & 3]
                    at = ((by * 4 + py) * width + bx * 4 + px) * 4
                    output[at:at + 4] = bytes((red, green, blue, alpha))
    return bytes(output)


def encode_xbox_bc2_tiled(rgba: bytes, width: int, height: int) -> bytes:
    block_width = width // 4
    block_height = height // 4
    output = bytearray(block_width * block_height * 16)
    for by in range(block_height):
        for bx in range(block_width):
            pixels = []
            for py in range(4):
                for px in range(4):
                    at = ((by * 4 + py) * width + bx * 4 + px) * 4
                    pixels.append(tuple(rgba[at:at + 4]))
            alpha = bytearray(8)
            for index, pixel in enumerate(pixels):
                alpha[index // 2] |= (pixel[3] * 15 // 255) << (4 * (index & 1))
            red = [pixel[0] for pixel in pixels]
            green = [pixel[1] for pixel in pixels]
            blue = [pixel[2] for pixel in pixels]
            color0 = _pack_rgb565(max(red), max(green), max(blue))
            color1 = _pack_rgb565(min(red), min(green), min(blue))
            c0, c1 = _rgb565(color0), _rgb565(color1)
            colors = [c0, c1,
                      tuple((2 * c0[i] + c1[i]) // 3 for i in range(3)),
                      tuple((c0[i] + 2 * c1[i]) // 3 for i in range(3))]
            bits = 0
            for index, pixel in enumerate(pixels):
                choice = min(range(4), key=lambda candidate: sum(
                    (colors[candidate][i] - pixel[i]) ** 2 for i in range(3)))
                bits |= choice << (2 * index)
            linear = bytes(alpha) + struct.pack("<HHI", color0, color1, bits)
            base = _xenos_row(by, block_width, 4)
            destination_block = _xenos_column(bx, by, 4, base) >> 4
            destination = destination_block * 16
            if destination + 16 > len(output):
                raise ValueError("Xenos tiled destination exceeds page")
            output[destination:destination + 16] = b"".join(
                linear[i:i + 4][::-1] for i in range(0, 16, 4))
    return bytes(output)


def transcode(xbox_zig: Path, ps3_zig: Path, xbox_offset: int, ps3_offset: int,
              width: int, height: int, output: Path) -> dict:
    codec = _load_codec()
    xbox_payload = bytearray(codec.decode_file(xbox_zig, "xbox"))
    ps3_payload = codec.decode_file(ps3_zig, "ps3")
    converted = encode_xbox_bc2_tiled(
        decode_ps3_dxt5(ps3_payload, ps3_offset, width, height), width, height)
    if xbox_offset < 0 or xbox_offset + len(converted) > len(xbox_payload):
        raise ValueError("Xbox destination page exceeds payload")
    xbox_payload[xbox_offset:xbox_offset + len(converted)] = converted
    wrapped = zlib.compress(struct.pack(">I", len(xbox_payload)) + xbox_payload, 9)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_bytes(wrapped)
    return {
        "xbox_zig": str(xbox_zig),
        "ps3_zig": str(ps3_zig),
        "xbox_offset": f"0x{xbox_offset:08x}",
        "ps3_offset": f"0x{ps3_offset:08x}",
        "width": width,
        "height": height,
        "format_in": "PS3 DXT5 linear",
        "format_out": "Xbox Xenos DXT2/3 tiled k8in32",
        "converted_bytes": len(converted),
        "output": str(output),
        "source_written": False,
        "game_asset_promoted": False,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--xbox-zig", type=Path, required=True)
    parser.add_argument("--ps3-zig", type=Path, required=True)
    parser.add_argument("--xbox-offset", type=lambda value: int(value, 0), required=True)
    parser.add_argument("--ps3-offset", type=lambda value: int(value, 0), required=True)
    parser.add_argument("--width", type=int, required=True)
    parser.add_argument("--height", type=int, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(transcode(args.xbox_zig, args.ps3_zig, args.xbox_offset,
                               args.ps3_offset, args.width, args.height, args.output),
                     ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
