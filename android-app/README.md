# Android launcher probe

This is the SDL3 Android shell for the ReXGlue title. The native title is loaded as `libmain.so`; the Java activity calls its normal `main` entry point and passes `--title.game_root` for the app-private game root.

The APK does not include the Xbox game data. Stage the verified `58410A7B` tree under:

```text
<app files>/game/x360rs_verified/58410A7B
```

The launcher first checks the app-specific external files directory:

```text
Android/data/com.hleig.xbox360/files/x360rs_verified/58410A7B
```

and falls back to the private files directory. The tree is accepted when it
contains `default.xex`; the launcher does not copy or modify the game data.

The current source-probe build is staged with:

```powershell
.\scripts\stage-android.ps1
Push-Location android-app
.\gradlew.bat assembleDebug
Pop-Location
```

This produces an APK shell and validates packaging. Device launch still requires the local game root to be staged before the title can render.
