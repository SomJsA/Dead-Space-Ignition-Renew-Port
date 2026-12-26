package com.hleig.xbox360;

/** Minimum virtual-button pulse widths for low-frame-rate guest polling. */
final class VirtualButtonHoldPolicy {
    private static final long FACE_BUTTON_HOLD_MS = 1200;
    private static final long START_HOLD_MS = 1200;
    private static final long BACK_HOLD_MS = 1000;

    private VirtualButtonHoldPolicy() {}

    static long minimumHoldMs(int button) {
        if (button == VirtualXInputGeometry.BUTTON_START) {
            return START_HOLD_MS;
        }
        if (button == VirtualXInputGeometry.BUTTON_BACK) {
            return BACK_HOLD_MS;
        }
        if (isDpadButton(button)) {
            return 0;
        }
        return FACE_BUTTON_HOLD_MS;
    }

    static long remainingHoldMs(int button, long heldMs) {
        return Math.max(0, minimumHoldMs(button) - Math.max(0, heldMs));
    }

    static boolean isDpadButton(int button) {
        return button >= VirtualXInputGeometry.BUTTON_DPAD_UP
                && button <= VirtualXInputGeometry.BUTTON_DPAD_RIGHT;
    }
}
