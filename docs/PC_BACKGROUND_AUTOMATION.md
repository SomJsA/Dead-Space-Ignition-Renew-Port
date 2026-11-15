# PC background input and simulation

## Current answer

The PC build can support the same style of deterministic background progression used by the PS3 work, but the current keyboard path is not that interface yet.

The verified PC path currently uses ReXGlue's keyboard-as-gamepad mode (`--hid.mnk_mode=true`) and a live window. It reached the title screen, main menu, Ignition movie, Trace Route tutorial, and Trace Route gameplay. That proves the title is running on PC; it does not prove that input can be injected while the process is unfocused or hidden.

The first Win32 `PostMessage(WM_KEYDOWN/WM_KEYUP)` prototype is kept in `scripts/pc-input.ps1` for experiments. It reports successful message delivery, but it did not advance the title prompt in the observed test. SDL's input path therefore must not be treated as window-message input until a repeatable test proves it.

The 2026-11-15 ReXGlue input-module probe went one layer deeper. A locally rebuilt, ABI-matched `rexhid.dll` loads a trace from `HLEIG_INPUT_TRACE` as a normal pad source; the runtime reports a connected scripted controller, the merged `IInputSystem::GetState()` readings show the expected button values and packet changes, and the title's controller manager (`sub_824C1E58` → `sub_824C19C8`) receives the same `X_INPUT_STATE` values. This is the right input boundary for unfocused execution because it does not synthesize a Win32 message. The title still did not accept the scripted state as a menu action in the current probe, so the remaining failure is after controller-state normalization, in the title's action/menu dispatch. The probe is recorded in `analysis/pc_background_automation_probe_20261115.json`.

Static review of the generated title call graph found a second action path in the menu/notification code: `XCustomGetLastActionPress` and `XCustomGetLastActionPressEx` are called in addition to `XamInputGetState`. A temporary diagnostic build broadcast notification `0x06000003` to the title's listener; that reached `XCustomGetLastActionPress`, and a device-3 variant also reached `XCustomGetLastActionPressEx`, but neither variant advanced the menu. The diagnostic patches were reverted. This proves the notification path is reachable, but it does not identify the correct action/device payload or establish that this path drives the title prompt. The exports remain a follow-up target for a real queue bridge, together with checking the title's edge/action interpretation of `XamInputGetState`.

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

