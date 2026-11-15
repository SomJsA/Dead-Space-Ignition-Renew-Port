# PC single-mip sharpness A/B — 2026-11-15

The repeated three-lobed Hardware Crack node glyphs were soft even after the
PS3 page replacements. The board geometry and the 4K render target were sharp,
so the remaining variable was the host sampler used for the single-level
textures.

The ReXGlue graphics path now exposes `gpu.single_mip_filter_override`:

- `-1`: use the title's sampler choice;
- `0`: point min/mag filtering for single-mip textures;
- `1`: linear min/mag filtering for single-mip textures.

The override is applied only when the fetch constant has no mip levels. Mipped
textures, mip selection, anisotropic filtering, and the post effect remain
unchanged. The Windows launcher defaults to `0` for the 4K PC path; pass
`-SingleMipFilterOverride -1` to reproduce the original filtering.

## Same-save A/B

Both runs used `userdata/manual_play_20261115`, the safe texture profile,
3840×2160 output, 3× internal scale, anisotropic override 5, `none` post
effect, and a 60 FPS cap. The only changed argument was
`--gpu.single_mip_filter_override`.

| Run | Value | Observation |
| --- | ---: | --- |
| Original sampler | `-1` | Three-lobed cyan and green node glyphs retain the broad soft halo seen in the user screenshot. |
| Sharp A/B | `0` | Glyph boundaries tighten across the board, while the hex grid, board background, side controls, and live effect paths remain stable. |

The point-filter A/B was built in the isolated `win-amd64-x64-sharpen4`
configuration and reached the real Hardware Crack board from the completed
save. The process stayed alive during the manual trace. The setting is
reversible at launch and is not enabled on Android by this PC script change.
