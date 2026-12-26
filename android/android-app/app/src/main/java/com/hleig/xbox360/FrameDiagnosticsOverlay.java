package com.hleig.xbox360;

/**
 * Minimal rendering seam for the in-game diagnostic overlay.
 *
 * <p>The main UI owns layout and localized text. Call {@link FrameStatsBridge#refresh}
 * at a low fixed cadence, then pass the resulting snapshot to this interface.
 */
public interface FrameDiagnosticsOverlay {
    void render(FrameStats.Snapshot snapshot);
}
