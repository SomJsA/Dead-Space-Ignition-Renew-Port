# Android plan: 2026-11-15

The PC path is now code-generated and built. Android remains a separate runtime-port milestone.

## Current evidence

- ReXGlue source contains some `REX_PLATFORM_ANDROID` branches in memory and threading code.
- The current top-level SDK build rejects Android explicitly and selects only Windows, Linux, or macOS platform packages.
- The downloaded SDK package is Windows `win-amd64`; it cannot be copied into an Android APK.

## Required Android work

1. Build the lifted guest code for `aarch64-linux-android` with the Android NDK.
2. Port or replace the ReXGlue host/runtime modules that currently assume desktop platform lifecycle, filesystem, crash handling, SDL3 windowing, and desktop Vulkan/D3D12 selection.
3. Use Android SDL3 or a native Activity bridge for lifecycle, touch/controller input, audio focus, and surface recreation.
4. Use the Xenos Vulkan backend; D3D12 is PC-only.
5. Package the native libraries and keep game data external/local-only.
6. Validate the same title screen, three minigames, movies, audio, saves, and suspend/resume behavior.
7. Measure 60 FPS on a declared Android device and resolution.

The Android target is therefore still active, but it must follow the PC runtime bring-up rather than being claimed by the successful PC codegen step.
