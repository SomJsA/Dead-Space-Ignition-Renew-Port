# Release target

This branch now has one product target: a playable native **Windows PC** build and a playable native **Android** build of the Xbox 360/XBLA version of Dead Space Ignition.

The performance target is stable 60 FPS on the declared PC and Android test configurations. The 60 FPS target is measured after functionality is complete; it is not inferred from menu or loading screens.

## Functional completion gate

Both platforms must:

- boot from the local game data and reach the title screen;
- accept keyboard/gamepad or touch/controller input as appropriate;
- play all three minigame families: Hardware Crack, Packet Attack, and System Override;
- play the Bink movie sequence with synchronized audio;
- load and save progress without corrupting or silently resetting the profile;
- preserve the localized resource path and leave room for the Chinese text/video work already developed on the PS3 branch;
- survive repeated cold launches, suspend/resume where Android allows it, and a complete end-to-end playthrough.

## Performance gate

For a declared test configuration on each platform, record:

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
5. Android native build, lifecycle, input, audio, and rendering.
6. Android gameplay and save validation.
7. Android 60 FPS optimization on declared hardware.
8. Reproducible release packages and final evidence.
