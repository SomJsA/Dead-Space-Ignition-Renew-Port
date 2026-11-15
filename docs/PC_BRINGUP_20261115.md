# PC bring-up: 2026-11-15

The Xbox 360 XEX has now passed the first ReXGlue implementation gate.

## Code generation

Using ReXGlue `0.11.0-dev.g351bc94d` (source commit `351bc94d`):

- `default.xex` was accepted by the authoritative ReXGlue parser;
- title ID `0x58410A7B`, media ID `0x7879DB15`, version `0.0.0.1` were reported;
- codegen wrote 142 generated source units and 145 generated files;
- the generated code occupied about 69.2 MiB.

## Windows build

The project configured with Clang 19.1.5 in x86-64 MSVC target mode and built a Release executable through CMake/Ninja.

- executable: `projects/ds_ignition/out/build/win-amd64-x64/Release/ds_ignition.exe`
- size: 16,012,800 bytes
- SHA-256: `904640F84AA16B2DFFE47D8C6C8F9A0E912763D8D73637EF2BA8FFBFDB605E56`

The generated C++ and build output remain ignored. Only the project manifest, host sources, CMake setup, and derived evidence are tracked.

## First runtime smoke

The Release executable stayed alive for a 12-second smoke run with the extracted game root. Logs confirmed:

- SDL input initialized;
- SDL Windows video initialized;
- D3D12 device initialized on an NVIDIA GeForce RTX 4090 D;
- ReXGlue guest memory mapping initialized;
- the process did not exit immediately or fail to load its runtime DLLs.

The run is not yet a playable build. ReXGlue reported missing virtual paths such as `game:\Resource\Audio\reverb_xaudio2.cfg`, `game:\Resource\RadialBlurParams.dat`, `game:\Resource\packfile.xpac`, `game:\Resource\fe.xpac`, and `game:\Resource\Audio\music\music.xml`. The next implementation task is to reconcile the extracted STFS tree with the title's expected `game:`/`Update:` mounts and determine which missing files are optional, embedded, or omitted by the fallback extractor.

After the portable C/resource staging work, a fresh 15-second `4k60` cold
launch at 3840x2160 stayed alive with no stderr output. The temporary user
root was removed afterward; the result is recorded in
`analysis/pc_4k_restore_smoke_20261115.json`.

`run-pc.ps1` now checks for `default.xex` before launching, so a wrong
`--title.game_root` fails with the actual missing-root path instead of a later
window close or loader dialog.

## Reproducibility

The generated CMake preset uses `REXGLUE_SDK_PREFIX` and an explicit `x86_64-pc-windows-msvc` Clang target. Set that environment variable to the unpacked ReXGlue `win-amd64` SDK directory before configuring.
