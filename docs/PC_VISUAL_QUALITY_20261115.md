# PC visual-quality triage: 2026-11-15

The manual run completed all three games and produced a usable save. The remaining complaint is visual effects quality rather than game logic or input.

## Reproduced observations

- A 1920x1080 window with 2x internal draw resolution and anisotropic filtering level 5 rendered correctly through the EA and Visceral screens.
- The film grain/scanline treatment remains at higher resolution. That is an in-game presentation effect, so increasing resolution alone cannot remove it.
- The runtime repeatedly requests `Resource/RadialBlurParams.dat`, but the verified XBLA container does not contain it. The same verified extraction also lacks `Resource/fe.xpac`, `Resource/packfile.xpac`, `Resource/Audio/reverb_xaudio2.cfg`, `Resource/Audio/music/music.xml`, and `Update/Resource/updatedscripts.xpac`.
- The missing `RadialBlurParams.dat` remains a candidate for incomplete radial-blur/post-processing transitions, but the trace does not prove it is the visible-quality cause. Its binary format is not known, so an empty or guessed replacement would risk changing game behavior.
- A temporary PC trace placed the request inside the title's generic guest file helper (`0x8214975c`, saved caller `0x820e3ee8`). That confirms the IO path but does not prove the file controls the visible degradation, so the diagnostic hook was removed after the trace.

## Current PC preset

`scripts/run-pc.ps1` now has a `4k60` profile: 3840x2160 output, 3x internal draw scaling, anisotropic override 5, and the runtime's `fxaa_extreme` swap post-effect. The preset is configurable:

```powershell
.\scripts\run-pc.ps1                         # 4k60 profile target
.\scripts\run-pc.ps1 -Fullscreen -FrameLimit 60
.\scripts\run-pc.ps1 -Profile balanced       # 1920x1080, 2x internal scale
.\scripts\run-pc.ps1 -QualityScale 1 -SwapPostEffect none
.\scripts\run-pc.ps1 -SwapPostEffect fxaa  # lighter fallback
```

The scale affects Xenos render targets and resolve paths; it is separate from the window size. A visible PC probe at 3840x2160 output, 3x internal scale, FXAA, and a 60 FPS cap reported 59-60 guest FPS (16.66-16.67 ms) on the RTX 4090 D. `fxaa_extreme` lowers the edge threshold and widens the search span; it is a host-side edge pass and does not recreate missing title assets such as `RadialBlurParams.dat`. The PC launcher also enables point min/mag filtering for single-mip textures by default; this fixes the Hardware Crack node-glyph blur while leaving mipped assets on their original path. Use `-SingleMipFilterOverride -1` for the original sampler. A longer active-gameplay run still needs to confirm the heaviest minigame scenes.

The same title root also survives a 15-second Vulkan smoke at 2x draw scale,
`fxaa_extreme`, and a 60 FPS cap with a Vulkan device detected and no guest
access violation. This is a backend/startup comparison only; D3D12 remains the
default PC path and no visual-equivalence claim is made from the smoke alone.

## Next implementation target

Trace the title's reads of `RadialBlurParams.dat` and identify the expected record layout before adding a fallback. Do not create an empty file: the STFS cross-check shows the file is genuinely absent from the supplied LIVE container, and a placeholder could silently disable or corrupt an effect.

