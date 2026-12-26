package com.hleig.xbox360;

/**
 * Pure-Java geometry for the transparent landscape Xbox controller.
 *
 * <p>The layout deliberately works in current View coordinates. Android has
 * already rotated MotionEvent coordinates into that local space, so the same
 * physical screen rotation must not be applied a second time here.</p>
 */
final class VirtualXInputGeometry {
    static final int BUTTON_A = 0;
    static final int BUTTON_B = 1;
    static final int BUTTON_X = 2;
    static final int BUTTON_Y = 3;
    static final int BUTTON_START = 4;
    static final int BUTTON_BACK = 5;
    static final int BUTTON_DPAD_UP = 6;
    static final int BUTTON_DPAD_DOWN = 7;
    static final int BUTTON_DPAD_LEFT = 8;
    static final int BUTTON_DPAD_RIGHT = 9;
    static final int BUTTON_COUNT = 10;

    static final float STICK_DEAD_ZONE = 0.16f;
    static final float STICK_TOUCH_RADIUS_MULTIPLIER = 1.35f;
    static final float STICK_TRAVEL_RADIUS_MULTIPLIER = 0.78f;
    static final float BUTTON_TOUCH_RADIUS_MULTIPLIER = 1.16f;

    private static final float MAX_CONTROL_BAND_ASPECT = 1.90f;

    private final int width;
    private final int height;
    private final int rotation;
    private final boolean landscape;
    private final Stick leftStick;
    private final Stick rightStick;
    private final Button[] buttons;

    private VirtualXInputGeometry(
            int width,
            int height,
            int rotation,
            boolean landscape,
            Stick leftStick,
            Stick rightStick,
            Button[] buttons) {
        this.width = width;
        this.height = height;
        this.rotation = rotation;
        this.landscape = landscape;
        this.leftStick = leftStick;
        this.rightStick = rightStick;
        this.buttons = buttons;
    }

    static VirtualXInputGeometry forSurface(
            int width, int height, int surfaceRotation) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("surface size must be positive");
        }

        // Keep controls reachable on very wide screens by centering them in a
        // game-like band instead of spreading both thumbs to the display edges.
        float bandWidth = Math.min(width, height * MAX_CONTROL_BAND_ASPECT);
        float bandLeft = (width - bandWidth) * 0.5f;
        float sideInset = clamp(width * 0.035f, 32.0f, bandWidth * 0.05f);
        float bottomInset = clamp(height * 0.055f, 24.0f, 96.0f);

        float stickRadius = clamp(
                Math.min(height * 0.088f, bandWidth * 0.060f),
                56.0f,
                118.0f);
        float stickCenterY = height - bottomInset - stickRadius;
        Stick leftStick = new Stick(
                bandLeft + bandWidth * 0.145f,
                stickCenterY,
                stickRadius);
        Stick rightStick = new Stick(
                bandLeft + bandWidth * 0.765f,
                stickCenterY,
                stickRadius * 0.92f);

        float faceRadius = clamp(
                Math.min(stickRadius * 0.48f, bandWidth * 0.029f),
                34.0f,
                58.0f);
        float faceSpacing = faceRadius * 1.52f;
        float faceRight = bandLeft + bandWidth - sideInset;
        float faceCenterX = faceRight - faceRadius - faceSpacing;
        float faceCenterY = stickCenterY;

        Button[] buttons = new Button[BUTTON_COUNT];
        buttons[BUTTON_Y] = new Button(
                BUTTON_Y, faceCenterX, faceCenterY - faceSpacing, faceRadius);
        buttons[BUTTON_X] = new Button(
                BUTTON_X, faceCenterX - faceSpacing, faceCenterY, faceRadius);
        buttons[BUTTON_B] = new Button(
                BUTTON_B, faceCenterX + faceSpacing, faceCenterY, faceRadius);
        buttons[BUTTON_A] = new Button(
                BUTTON_A, faceCenterX, faceCenterY + faceSpacing, faceRadius);

        float systemRadius = clamp(stickRadius * 0.30f, 22.0f, 34.0f);
        float systemY = clamp(
                height * 0.075f,
                systemRadius + 12.0f,
                height * 0.14f);
        float systemGap = Math.max(systemRadius * 1.8f, width * 0.025f);
        buttons[BUTTON_BACK] = new Button(
                BUTTON_BACK,
                width * 0.5f - systemGap,
                systemY,
                systemRadius);
        buttons[BUTTON_START] = new Button(
                BUTTON_START,
                width * 0.5f + systemGap,
                systemY,
                systemRadius);

        float dpadRadius = stickRadius * 0.34f;
        float dpadSpacing = stickRadius * 0.56f;
        float dpadX = leftStick.centerX();
        float dpadY = stickCenterY - stickRadius * 2.36f;
        buttons[BUTTON_DPAD_UP] = new Button(
                BUTTON_DPAD_UP, dpadX, dpadY - dpadSpacing, dpadRadius);
        buttons[BUTTON_DPAD_DOWN] = new Button(
                BUTTON_DPAD_DOWN, dpadX, dpadY + dpadSpacing, dpadRadius);
        buttons[BUTTON_DPAD_LEFT] = new Button(
                BUTTON_DPAD_LEFT, dpadX - dpadSpacing, dpadY, dpadRadius);
        buttons[BUTTON_DPAD_RIGHT] = new Button(
                BUTTON_DPAD_RIGHT, dpadX + dpadSpacing, dpadY, dpadRadius);

        return new VirtualXInputGeometry(
                width,
                height,
                normalizeRotation(surfaceRotation),
                width >= height,
                leftStick,
                rightStick,
                buttons);
    }

    int width() {
        return width;
    }

    int height() {
        return height;
    }

    int rotation() {
        return rotation;
    }

    boolean isLandscape() {
        return landscape;
    }

    Stick leftStick() {
        return leftStick;
    }

    Stick rightStick() {
        return rightStick;
    }

    Button button(int button) {
        return buttons[button];
    }

    int hitButton(float x, float y) {
        int nearest = -1;
        float nearestDistanceSquared = Float.MAX_VALUE;
        for (int i = 0; i < buttons.length; ++i) {
            if (buttons[i].contains(x, y)) {
                float dx = x - buttons[i].centerX();
                float dy = y - buttons[i].centerY();
                float distanceSquared = dx * dx + dy * dy;
                if (distanceSquared < nearestDistanceSquared) {
                    nearest = i;
                    nearestDistanceSquared = distanceSquared;
                }
            }
        }
        return nearest;
    }

    static int normalizeRotation(int surfaceRotation) {
        return ((surfaceRotation % 4) + 4) % 4;
    }

    private static float clamp(float value, float minimum, float maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    static final class Stick {
        private final float centerX;
        private final float centerY;
        private final float radius;
        private final float touchRadius;
        private final float travelRadius;

        private Stick(float centerX, float centerY, float radius) {
            this.centerX = centerX;
            this.centerY = centerY;
            this.radius = radius;
            this.touchRadius = radius * STICK_TOUCH_RADIUS_MULTIPLIER;
            this.travelRadius = radius * STICK_TRAVEL_RADIUS_MULTIPLIER;
        }

        float centerX() {
            return centerX;
        }

        float centerY() {
            return centerY;
        }

        float radius() {
            return radius;
        }

        boolean contains(float x, float y) {
            return squaredDistance(x, y) <= touchRadius * touchRadius;
        }

        /**
         * Converts a touch to a unit-circle axis pair with a radial dead zone.
         * The dead zone is removed smoothly so movement immediately beyond it
         * does not jump from zero to a large digital-looking value.
         */
        void writeAxes(float x, float y, float[] outAxes) {
            if (outAxes == null || outAxes.length < 2) {
                throw new IllegalArgumentException("axis output must have two entries");
            }
            float axisX = (x - centerX) / travelRadius;
            float axisY = (y - centerY) / travelRadius;
            float magnitude = (float) Math.hypot(axisX, axisY);
            if (magnitude <= STICK_DEAD_ZONE) {
                outAxes[0] = 0.0f;
                outAxes[1] = 0.0f;
                return;
            }

            float clampedMagnitude = Math.min(1.0f, magnitude);
            float scaledMagnitude =
                    (clampedMagnitude - STICK_DEAD_ZONE) / (1.0f - STICK_DEAD_ZONE);
            outAxes[0] = axisX / magnitude * scaledMagnitude;
            outAxes[1] = axisY / magnitude * scaledMagnitude;
        }

        private float squaredDistance(float x, float y) {
            float dx = x - centerX;
            float dy = y - centerY;
            return dx * dx + dy * dy;
        }
    }

    static final class Button {
        private final int id;
        private final float centerX;
        private final float centerY;
        private final float radius;
        private final float touchRadius;

        private Button(int id, float centerX, float centerY, float radius) {
            this.id = id;
            this.centerX = centerX;
            this.centerY = centerY;
            this.radius = radius;
            this.touchRadius = radius * BUTTON_TOUCH_RADIUS_MULTIPLIER;
        }

        int id() {
            return id;
        }

        float centerX() {
            return centerX;
        }

        float centerY() {
            return centerY;
        }

        float radius() {
            return radius;
        }

        boolean contains(float x, float y) {
            float dx = x - centerX;
            float dy = y - centerY;
            return dx * dx + dy * dy <= touchRadius * touchRadius;
        }
    }
}
