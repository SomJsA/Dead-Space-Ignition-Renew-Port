"""Stage an isolated Xbox/PS3 resource A/B tree.

The Xbox tree remains the index/record authority.  For each selected family,
only the PS3 ``.zig`` payload is decoded and rewrapped with the Xbox outer
zlib convention.  Files are hard-linked when possible so a staging tree does
not duplicate the multi-gigabyte game root.  The source trees are never
modified and an existing destination is rejected.
"""
from __future__ import annotations

import argparse
import hashlib
import importlib.util
import json
import os
import shutil
from pathlib import Path


FAMILIES = {
    "hardwarecrack": {
        "xbox": ("Resource", "HardwareCrack", "HardwareCrackSet"),
        "ps3": ("hardwarecrack", "HardwareCrackSet"),
    },
    "softwarehack": {
        "xbox": ("Resource", "SoftwareHack", "SoftwareHackSet"),
        "ps3": ("softwarehack", "SoftwareHackSet"),
    },
    "systemoverride": {
        "xbox": ("Resource", "SystemOverride", "SystemOverrideSet"),
        "ps3": ("systemoverride", "SystemOverrideSet"),
    },
}


def _rewrap_module():
    path = Path(__file__).with_name("rewrap_ps3_zig.py")
    spec = importlib.util.spec_from_file_location("rewrap_ps3_zig", path)
    if spec is None or spec.loader is None:
        raise RuntimeError("cannot load rewrap_ps3_zig.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def _child_casefold(parent: Path, name: str) -> Path:
    wanted = name.casefold()
    for child in parent.iterdir():
        if child.name.casefold() == wanted:
            return child
    raise FileNotFoundError(f"{name!r} not found under {parent}")


def _asset_pair(root: Path, platform: str, family: str) -> tuple[Path, Path]:
    parts = FAMILIES[family][platform]
    current = root
    for part in parts[:-1]:
        current = _child_casefold(current, part)
    stem = parts[-1]
    return _child_casefold(current, stem + ".zif"), _child_casefold(current, stem + ".zig")


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def _link_or_copy(source: Path, destination: Path) -> str:
    destination.parent.mkdir(parents=True, exist_ok=True)
    try:
        os.link(source, destination)
        return "hardlink"
    except OSError:
        shutil.copy2(source, destination)
        return "copy"


def _mirror_tree(source: Path, destination: Path) -> int:
    count = 0
    for current, dirs, files in os.walk(source):
        relative = Path(current).relative_to(source)
        target = destination / relative
        target.mkdir(parents=True, exist_ok=True)
        for filename in files:
            _link_or_copy(Path(current) / filename, target / filename)
            count += 1
    return count


def _detach_before_write(path: Path) -> None:
    """Replace a possible hard-link with a private inode before writing."""
    temporary = path.with_name(path.name + ".stage-copy")
    shutil.copy2(path, temporary)
    os.replace(temporary, path)


def stage(xbox_root: Path, ps3_root: Path, destination: Path,
          families: tuple[str, ...]) -> dict:
    xbox_root = xbox_root.resolve()
    ps3_root = ps3_root.resolve()
    destination = destination.resolve()
    if not xbox_root.is_dir() or not ps3_root.is_dir():
        raise FileNotFoundError("both source roots must be directories")
    if destination.exists():
        raise FileExistsError(f"destination already exists: {destination}")
    for source in (xbox_root, ps3_root):
        if destination == source or source in destination.parents:
            raise ValueError("destination must be outside both source trees")

    rewrap_module = _rewrap_module()
    destination.mkdir(parents=True)
    linked_files = _mirror_tree(xbox_root, destination)
    manifest = {
        "xbox_root": str(xbox_root),
        "ps3_root": str(ps3_root),
        "destination": str(destination),
        "linked_or_copied_xbox_files": linked_files,
        "families": {},
        "originals_modified": False,
    }
    try:
        for family in families:
            if family not in FAMILIES:
                raise ValueError(f"unknown family: {family}")
            xbox_zif, xbox_zig = _asset_pair(xbox_root, "xbox", family)
            ps3_zif, ps3_zig = _asset_pair(ps3_root, "ps3", family)
            staged_zif, staged_zig = _asset_pair(destination, "xbox", family)
            # The destination's .zif is the linked Xbox index.  Keep it
            # untouched and replace only its payload partner.
            if _sha256(staged_zif) != _sha256(xbox_zif):
                raise RuntimeError(f"Xbox ZIF changed while staging {family}")
            # The mirror normally uses hard-links. Detach the payload before
            # rewrap() writes it, otherwise the write would mutate the Xbox
            # source inode through the link.
            _detach_before_write(staged_zig)
            result = rewrap_module.rewrap(ps3_zig, staged_zig)
            manifest["families"][family] = {
                "xbox_zif": str(xbox_zif),
                "ps3_zig": str(ps3_zig),
                "staged_zif": str(staged_zif),
                "staged_zig": str(staged_zig),
                "xbox_zif_sha256": _sha256(xbox_zif),
                "ps3_zig_sha256": _sha256(ps3_zig),
                "staged_zig_sha256": _sha256(staged_zig),
                "rewrap": result,
            }
    except Exception:
        shutil.rmtree(destination)
        raise

    (destination / "hybrid_manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    return manifest


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--xbox-root", type=Path, required=True)
    parser.add_argument("--ps3-root", type=Path, required=True)
    parser.add_argument("--destination", type=Path, required=True)
    parser.add_argument(
        "--family",
        dest="families",
        action="append",
        choices=tuple(FAMILIES),
        help="repeat to select a subset; defaults to all three families",
    )
    args = parser.parse_args()
    families = tuple(args.families or FAMILIES)
    print(json.dumps(stage(args.xbox_root, args.ps3_root, args.destination, families),
                     ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
