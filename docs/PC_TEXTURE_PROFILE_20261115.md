# PC texture profiles

`scripts/run-pc.ps1` now exposes the isolated resource candidates without
changing the verified Xbox source tree. The normal launch remains the original
tree; the combined profile selects the three converted page sets:

```powershell
.\scripts\run-pc.ps1 -AssetProfile all_texture_candidates -Profile 4k60 -FrameLimit 60
```

Available profiles are `original`, `hybrid_ps3`, `all_texture_candidates`,
`hardwarecrack_ps3`, `softwarehack_ps3`, and `systemoverride_ps3`. A profile
is used only when `-GameRoot` is omitted, so an explicit root always wins.

`all_texture_candidates` is the hard-linked Xbox tree with two Hardware Crack
pages, two Software Hack pages, and one System Override sparse effect page
transcoded from PS3. Its Xbox `.zif` indexes remain byte-identical to the
verified source. Each candidate passed a 3840×2160, 3×, 60 FPS, 15-second PC
smoke without an access violation; the System Override page also rendered in
the live PC window behind the auto-save modal. The minigame-pixel comparison
is still an evaluation step, so the source profile stays available for A/B
testing and rollback.
