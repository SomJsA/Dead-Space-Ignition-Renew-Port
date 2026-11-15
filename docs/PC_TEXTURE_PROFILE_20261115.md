# PC texture profiles

`scripts/run-pc.ps1` now exposes the isolated resource candidates without
changing the verified Xbox source tree. The normal launch remains the original
tree; the default combined profile selects the two safe converted page sets:

```powershell
.\scripts\run-pc.ps1 -AssetProfile all_texture_candidates -Profile 4k60 -FrameLimit 60
```

Available profiles are `original`, `hybrid_ps3`, `all_texture_candidates`,
`all_texture_candidates_full`, `texture_candidates_hc_sh`,
`hardwarecrack_ps3`, `softwarehack_ps3`, and `systemoverride_ps3`. A profile
is used only when `-GameRoot` is omitted, so an explicit root always wins.

`all_texture_candidates` and `texture_candidates_hc_sh` point to the same safe
tree. It keeps the Xbox
System Override payload and applies only the two pages that passed strong
Hardware/Software matches:

```powershell
.\scripts\run-pc.ps1 -AssetProfile texture_candidates_hc_sh -Profile 4k60 -SwapPostEffect none -FrameLimit 60
```

`all_texture_candidates_full` contains a provisional System Override sparse page. That
page is kept available for isolated tests because its current mapping can
produce a code-like overlay; it is not part of the safer A/B baseline.

The safe tree is the hard-linked Xbox tree with three Hardware Crack pages and
two Software Hack pages transcoded from PS3. The third Hardware page is the
1024×1024 board background (`Xbox 0x00BC2000` paired with `PS3 0x008C5A80`).
Its Xbox `.zif` indexes remain byte-identical to the verified source and a
fresh 3840×2160, 3×, 60 FPS smoke stayed alive without the code overlay. The
full profile remains available for isolated System Override experiments and
rollback.

The active board uses the PS3-derived background page. The remaining softness
was isolated to linear min/mag sampling of single-mip textures rather than the
mapped board pages. `scripts/run-pc.ps1` now passes
`--gpu.single_mip_filter_override=0` by default, which tightens the repeated
three-lobed node glyphs without changing mipped textures or the board geometry.
Pass `-SingleMipFilterOverride -1` to reproduce the title's original sampler.
The same-save A/B is recorded in `analysis/pc_single_mip_filter_ab_20261115.json`.
