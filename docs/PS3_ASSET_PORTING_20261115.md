# PS3 asset porting investigation: 2026-11-15

The second mini-game uses `Resource/SoftwareHack/SoftwareHackSet.zif` and `.zig`. The PS3 project contains matching names, but the decoded resources are different sizes from the Xbox 360 files. Hardware Crack and System Override show the same platform split, so this is a family-wide asset issue rather than a single broken file.

Two reversible tests were run against a hard-linked Xbox game root:

- Copying the PS3 Software Hack files directly produced a black loading screen.
- Decoding the PS3 files and putting them behind the Xbox zlib outer wrapper reached the title loader, then crashed with a guest access violation at `0x27ED1516`.

The PS3 files are therefore useful source material, but they need a real converter for the `FORE` records and platform GPU payloads. Replacing the files or only changing compression is unsafe. The original Xbox game root was not modified.

The decoded bundle sizes also show that importing PS3 data does not automatically imply a performance regression:

| Bundle | Xbox decoded bytes | PS3 decoded bytes |
| --- | ---: | ---: |
| Software Hack | 26,006,024 | 18,436,608 |
| Hardware Crack | 25,317,896 | 21,561,856 |
| System Override | 8,425,992 | 6,324,736 |

These are offline resource payload sizes, not per-frame allocations. A converted build can keep only the active mini-game bundle resident and preserve the Xbox streaming path. The performance gate remains 4K/60 frame time plus load-time and memory measurements after conversion.


## Format and runtime evidence

The three matched PS3/Xbox families share the same `FORE` header family. The endian marker, version and content hash match across platforms, while the internal offset tables and payload sizes differ. Xbox files add a zlib outer wrapper; PS3 files use the 64 KiB chunk stream used by the PS3 project. This is enough to align records by hash, but not enough to reuse the GPU payload bytes.

A 35-second PC trace with GPU texture logging reached the minigame resource path. It created seven `2048x2048` `k_DXT2_3` textures, each with one unpacked mip level, alongside 1280x720/640x360/320x180/160x90 render targets. The 4K output path is therefore active, but the gameplay source textures remain single-level 2048 assets. The existing anisotropic override cannot add a mip chain; a temporary SDK sampler A/B was built and then fully restored without changing the candidate runtime.

The next converter milestone is to map the `FORE` records to the corresponding GPU payload ranges, then transcode PS3 texture/vertex blocks into the Xbox/Xenos formats while keeping the Xbox streaming layout.

The read-only probe is now checked in as `tools/fore_asset_probe.py`; its current report is `analysis/fore_asset_probe_20261115.json`. It confirms matching FORE hashes and records the platform-specific header sizes without modifying source data.

The name-level inventory is also nearly identical: Hardware Crack has 71 TGA names on both platforms, Software Hack has 103 on both (only `ALPHAHIDE.TGA` vs `sDALPHAHIDE.TGA` differs), and System Override has 41 on both. This rules out a simple missing-texture-family explanation. The converter still needs to translate the platform-specific payload encoding and preserve the same logical texture set.

The first descriptor pairing is now concrete on Hardware Crack. Both platforms contain two `0xC0026086` records with the same base/mip byte counts (`0x200000/0x10000` and `0x400000/0x10000`) and the same ordinal order. The zif-local record offsets and pointer-field layout differ, however: Xbox exposes the matching material-name pointer in raw word 13, while PS3 exposes it in raw word 12. The checked-in `tools/fore_resource_records.py` probe records these fields without treating a platform pointer as a portable `.zig` offset.

The FORE header also exposes a section-offset table. `tools/fore_section_map.py`
now maps it without touching source assets: Hardware Crack has 146 sections on
both platforms, Software Hack 215, and System Override 69. The content hash and
section ordinal counts match, but most section sizes differ (145/146, 213/215,
and 64/69 respectively). This gives
the converter a stable ordinal skeleton for translating payloads while ruling
out raw section copying.

Counting descriptor flags inside those ordinals shows why the translator cannot
be one fixed struct copy: Hardware Crack's two `0xC0026086` records pair by
ordinal, while the `0xFFFF0000` records and the corresponding Software Hack and
System Override records have platform-specific counts and layouts. The exact
read-only counts are in `analysis/fore_section_records_20261115.json`.

`tools/fore_conversion_plan.py` now turns that evidence into a converter
contract. It confirms two safe Hardware Crack pairs and no unproven pairs for
Software Hack/System Override, while requiring Xbox section layout retention,
payload translation, and delayed pointer rebasing. The summary is recorded in
`analysis/fore_conversion_plan_20261115.json`; no asset bytes are written.

The broader `0xFFFF0000` family can now be paired by stable hash plus section
ordinal and occurrence: 151 Hardware Crack records, 116 Software Hack records,
and 41 System Override records match this way. The read-only result is in
`analysis/fore_stable_records_20261115.json`; platform pointer words are still
kept as relocation inputs rather than copied.

The field-level rule is now explicit in `tools/fore_pointer_relocation.py`:
raw word 2 is anchor-relative in every pair, raw words 3–6 are equal, and raw
word 7 is anchor-relative or equal in nearly every pair. One unresolved word 7
remains in Hardware Crack and Software Hack, so the tool keeps those families
read-only; System Override has no unresolved fields. The write gate and full
counts are recorded in `analysis/fore_pointer_relocation_20261115.json`.

System Override now passes a descriptor-only round-trip probe: 77 anchor-relative
fields were patched in an in-memory PS3 copy and 246 fields matched the Xbox
target. The probe is recorded in
`analysis/systemoverride_descriptor_rebuild_probe_20261115.json`; no converted
`.zif/.zig` was written or promoted because the payload sections still require
GPU/geometry translation.

The follow-up section bisect makes the failure mode more precise. With the
Xbox `.zif` layout and the rewrapped PS3 `.zig` held constant, transplanting
sections 0–33 fails on the main thread with guest reads at `0x7706AB2C` and
`0x7706ADA8`; transplanting sections 34–50 fails on a worker thread with a
separate guest read at `0x0000BB8B`; sections 51–68 alone do not produce an
access violation during the same startup window. The compact direct-subprocess
results are in `analysis/systemoverride_transplant_bisect_20261115.json` and
`analysis/systemoverride_transplant_quarters_20261115.json`. This rules out a
single bad tail section: the early sections contain platform-local structures
that still need a payload/geometry translator, so the generic C layer must
remain the safe scanner/relocator rather than blindly copying PS3 bytes.

A second isolated probe expanded the relocation attempt to 5,669 section-local
pointer words and 320 ordered string-pool pointers, then reapplied the 77
proven anchor-relative fields. It still failed at `0x7706AB2C`, so the missing
grammar is not limited to the obvious string pointers. The result is recorded
in `analysis/systemoverride_pointer_transplant_20261115.json`; no candidate
was promoted and the normal Xbox index plus separately rewrapped PS3 payload
path remains the only accepted hybrid.

The candidate writer is now reproducible as
`tools/fore_section_transplant_probe.py`. It refuses unresolved fields, writes
only a new Xbox-wrapped `.zif`, and verifies all paired descriptor fields before
returning. The existing System Override A/B tree was generated with this same
policy; its `.zig` remains a separately rewrapped PS3 payload for loader
testing.

The first isolated section-transplant experiment keeps the Xbox section layout,
copies the corresponding PS3 bytes into a temporary System Override `.zif`,
applies the 77 proven descriptor relocations, and pairs it with the rewrapped
PS3 `.zig`. A direct window launch then crashed during boot with a guest read at
`0x7706AB2C`; the earlier shell probe's 45-second wrapper status was a false
positive. The corrected evidence is in
`analysis/systemoverride_section_transplant_crash_20261115.json`; the candidate
is not used by the normal game root.

A new isolated hybrid test kept the Xbox Software Hack `.zif`, replaced only `.zig` with a PS3 chunk stream decoded and rewrapped using the Xbox outer size/zlib convention, and ran for 45 seconds with the scripted-input trace. The process stayed alive and the GPU trace created 20 `2048x2048` DXT2/3 textures without an access violation. The framebuffer capture was black because the current window-capture path does not reliably capture this SDL/D3D12 window, so this is a loader/asset-acceptance result rather than visual-equivalence proof.

The reverse hybrid confirms the split: PS3 `.zif` rewrapped with the Xbox zlib outer format, while keeping the Xbox `.zig`, reproduces the guest read fault at `0x27ED1516` during boot. Only the Xbox `.zif` + rewrapped PS3 `.zig` path survives startup/resource loading. The converter should therefore keep or regenerate the Xbox-facing index/record layout and operate on the PS3 payload stream separately.

The lossless outer stage is reproducible with `tools/rewrap_ps3_zig.py`. It verifies the PS3 chunk decode, prepends the Xbox payload-size word, zlib-wraps the bytes, and round-trips them before writing. It intentionally leaves `.zif` untouched; the hybrid tests show why that separation matters.

Windows.Graphics.Capture also showed the surviving hybrid path reaching the in-game pause menu with `Resume Game`, `Leaderboards`, `Achievements`, `Help & Options` and `Exit Game` visible. This confirms the mixed resource path renders a real UI frame instead of a black loader; the automated click did not resume into the minigame, so no gameplay-pixel equivalence claim is made yet.


The same hybrid experiment now passes the 45-second startup/resource trace for all three families: Hardware Crack, Software Hack and System Override each accepted a rewrapped PS3 `.zig` while retaining the Xbox `.zif`; each trace created 2048² DXT2/3 textures and stayed alive without the `0x27ED1516` fault. Software Hack additionally reached a captured in-game pause menu. This is a strong loader compatibility milestone, while minigame pixel equivalence remains unproven.

The repeatable staging front end is now `tools/stage_hybrid_resources.py`. It
hard-links an isolated Xbox game tree, keeps each Xbox `.zif` as the index, and
rewraps only the selected PS3 `.zig` files. It rejects an existing destination,
records SHA-256 values in `hybrid_manifest.json`, and removes a partial staging
tree if any family fails. A synthetic three-family test passed without touching
either source tree.

The current isolated all-family tree is kept at
`game/ab_tests/hybrid_ps3_payload_20261115` for PC visual checks. It uses the
Xbox index with all three PS3 payload streams, and a fresh 3840×2160/3× PC
smoke stayed alive for 15 seconds without an access violation. The evidence is
in `analysis/hybrid_ps3_payload_4k_smoke_20261115.json`; the normal game root
still uses the original Xbox payloads.

A foreground PC visual probe then used a copied completed save and background
`Space` input to reach the title, unlocked main menu, continue prompt, and a
real Hardware Crack tutorial frame with live board paths. This proves the
hybrid reaches an actual minigame render path, while the transient screenshots
are deliberately not treated as pixel-equivalence evidence. The state log is
in `analysis/hybrid_pc_visual_probe_20261115.json`.

A same-save A/B against the untouched Xbox resource tree adds an important
quality boundary: the hybrid removes a red text-like title/background overlay
seen with the Xbox payload, but the active Hardware Crack board keeps the same
layout and visibly single-mip/aliased presentation. PS3 payload replacement
therefore fixes some background/effect data without being a complete texture
resolution upgrade. The comparison is recorded in
`analysis/ps3_hybrid_vs_xbox_visual_compare_20261115.json`; the next converter
step is individual texture-block mapping and sampling work, not another whole
FORE `.zif` transplant.

That block mapping is now concrete on Hardware Crack. Sections 78–89 contain
ordered words that address the companion `.zig`; the Xbox and PS3 offsets and
block spans differ, so the candidate map is recorded in
`analysis/hardwarecrack_zig_pointer_map_20261115.json`. The new
`tools/xenos_block_export.py` then decoded Xbox offset `0x87A000` as a valid
256×256 Xenos DXT2/3 page using the runtime's untile and 8-in-32 endian rules.
The nominal PS3 counterpart at `0x585580` is flat under those Xbox assumptions,
which is the first direct proof that the missing work is a PS3 block decoder plus
Xbox re-encoder. The inspection evidence is in
`analysis/hardwarecrack_texture_block_probe_20261115.json`; no asset was
written or promoted.

The first real page transcode is now isolated as well. A matched 512×512 pair
(Xbox `0x89A000`, PS3 `0x645600`) decodes to nearly the same RGB image, then
re-encodes the PS3 DXT5 page as Xbox tiled DXT2/3. The 262,144-byte page
round-trips through the Xbox decoder with mean RGB distance 5.58/255 from the
original Xbox page, and an isolated 3840×2160/3× startup stayed alive for 15
seconds without an access violation. `tools/texture_block_transcode_probe.py`
and `analysis/hardwarecrack_texture_transcode_20261115.json` record this first
real PS3-to-Xbox texture conversion; it remains isolated until the visual A/B
and all three families are covered.

The matcher now finds a second low-distance page despite a larger section
ordinal shift: Xbox `0xD22000` and PS3 `0xA1B000` are 1024×1024 with decoded
RGB distance `0.66/255`. Both pages were transcoded into one isolated Xbox
`.zig`; the combined candidate stayed alive through a 15-second 4K/60 smoke
without an access violation. The cross-section matcher and result are in
`tools/hardwarecrack_texture_match_probe.py` and
`analysis/hardwarecrack_texture_match_transcode_20261115.json`.

The active Hardware Crack board background is now mapped as a third page:
Xbox `0x00BC2000` (1024×1024) pairs with PS3 `0x008C5A80` at decoded RGB
distance `4.08/255`. The PS3 page was re-encoded into the Xbox Xenos tiled
layout and added to the safe PC profile; a fresh 3840×2160/3×/60 smoke stayed
alive with the normal Xbox `.zif` index unchanged. This improves the board
background path without changing the repeated three-lobed node glyphs, whose
softness remains under sampler/format investigation.

The same decoder boundary now covers Software Hack. `tools/texture_block_transcode_probe.py`
has corrected PS3 DXT5 alpha interpolation and shared DXT1/DXT3/DXT5 decode
entry points; `tools/softwarehack_texture_match_probe.py` walks the 103 Xbox
records and their PS3 counterparts using the same compact RGB fingerprint.
Two non-placeholder 512×512 pages (Xbox `0xDCC000` and `0xF2C000`, both
paired with PS3 `0x6C2400`) were transcoded into the isolated
`game/ab_tests/softwarehack_texture_candidate_20261115` tree. The converted
pages reduce the decoded RGB distance to `0.86/255` and the candidate stayed
alive for 15 seconds at 3840×2160, 3× scale and a 60 FPS cap without an access
violation. The Xbox `.zif` hash is identical between source and candidate;
the normal game root remains untouched. Blank and placeholder matches were
explicitly excluded from the candidate.

System Override has a different Xbox descriptor placement (the `.zig` page
offset is word 0 and the marker is word 7), so it now has its own thin parser
in `tools/systemoverride_texture_match_probe.py` while sharing the DXT/Xenos
codec. The full 28-page probe found no high-confidence (`<=8/255`) match. One
same-section sparse 512×64 DXT5 effect page was nevertheless converted in an
isolated tree; rectangular Xenos tiling needs 30,720 bytes of alignment
padding, which the encoder now preserves. Its decoded RGB distance drops from
`11.45/255` to `3.57/255`, and a 4K/60 15-second smoke stayed alive without an
access violation. This remains an optional candidate until a real System
Override gameplay frame confirms that the effect is visible and correct.

The first real three-family staging run linked all 333 Xbox package files and
rewrapped the three PS3 payloads. The staged tree kept the Xbox `.zif` hashes,
and a PC startup probe stayed alive for 45 seconds without the known guest
access violation. The compact evidence is in
`analysis/hybrid_all_resource_stage_20261115.json`; it is a resource/startup
check and does not claim gameplay or pixel equivalence.

The staging writer now detaches each hard-linked `.zig` before replacing it.
The source Xbox payloads were restored from the untouched `game/unpacked` tree
and their SHA-256 values were checked for all three families. A real 333-file
staging run then confirmed that all three source `.zig` hashes stayed unchanged.
