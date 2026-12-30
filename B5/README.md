# Dead Space Ignition Port · Xbox B5 · Windows W1 / Android v69

This source overlay corresponds to the R0.8 public test build. It includes the changed Windows launcher, Android application, native code and tests. The Godot edition also includes the iOS overlays. The original B4 sources remain in the repository. Keep the two editions separate.

## Verify and apply

1. Use Python 3.10 or later. From the extracted B5 directory run `python -B verify.py`. To check the corresponding program files, run `python -B verify.py --packages <directory>`.
2. Check out the revision recorded in BASELINE.json. Use the root of that edition's B4 source tree containing windows, native, peer and android.
3. Run `python -B apply.py <B4 source directory> <new working directory>`. The script checks each required input, creates a separate source tree and verifies its contents. B5.json records package identities and hashes. The new sources.sha256 applies only to the B5 overlay.

No game data, save files, credentials, program binaries or signing keys are included. A full build also requires the original toolchain, matching SDK, runtime components, generated game project and your own authorized assets.

## Windows

Use PowerShell 7 on Windows and the .NET Framework 4.x compiler. From the reconstructed tree, run `.\windows\build-windows-launcher.ps1 -Online -Output .\out\HLEIG-Online.exe`. Use the existing B4 icon and peer build. Compile the changed files under native/projects/ds_ignition against the matching title build and native/xam against the ReXGlue XAM module. For Godot, native/atlas contains the Windows Null renderer sources. For Xbox, keep WindowsStoryStart.h and XboxHistory.h with the changes in src. The Windows and Android editions of the two history translation units are provided separately.

Controller rumble defaults to on. The launcher stores this setting separately from language, captions and account data. F7 or both stick clicks toggle the in-game assistant. The game uses the player's original viewing history to unlock events. Jumps run with independent checkpoints.

## Android

Android 0.4.0-rc.2 (69) uses org.somjs.hleig.xbox360. The downloadable APK is a non-debuggable release build signed with the v46 development certificate. Use JDK 21, Gradle 8.12, Android SDK 35, NDK 29.0.14206865, Chaquopy 17.2.0 and Python 3.13. Match the arm64-v8a libraries in android-build.json. Use the XAM library matching this application ID. The Xbox controller/history build needs the history-enabled libmain. For Godot, provide the matching hosted runtime, Godot extension and all paths named in android-paths.example.json.

Copy the example configuration to a private local file and fill in the approved input paths. Run `python -B build_android.py <working tree> <config.json> --gradle <gradle> --jdk <jdk> --sdk <sdk> --runtime <runtime directory> --readonly-cache <cache>`. The optional --dry-run validates the inputs. The output is unsigned. Signing uses your own authorized environment. Existing accounts, saves and viewing records remain separate by edition.
