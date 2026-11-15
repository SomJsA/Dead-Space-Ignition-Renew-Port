"""Compare paired FORE resource descriptors without touching original assets.

This is intentionally a descriptor probe, not a converter.  Hardware Crack
contains two descriptors with the stable Xenos flag ``0xC0026086`` on both
platforms.  Their base/mip byte counts match while their zif-local pointers
relocate, which gives the converter a safe first pairing rule.
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import struct
from pathlib import Path


def _codec():
    path = Path(__file__).with_name("fore_asset_probe.py")
    spec = importlib.util.spec_from_file_location("fore_asset_probe", path)
    if spec is None or spec.loader is None:
        raise RuntimeError("cannot load fore_asset_probe")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def records(payload: bytes, flag: int) -> list[dict]:
    result = []
    for at in range(0, len(payload) - 56, 4):
        if struct.unpack_from(">I", payload, at)[0] != flag:
            continue
        values = [struct.unpack_from(">I", payload, at + i)[0] for i in range(0, 60, 4)]
        pointer_candidates = []
        pointer_targets = []
        for index in (11, 12, 13, 14):
            pointer = values[index]
            if pointer < 0x100 or pointer >= len(payload):
                continue
            if pointer % 4 == 0 and pointer + 64 <= len(payload):
                pointer_targets.append(
                    {
                        "word_index": index,
                        "pointer": f"0x{pointer:08x}",
                        "words": [
                            f"0x{struct.unpack_from('>I', payload, pointer + i)[0]:08x}"
                            for i in range(0, 64, 4)
                        ],
                    }
                )
            end = payload.find(b"\0", pointer, min(len(payload), pointer + 256))
            if end == -1:
                continue
            sample = payload[pointer:end]
            if len(sample) >= 2 and all(9 <= byte < 127 for byte in sample):
                pointer_candidates.append(
                    {
                        "word_index": index,
                        "pointer": f"0x{pointer:08x}",
                        "ascii": sample.decode("ascii", "replace"),
                    }
                )
        result.append(
            {
                "zif_offset": at,
                "format_word": f"0x{values[0]:08x}",
                "base_bytes": values[1],
                "mip_bytes": values[2],
                "raw_words_11_to_14": [f"0x{values[i]:08x}" for i in range(11, 15)],
                "pointer_candidates": pointer_candidates,
                "aligned_pointer_targets": pointer_targets,
            }
        )
    return result


def inspect(path: Path, platform: str, flag: int) -> dict:
    codec = _codec()
    payload = codec.decode_file(path, platform)
    return {
        "path": str(path),
        "platform": platform,
        "payload_bytes": len(payload),
        "flag": f"0x{flag:08x}",
        "records": records(payload, flag),
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("platform", choices=("xbox", "ps3"))
    parser.add_argument("path", type=Path)
    parser.add_argument("--flag", type=lambda value: int(value, 0), default=0xC0026086)
    args = parser.parse_args()
    print(json.dumps(inspect(args.path, args.platform, args.flag), indent=2))


if __name__ == "__main__":
    main()
