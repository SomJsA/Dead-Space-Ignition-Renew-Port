# PC visual-quality triage: 2026-11-15

The manual run completed all three games and produced a usable save. The remaining complaint is visual effects quality rather than game logic or input.

## Reproduced observations

- A 1920x1080 window with 2x internal draw resolution and anisotropic filtering level 5 rendered correctly through the EA and Visceral screens.
- The film grain/scanline treatment remains at higher resolution. That is an in-game presentation effect, so increasing resolution alone cannot remove it.
- The runtime repeatedly requests `Resource/RadialBlurParams.dat`, but the verified XBLA container does not contain it. The same verified extraction also lacks `Resource/fe.xpac`, `Resource/packfile.xpac`, `Resource/Audio/reverb_xaudio2.cfg`, `Resource/Audio/music/music.xml`, and `Update/Resource/updatedscripts.xpac`.
- The missing `RadialBlurParams.dat` is the strongest current candidate for incomplete radial-blur/post-processing transitions. Its binary format is not known, so an empty or guessed replacement would risk changing game behavior.

## Current PC preset

`scripts/run-pc.ps1` now starts with a 2x internal resolution, anisotropic override 5, and the runtime's FXAA swap post-effect. The preset is configurable:

```powershell
.\scripts\run-pc.ps1 -QualityScale 1       # original-resolution baseline
.\scripts\run-pc.ps1 -QualityScale 2       # recommended PC preset
.\scripts\run-pc.ps1 -QualityScale 3 -AnisotropicOverride 5
.\scripts\run-pc.ps1 -SwapPostEffect none  # disable the extra host-side AA pass
```

The scale affects Xenos render targets and resolve paths; it is separate from the window size. FXAA is a host-side edge pass and does not recreate missing title assets such as `RadialBlurParams.dat`. Both settings should be rechecked against the 60 FPS target on slower GPUs.

## Next implementation target

Trace the title's reads of `RadialBlurParams.dat` and identify the expected record layout before adding a fallback. Do not create an empty file: the STFS cross-check shows the file is genuinely absent from the supplied LIVE container, and a placeholder could silently disable or corrupt an effect.

