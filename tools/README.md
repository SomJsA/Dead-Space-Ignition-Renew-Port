# Tool notes

This directory will hold source-only helper scripts for LIVE/STFS inventory and ReXGlue/XenonRecomp setup. Do not vendor proprietary SDKs or game data.

`stage_hybrid_resources.py` creates an isolated A/B tree with the Xbox `.zif`
index and a losslessly rewrapped PS3 `.zig` payload for one or all three
resource families. It refuses an existing destination and never writes to the
source trees.

`fore_section_map.py` reports the shared FORE section ordinals and platform
offset/size deltas for a paired Xbox/PS3 `.zif`. It is a read-only map for the
next converter stage.

`fore_section_records.py` counts the known descriptor flags inside those shared
sections, which helps separate stable resource records from platform-specific
record layouts.

`fore_conversion_plan.py` combines the section map and stable descriptor pairs
into a read-only converter contract. It deliberately reports zero pairs for
families whose descriptor grammar is not proven yet.

`fore_stable_records.py` pairs the broader `0xFFFF0000` family by stable hash,
section ordinal, and occurrence. Pointer/offset words remain platform-local.

`fore_pointer_relocation.py` classifies each paired raw word as equal,
anchor-relative, or unresolved and refuses to authorize a write when any field
is unresolved.

`fore_descriptor_rebuild_probe.py` applies an authorized relocation plan only
to an in-memory copy and verifies the patched fields against the Xbox target;
it never promotes the result to a game resource.

`fore_section_transplant_probe.py` writes an isolated Xbox-wrapped `.zif`
candidate only when all relocation fields are resolved. It keeps the source
trees read-only and does not claim that the matching `.zig` payload is already
converted.
