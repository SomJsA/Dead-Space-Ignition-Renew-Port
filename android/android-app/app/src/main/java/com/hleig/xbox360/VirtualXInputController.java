package com.hleig.xbox360;

/** Pointer ownership and semantic state for the virtual Xbox controller. */
final class VirtualXInputController {
    interface Listener {
        void onButtonChanged(int button, boolean pressed);

        void onStickChanged(boolean left, float axisX, float axisY);
    }

    private static final int NO_POINTER = -1;
    private static final float AXIS_EPSILON = 0.0001f;

    private final Listener listener;
    private final int[] buttonPointers =
            new int[VirtualXInputGeometry.BUTTON_COUNT];
    private final boolean[] buttonPressed =
            new boolean[VirtualXInputGeometry.BUTTON_COUNT];
    private final float[] axisScratch = new float[2];

    private VirtualXInputGeometry geometry;
    private int leftStickPointer = NO_POINTER;
    private int rightStickPointer = NO_POINTER;
    private float leftAxisX;
    private float leftAxisY;
    private float rightAxisX;
    private float rightAxisY;

    VirtualXInputController(Listener listener) {
        this.listener = listener;
        for (int i = 0; i < buttonPointers.length; ++i) {
            buttonPointers[i] = NO_POINTER;
        }
    }

    void setGeometry(VirtualXInputGeometry nextGeometry) {
        cancelAll();
        geometry = nextGeometry;
    }

    boolean onPointerDown(int pointerId, float x, float y) {
        if (geometry == null || ownsPointer(pointerId)) {
            return false;
        }

        int button = geometry.hitButton(x, y);
        if (button >= 0 && buttonPointers[button] == NO_POINTER) {
            buttonPointers[button] = pointerId;
            buttonPressed[button] = true;
            listener.onButtonChanged(button, true);
            return true;
        }

        if (leftStickPointer == NO_POINTER && geometry.leftStick().contains(x, y)) {
            leftStickPointer = pointerId;
            updateStick(true, x, y);
            return true;
        }
        if (rightStickPointer == NO_POINTER && geometry.rightStick().contains(x, y)) {
            rightStickPointer = pointerId;
            updateStick(false, x, y);
            return true;
        }
        return false;
    }

    boolean onPointerMove(int pointerId, float x, float y) {
        if (geometry == null) {
            return false;
        }
        if (pointerId == leftStickPointer) {
            updateStick(true, x, y);
            return true;
        }
        if (pointerId == rightStickPointer) {
            updateStick(false, x, y);
            return true;
        }
        return ownsButton(pointerId);
    }

    boolean onPointerUp(int pointerId) {
        for (int i = 0; i < buttonPointers.length; ++i) {
            if (buttonPointers[i] == pointerId) {
                buttonPointers[i] = NO_POINTER;
                buttonPressed[i] = false;
                listener.onButtonChanged(i, false);
                return true;
            }
        }
        if (pointerId == leftStickPointer) {
            leftStickPointer = NO_POINTER;
            setStickAxes(true, 0.0f, 0.0f);
            return true;
        }
        if (pointerId == rightStickPointer) {
            rightStickPointer = NO_POINTER;
            setStickAxes(false, 0.0f, 0.0f);
            return true;
        }
        return false;
    }

    void cancelAll() {
        for (int i = 0; i < buttonPointers.length; ++i) {
            buttonPointers[i] = NO_POINTER;
            if (buttonPressed[i]) {
                buttonPressed[i] = false;
                listener.onButtonChanged(i, false);
            }
        }
        leftStickPointer = NO_POINTER;
        rightStickPointer = NO_POINTER;
        setStickAxes(true, 0.0f, 0.0f);
        setStickAxes(false, 0.0f, 0.0f);
    }

    boolean hasActivePointers() {
        if (leftStickPointer != NO_POINTER || rightStickPointer != NO_POINTER) {
            return true;
        }
        for (int pointer : buttonPointers) {
            if (pointer != NO_POINTER) {
                return true;
            }
        }
        return false;
    }

    boolean isButtonPressed(int button) {
        return button >= 0
                && button < buttonPressed.length
                && buttonPressed[button];
    }

    float leftAxisX() {
        return leftAxisX;
    }

    float leftAxisY() {
        return leftAxisY;
    }

    float rightAxisX() {
        return rightAxisX;
    }

    float rightAxisY() {
        return rightAxisY;
    }

    private void updateStick(boolean left, float x, float y) {
        VirtualXInputGeometry.Stick stick =
                left ? geometry.leftStick() : geometry.rightStick();
        stick.writeAxes(x, y, axisScratch);
        setStickAxes(left, axisScratch[0], axisScratch[1]);
    }

    private void setStickAxes(boolean left, float axisX, float axisY) {
        float oldX = left ? leftAxisX : rightAxisX;
        float oldY = left ? leftAxisY : rightAxisY;
        if (left) {
            leftAxisX = axisX;
            leftAxisY = axisY;
        } else {
            rightAxisX = axisX;
            rightAxisY = axisY;
        }
        if (Math.abs(oldX - axisX) >= AXIS_EPSILON
                || Math.abs(oldY - axisY) >= AXIS_EPSILON) {
            listener.onStickChanged(left, axisX, axisY);
        }
    }

    private boolean ownsPointer(int pointerId) {
        return pointerId == leftStickPointer
                || pointerId == rightStickPointer
                || ownsButton(pointerId);
    }

    private boolean ownsButton(int pointerId) {
        for (int pointer : buttonPointers) {
            if (pointer == pointerId) {
                return true;
            }
        }
        return false;
    }
}
