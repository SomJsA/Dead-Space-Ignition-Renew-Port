# Tool notes

This directory will hold source-only helper scripts for LIVE/STFS inventory and ReXGlue/XenonRecomp setup. Do not vendor proprietary SDKs or game data.

`stage_hybrid_resources.py` creates an isolated A/B tree with the Xbox `.zif`
index and a losslessly rewrapped PS3 `.zig` payload for one or all three
resource families. It refuses an existing destination and never writes to the
source trees.
