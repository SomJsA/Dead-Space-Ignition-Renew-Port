# PS3 asset porting investigation: 2026-11-15

The second mini-game uses `Resource/SoftwareHack/SoftwareHackSet.zif` and `.zig`. The PS3 project contains matching names, but the decoded resources are different sizes from the Xbox 360 files. Hardware Crack and System Override show the same platform split, so this is a family-wide asset issue rather than a single broken file.

Two reversible tests were run against a hard-linked Xbox game root:

- Copying the PS3 Software Hack files directly produced a black loading screen.
- Decoding the PS3 files and putting them behind the Xbox zlib outer wrapper reached the title loader, then crashed with a guest access violation at `0x27ED1516`.

The PS3 files are therefore useful source material, but they need a real converter for the `FORE` records and platform GPU payloads. Replacing the files or only changing compression is unsafe. The original Xbox game root was not modified.

