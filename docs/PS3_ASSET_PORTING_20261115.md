# PS3 asset porting investigation: 2026-11-15

The second mini-game uses `Resource/SoftwareHack/SoftwareHackSet.zif` and `.zig`. The PS3 project contains matching names, but the decoded resources are different sizes from the Xbox 360 files. Hardware Crack and System Override show the same platform split, so this is a family-wide asset issue rather than a single broken file.

Two reversible tests were run against a hard-linked Xbox game root:

- Copying the PS3 Software Hack files directly produced a black loading screen.
- Decoding the PS3 files and putting them behind the Xbox zlib outer wrapper reached the title loader, then crashed with a guest access violation at `0x27ED1516`.

The PS3 files are therefore useful source material, but they need a real converter for the `FORE` records and platform GPU payloads. Replacing the files or only changing compression is unsafe. The original Xbox game root was not modified.

The decoded bundle sizes also show that importing PS3 data does not automatically imply a performance regression:

| Bundle | Xbox decoded bytes | PS3 decoded bytes |
| --- | ---: | ---: |
| Software Hack | 26,006,024 | 18,436,608 |
| Hardware Crack | 25,317,896 | 21,561,856 |
| System Override | 8,425,992 | 6,324,736 |

These are offline resource payload sizes, not per-frame allocations. A converted build can keep only the active mini-game bundle resident and preserve the Xbox streaming path. The performance gate remains 4K/60 frame time plus load-time and memory measurements after conversion.

