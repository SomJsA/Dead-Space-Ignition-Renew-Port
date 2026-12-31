# Release target

Port targets Windows x64 PCs. A gamepad is recommended. The performance goal is a stable 60 FPS during active gameplay on the declared PC test configuration.

## Functional completion gate

The Windows build must meet these requirements.

- boot from the local game data and reach the title screen;
- accept gamepad and keyboard input;
- play all three minigames, including Hardware Crack, System Override and Trace Route;
- play the Bink movie sequence with synchronized audio;
- load and save progress without corrupting or silently resetting the profile;
- preserve the localized resource path and leave room for the Chinese text/video work already developed on the PS3 branch;
- survive repeated cold launches, focus changes, and a complete end-to-end playthrough.

## Performance gate

Include these measurements for each PC test configuration.

- resolution and graphics backend;
- build and runtime hashes;
- frame-time samples during active gameplay, not just menus;
- 1% low and 99th-percentile frame time;
- audio underruns, GPU/CPU stalls, and memory growth;
- at least 30 minutes of continuous gameplay or a complete playthrough, whichever is longer.

The target is 60 FPS with a 16.67 ms frame budget sustained through the three minigames and movie transitions. If a device cannot meet the target, keep the device-specific result separate from the platform's best supported configuration.

## Milestones

1. Container and XEX analysis.
2. PC ReXGlue scaffold and first visible frame.
3. PC title screen, input, movies, audio, saves, and all minigames.
4. PC 60 FPS optimization and stability pass.
5. Reproducible release packages and final evidence.
