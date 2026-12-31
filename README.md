# Dead Space Ignition · Port

**仅提供 Windows x64 PC 版，推荐使用手柄。** 连接手柄后再启动游戏。下载完成后解压到新目录，运行 `HLEIG-Online.exe`，导入你准备的 `Franco.marker`。

**Windows x64 PC only. A gamepad is recommended.** Connect it before starting the game. Extract the ZIP into a new directory, run `HLEIG-Online.exe` and import your `Franco.marker`.

[下载 Port / Download Port](https://github.com/SomJsA/Dead-Space-Ignition-Renew-Port/releases/tag/lan-test-build-5-w1-a69) · [玩家手册](https://github.com/SomJsA/Dead-Space-Ignition-Renew-Hub/blob/main/PLAY.zh-CN.md) · [Player guide](https://github.com/SomJsA/Dead-Space-Ignition-Renew-Hub/blob/main/PLAY.md) · [Android & iOS · GodotRemake](https://github.com/SomJsA/Dead-Space-Ignition-Renew-Godot/releases/tag/rc8.1)

## Development

Port uses the Xbox 360 renderer. See [GOALS.md](GOALS.md) for the Windows release criteria. Earlier platform experiments remain archived in the source tree.

The existing PS3 recompilation project remains separate. This repository contains only tooling, notes, analysis, and reproducible metadata. The acquired game package and extracted LIVE payload stay local and are ignored by Git.

## Source intake

- Archive: `D:\DW\Dead Space - Ignition (World) (XBLA).7z`
- Archive SHA-256: `C1DA2B57B5ACDA4A8B61B6513F84DA1102E384A8A99842610986F4E595318F6B`
- Archive size: `1,573,312,063` bytes
- Container signature: `LIVE` at offset `0`
- Extracted payload size: `1,756,344,320` bytes
- Extracted payload SHA-256: `DA6B7B184957CBF8DCC6E5A0C4B07EA48AD8748C4CF95E0D50EBFBB37A656324`

The payload is an Xbox 360 LIVE/STFS-style container under `game/`. It has been unpacked into 333 local files, including `default.xex`, movies, localized STZ resources, minigame data, and shader caches.

## Initial decision

This is a feasibility branch, not a replacement for the PS3 project. The first milestone is to identify the LIVE package layout and recover the executable metadata, then test whether the title is a practical ReXGlue/XenonRecomp candidate.

## Planned milestones

The release-oriented milestones and acceptance gates are in [GOALS.md](GOALS.md). The immediate technical sequence is:

1. Parse the LIVE/STFS container and inventory its files without committing game data.
2. Locate and identify the XEX, title ID, media ID, and executable sections.
3. Build a minimal ReXGlue/XenonRecomp analysis harness.
4. Reach the title screen or obtain a concrete blocker.
5. Compare the effort and runtime coverage against the existing PS3 route before deciding whether to continue.

## Legal boundary

Use only game files that you legally own. Do not commit the archive, extracted payload, XEX, decrypted code, or generated game code to this repository.
