# Portable C resource layer: 2026-11-15

The three minigame families now share a platform-neutral C descriptor layer in
`projects/ds_ignition/src/common/fore_portable.c`. It is compiled into the
same host object library on Windows and Android; it has no ReXGlue, SDL, Win32,
or Android dependency.

The layer currently provides the safe part of the converter boundary:

- big-endian `FORE` word reads;
- validated version-1/version-2 section-table parsing;
- descriptor scanning for the Xenos format word;
- one shared texture-record scanner for the Xbox standard, Xbox System
  Override, PS3 standard, and PS3 System Override placements;
- pairing by `format_word`, `base_bytes`, `mip_bytes`, and ordinal;
- preservation of the four platform-local pointer words;
- bounds-checked pointer rebasing, including anchor-relative relocation for a
  future payload translator.

The Xbox zlib wrapper and PS3 chunk stream remain container-specific front-end
code. They feed decoded bytes into this C ABI instead of duplicating pairing
logic in separate PC and Android implementations. The module intentionally
does not copy PS3 GPU payload bytes into an Xbox index; the A/B experiments
showed that outer rewrapping alone is insufficient.

The CMake project now enables C11 alongside the existing generated C++ title
code. The host bridge itself is also C11 (`src/ds_ignition_hooks.c`); only the
generated ReXGlue title entry remains C++. The C ABI is now version 3 and
captures the four texture descriptor layouts discovered across the three
resource families. A standalone MSVC-targeted Clang compile passed after the
layout scanner was added, covering the same source used by Windows and Android.
Both the Windows Release target and the Android arm64 target use the same C
sources.

## Build verification

- Windows Release `ds_ignition.exe`: SHA-256
  `8780CF5080FF719D3FFAB6DAFF260C843FE97E851B93589F355C06C9BA56389A`.
- Android arm64 debug APK: SHA-256
  `2FE42FB9BCDCCD59F25755C820D79E961EF6F402D50441FEFF6566C1D61CDFEE`.

Both builds compiled `fore_portable.c`; the APK was packaged locally with the
same arm64 native library. No tablet/device run was used for this verification.
