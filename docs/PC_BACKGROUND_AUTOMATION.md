# PC background input and simulation

## Current answer

The PC build can support the same style of deterministic background progression used by the PS3 work, but the current keyboard path is not that interface yet.

The verified PC path currently uses ReXGlue's keyboard-as-gamepad mode (`--hid.mnk_mode=true`) and a live window. It reached the title screen, main menu, Ignition movie, Trace Route tutorial, and Trace Route gameplay. That proves the title is running on PC; it does not prove that input can be injected while the process is unfocused or hidden.

The first Win32 `PostMessage(WM_KEYDOWN/WM_KEYUP)` prototype is kept in `scripts/pc-input.ps1` for experiments. It reports successful message delivery, but it did not advance the title prompt in the observed test. SDL's input path therefore must not be treated as window-message input until a repeatable test proves it.

The 2026-11-15 ReXGlue input-module probe went one layer deeper. A locally rebuilt, ABI-matched `rexhid.dll` loads a trace from `HLEIG_INPUT_TRACE` as a normal pad source; the runtime reports a connected scripted controller, the merged `IInputSystem::GetState()` readings show the expected button values and packet changes, and the title's controller manager (`sub_824C1E58` → `sub_824C19C8`) receives the same `X_INPUT_STATE` values. This is the right input boundary for unfocused execution because it does not synthesize a Win32 message.

The missing action edge is now bridged in the local ReXGlue build. `XamInputGetState` broadcasts the title's existing action notification (`0x06000003`) on a new A/Start edge, and the implemented `XCustomGetLastActionPress` body consumes that edge as action 2. A clean generated title build accepts the event; the Release run stays alive and the window visibly advances into the Ignition movie. The evidence is recorded in `analysis/pc_background_automation_probe_20261115.json`. The SDK patch is currently kept in the external ReXGlue checkout used for the build, so packaging that patch for a fresh SDK checkout remains part of the engineering work.

A 20-second minimized-window run also stayed alive and logged the same merged A state and custom action events. That establishes that the scripted input path itself does not require the game window to be foregrounded; rendering and longer hidden-playback stability still need their own acceptance run.

Static review of the generated title call graph found that the action worker is driven by notification `0x06000003` and then calls `XCustomGetLastActionPress`. The runtime bridge now follows that native path instead of posting a Win32 message. `XCustomGetLastActionPressEx` remains a compatibility stub because this title's action-2 path does not require an extended payload.

## Preferred implementation

Implement a host-side gamepad queue inside the ReXGlue runtime or in a small title-test fork. The SDK already exposes the Xbox debug automation names and export IDs:

- `DmAutomationSetGamepadState` (`xbdm` export `0xAB`)
- `DmAutomationQueueGamepadState` (`0xAC`)
- `DmAutomationClearGamepadQueue` (`0xAD`)
- `DmAutomationQueryGamepadQueue` (`0xAE`)

In the current SDK source these entries are registered, but their bodies are generic XBDM stubs. They are the cleanest place to connect a deterministic host queue to the title's XInput/XAM read path. Until those bodies are implemented, a title hook or a ReXGlue HID backend can provide the same behavior without relying on focus.

The queue should use fixed emulation ticks rather than wall-clock sleeps. The current probe uses a deliberately simple text fixture while the interface is being wired:

```text
# repeat buttons left_trigger right_trigger left_x left_y right_x right_y
300 0
12 0x1000
120 0
```

The eventual public format should be JSONL. The driver should consume one sample per emulated tick, hold the last sample when a trace omits a tick, and emit checkpoints (scene, title state, save write, and exit code). This makes a run repeatable and lets the same trace drive PC and, later, Android.

## Acceptance test for true background mode

1. Start the Release executable with the verified game root and no foreground requirement.
2. Keep the window minimized or unfocused.
3. Feed the trace through the runtime queue.
4. Verify the same checkpoints as the visible playtest: title -> menu -> Ignition -> movie skip -> Trace Route tutorial -> Trace Route gameplay.
5. Repeat the trace three times and compare checkpoint order, save output, and exit status.

For rendering, a hidden/minimized D3D12/Vulkan window is the practical first target. ReXGlue's `ui.driver=none` path currently rejects `TitleApp`, so a true headless mode needs a separate off-screen TitleApp path; that is independent of deterministic input.

