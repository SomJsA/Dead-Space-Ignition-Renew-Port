# PC runtime playtest: 2026-11-15

The ReXGlue Release executable was run against the independently hash-verified extraction at `game/x360rs_verified/58410A7B` with keyboard-as-gamepad enabled:

```text
--title.game_root=...\game\x360rs_verified\58410A7B
--hid.mnk_mode=true
```

Observed in the live window:

1. The Dead Space Ignition title screen rendered correctly.
2. `Space` confirmed the title prompt and opened the main menu.
3. The `Ignition` menu entry selected successfully.
4. The `Comic1_1` style movie rendered correctly.
5. The movie skip confirmation appeared and accepted a second `Space` press.
6. The Trace Route tutorial appeared with its instructional overlay.
7. The Trace Route gameplay scene appeared with active paths, obstacles, HUD counters, and changing scene state.
8. `A` and `D` were delivered as keyboard-pad direction input while the gameplay scene was active.

This is the first verified end-to-end PC path from XEX launch through title, menu, movie, tutorial, and a live minigame scene. It is a functional bring-up milestone, not the final playability gate: full completion, audio validation, save validation, long-run stability, and frame-time measurement remain open.
