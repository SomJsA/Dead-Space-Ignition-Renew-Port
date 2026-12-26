"""Check the B4 source kit and optionally the matching program ZIP and APK."""
import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import re
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent


def sha(stream):
    result = hashlib.sha256()
    for block in iter(lambda: stream.read(1024 * 1024), b""):
        result.update(block)
    return result.hexdigest()


def require(valid, message):
    if not valid:
        raise SystemExit(message)


def inventory(name):
    records = {}
    for line in (ROOT / name).read_text(encoding="utf-8").splitlines():
        value, path = line.split("  ", 1)
        relative = PurePosixPath(path)
        require(re.fullmatch(r"[0-9a-f]{64}", value) and relative.as_posix() == path
                and not relative.is_absolute() and ".." not in relative.parts
                and "\\" not in path and ":" not in path and path not in records, f"Bad row: {path}")
        records[path] = value
    return records


def verify_sources():
    sources = inventory("sources.sha256")
    files = {p.relative_to(ROOT).as_posix() for p in ROOT.rglob("*") if p.is_file()}
    require(files == set(sources) | {"sources.sha256"}, "Source tree differs from inventory")
    for name, expected in sources.items():
        file = ROOT / name
        require(file.resolve().is_relative_to(ROOT), f"External source: {name}")
        with file.open("rb") as stream:
            require(sha(stream) == expected, f"Source mismatch: {name}")
    print(f"Sources OK: {len(sources)} files")


def verify_package(folder, record, inventory_name, rooted):
    package = folder / record["file"]
    with package.open("rb") as stream:
        require(sha(stream) == record["sha256"] and package.stat().st_size == record["bytes"],
                f"Package mismatch: {package.name}")
    expected = inventory(inventory_name)
    prefix = package.stem + "/" if rooted else ""
    with ZipFile(package) as archive:
        entries = [x for x in archive.infolist() if not x.is_dir()]
        require(len(entries) == len(expected) and
                {x.filename for x in entries} == {prefix + name for name in expected},
                f"Entry list mismatch: {package.name}")
        for entry in entries:
            with archive.open(entry) as stream:
                require(sha(stream) == expected[entry.filename[len(prefix):]],
                        f"Entry mismatch: {entry.filename}")
    print(f"{package.name} OK: {len(entries)} entries")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--packages", type=Path, help="Directory containing the B4 ZIP and APK")
    args = parser.parse_args()
    verify_sources()
    if args.packages:
        release = json.loads((ROOT / "B4.json").read_text(encoding="utf-8"))
        verify_package(args.packages, release["packages"]["Windows"], "program.sha256", True)
        verify_package(args.packages, release["packages"]["Android"], "android.sha256", False)


if __name__ == "__main__":
    main()
