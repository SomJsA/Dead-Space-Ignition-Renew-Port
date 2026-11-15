"""Stage a PS3 ZIG stream for an Xbox-facing resource experiment.

This performs only the lossless outer conversion demonstrated by the hybrid
A/B test: decode the PS3 64 KiB chunk stream, prepend the Xbox payload-size
word, and zlib-compress the result.  It deliberately does not replace a ZIF
index or claim that GPU payload semantics are converted.
"""
from __future__ import annotations

import argparse
import importlib.util
import struct
import zlib
from pathlib import Path


def decode_ps3(path: Path) -> bytes:
    probe_path = Path(__file__).with_name("fore_asset_probe.py")
    spec = importlib.util.spec_from_file_location("fore_asset_probe", probe_path)
    if spec is None or spec.loader is None:
        raise RuntimeError("cannot load fore_asset_probe")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module.decode_file(path, "ps3")


def rewrap(source: Path, destination: Path) -> dict:
    decoded = decode_ps3(source)
    packed = zlib.compress(struct.pack(">I", len(decoded)) + decoded, 9)
    check = zlib.decompress(packed)
    if check[:4] != struct.pack(">I", len(decoded)) or check[4:] != decoded:
        raise ValueError("Xbox wrapper round-trip changed the PS3 payload")
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_bytes(packed)
    return {
        "source": str(source),
        "destination": str(destination),
        "decoded_bytes": len(decoded),
        "wrapped_bytes": len(packed),
        "decoded_bytes_preserved": True,
        "zif_conversion_performed": False,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    import json

    print(json.dumps(rewrap(args.source, args.destination), indent=2))


if __name__ == "__main__":
    main()
