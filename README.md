# Xbox 360 recompilation workspace

This repository is an independent feasibility branch for a native PC/Android port of **Dead Space Ignition** from the Xbox 360/XBLA release.

The existing PS3 recompilation project remains separate. This repository contains only tooling, notes, analysis, and reproducible metadata. The acquired game package and extracted LIVE payload stay local and are ignored by Git.

## Source intake

- Archive: `D:\DW\Dead Space - Ignition (World) (XBLA).7z`
- Archive SHA-256: `C1DA2B57B5ACDA4A8B61B6513F84DA1102E384A8A99842610986F4E595318F6B`
- Archive size: `1,573,312,063` bytes
- Container signature: `LIVE` at offset `0`
- Extracted payload size: `1,756,344,320` bytes
- Extracted payload SHA-256: `DA6B7B184957CBF8DCC6E5A0C4B07EA48AD8748C4CF95E0D50EBFBB37A656324`

The payload is an Xbox 360 LIVE/STFS-style container under `game/`. It is not yet unpacked into an XEX and loose assets.

## Initial decision

This is a feasibility branch, not a replacement for the PS3 project. The first milestone is to identify the LIVE package layout and recover the executable metadata, then test whether the title is a practical ReXGlue/XenonRecomp candidate.

## Planned milestones

1. Parse the LIVE/STFS container and inventory its files without committing game data.
2. Locate and identify the XEX, title ID, media ID, and executable sections.
3. Build a minimal ReXGlue/XenonRecomp analysis harness.
4. Reach the title screen or obtain a concrete blocker.
5. Compare the effort and runtime coverage against the existing PS3 route before deciding whether to continue.

## Legal boundary

Use only game files that you legally own. Do not commit the archive, extracted payload, XEX, decrypted code, or generated game code to this repository.
