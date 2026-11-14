# STFS cross-check: 2026-11-15

The package was independently parsed with `D221/x360-rs` at commit `7d108fbdcd85ada6fb6885de17c5203e3663a194`.

- Container: `LIVE`, Xbox Live Arcade, title `0x58410A7B`
- Bootable: yes
- XEX media ID: `0x7879DB15`
- Hash verification: **OK**
- Verified data blocks: 426,260
- Verified hash tables: 2,524
- Directory entries: 346 (333 files and 13 directories)
- Only `.xpac`: `Resource/Audio.xpac`

The verified extraction is under the ignored path `game/x360rs_verified/58410A7B`. Running the compiled PC executable against this root produced the same initialization and the same missing-path set as the first extraction. The missing files are therefore absent from the supplied LIVE container, rather than a failure of the Python fallback extractor.

The PC runtime now has a trustworthy input tree. The remaining resource task is to understand which missing paths are optional, embedded, or supplied by a title-update/content package, and to implement the correct title-specific handling where required.
