"""Count known FORE descriptor records per shared section ordinal."""
from __future__ import annotations

import argparse
import importlib.util
import json
import struct
from pathlib import Path


FLAGS = (0xC0026086, 0xFFFF0000)


def _modules():
    section_path = Path(__file__).with_name("fore_section_map.py")
    spec = importlib.util.spec_from_file_location("fore_section_map", section_path)
    if spec is None or spec.loader is None:
        raise RuntimeError("cannot load fore_section_map.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def count_records(payload: bytes, starts: list[int], sizes: list[int], flag: int) -> list[int]:
    result = []
    for start, size in zip(starts, sizes):
        segment = payload[start:start + size]
        result.append(sum(
            struct.unpack_from(">I", segment, offset)[0] == flag
            for offset in range(0, len(segment) - 3, 4)
        ))
    return result


def compare(xbox_path: Path, ps3_path: Path) -> dict:
    section = _modules()
    xbox = section.section_map(xbox_path, "xbox")
    ps3 = section.section_map(ps3_path, "ps3")
    codec = section._codec()
    xbox_payload = codec.decode_file(xbox_path, "xbox")
    ps3_payload = codec.decode_file(ps3_path, "ps3")
    if xbox["section_count"] != ps3["section_count"]:
        raise ValueError("section counts differ")

    flags = {}
    for flag in FLAGS:
        x_counts = count_records(xbox_payload, xbox["section_starts"], xbox["section_sizes"], flag)
        p_counts = count_records(ps3_payload, ps3["section_starts"], ps3["section_sizes"], flag)
        flags[f"0x{flag:08x}"] = {
            "xbox_total": sum(x_counts),
            "ps3_total": sum(p_counts),
            "ordinal_count_equal": x_counts == p_counts,
            "mismatched_ordinals": sum(x != p for x, p in zip(x_counts, p_counts)),
            "nonzero_sections": sum(x or p for x, p in zip(x_counts, p_counts)),
            "sections": [
                {"ordinal": i, "xbox_count": x, "ps3_count": p}
                for i, (x, p) in enumerate(zip(x_counts, p_counts))
                if x or p
            ],
        }
    return {
        "xbox": xbox_path.as_posix(),
        "ps3": ps3_path.as_posix(),
        "section_count": xbox["section_count"],
        "content_hash": xbox["content_hash"],
        "flags": flags,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--xbox", type=Path, required=True)
    parser.add_argument("--ps3", type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(compare(args.xbox, args.ps3), ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
