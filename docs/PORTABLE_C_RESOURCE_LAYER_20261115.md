# Portable C resource layer: 2026-11-15

The three minigame families now share a platform-neutral C descriptor layer in
`projects/ds_ignition/src/common/fore_portable.c`. It is compiled into the
same host object library on Windows and Android; it has no ReXGlue, SDL, Win32,
or Android dependency.

The layer currently provides the safe part of the converter boundary:

- big-endian `FORE` word reads;
- descriptor scanning for the Xenos format word;
- pairing by `format_word`, `base_bytes`, `mip_bytes`, and ordinal;
- preservation of the four platform-local pointer words;
- bounds-checked pointer rebasing for a future payload translator.

The Xbox zlib wrapper and PS3 chunk stream remain container-specific front-end
code. They feed decoded bytes into this C ABI instead of duplicating pairing
logic in separate PC and Android implementations. The module intentionally
does not copy PS3 GPU payload bytes into an Xbox index; the A/B experiments
showed that outer rewrapping alone is insufficient.

The CMake project now enables C11 alongside the existing generated C++ title
code. A standalone synthetic-record test passed with the MSVC-targeted Clang
compiler, covering record scanning, cross-platform pairing, and pointer bounds
checks. The Release PC title was rebuilt successfully afterward.

## Build verification

- Windows Release `ds_ignition.exe`: SHA-256
  `11A57A2734444854E323AB492B72CEF33CF39293B4D4B9AC3DB181CEB9DEF99A`.
- Android arm64 `libmain.so`: SHA-256
  `23F7D4AB354662886A495A0F0362640D0F2001DFD4D00AF20CC3B4D2154183D3`.

Both builds compiled `fore_portable.c`; no tablet/device run was used for this
verification.
