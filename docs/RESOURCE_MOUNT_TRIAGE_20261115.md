# Resource mount triage: 2026-11-15

The first Release smoke run kept the process alive and initialized D3D12, but the title did not yet reach a verified title screen.

The ReXGlue log reported these paths:

- `game:\Resource\Audio\reverb_xaudio2.cfg`
- `game:\Resource\Audio\music\music.xml`
- `game:\Resource\RadialBlurParams.dat`
- `game:\Resource\packfile.xpac`
- `game:\Resource\fe.xpac`
- `Update:\Resource\updatedscripts.xpac`

The extracted STFS tree contains `Resource/Audio.xpac`, all three minigame resource families, the movie directory, shader sources, shader caches, and localized STZ files. It does not contain files named `packfile.xpac`, `fe.xpac`, `RadialBlurParams.dat`, or `Audio/music/music.xml`.

The next investigation is to determine whether these are optional/update assets, embedded in another package, or paths that need an Xbox title-specific mount/redirect. Do not paper over them by creating empty files: the first title-screen and gameplay tests must distinguish optional warnings from missing required content.
