package com.hleig.xbox360;

import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;

import org.libsdl.app.SDLControllerManager;

/** Transparent touch gamepad mapped to the SDL Xbox 360 controller layout. */
public final class VirtualXInputView extends View {
    private static final String TAG = "HLEIG-INPUT";
    private static final long DPAD_MAX_HOLD_MS = 1500;
    private static final long DPAD_READ_CHECK_MS = 32;
    private static final int[] BUTTON_KEYS = {
            KeyEvent.KEYCODE_BUTTON_A,
            KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_BUTTON_X,
            KeyEvent.KEYCODE_BUTTON_Y,
            KeyEvent.KEYCODE_BUTTON_START,
            KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT
    };
    private static final String[] BUTTON_LABELS = {"A", "B", "X", "Y", "S", "B",
            "▲", "▼", "◀", "▶"};
    private static final int NEUTRAL_BUTTON_COLOR = Color.rgb(180, 195, 210);
    private static final int[] BUTTON_COLORS = {
            Color.rgb(74, 190, 100),
            Color.rgb(210, 76, 76),
            Color.rgb(70, 125, 225),
            Color.rgb(220, 185, 60),
            NEUTRAL_BUTTON_COLOR,
            NEUTRAL_BUTTON_COLOR,
            NEUTRAL_BUTTON_COLOR,
            NEUTRAL_BUTTON_COLOR,
            NEUTRAL_BUTTON_COLOR,
            NEUTRAL_BUTTON_COLOR
    };

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF[] buttonBounds =
            new RectF[VirtualXInputGeometry.BUTTON_COUNT];
    private final VirtualXInputController controller;
    private final ControllerFeedback feedback;
    private final Handler inputHandler = new Handler(Looper.getMainLooper());
    private final long[] buttonDownAt =
            new long[VirtualXInputGeometry.BUTTON_COUNT];
    private final boolean[] buttonHeldDown =
            new boolean[VirtualXInputGeometry.BUTTON_COUNT];
    private final Runnable[] pendingButtonUp =
            new Runnable[VirtualXInputGeometry.BUTTON_COUNT];
    private final long[] dpadReadCountAtDown = new long[4];

    private VirtualXInputGeometry geometry;
    private boolean suppressButtonEvents;

    public VirtualXInputView(android.content.Context context) {
        super(context);
        setBackgroundColor(Color.TRANSPARENT);
        setFocusable(false);
        setClickable(false);
        setWillNotDraw(false);

        fillPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(
                context.getResources().getDisplayMetrics().density * 2.0f);
        strokePaint.setColor(Color.argb(180, 235, 245, 255));
        textPaint.setColor(Color.argb(235, 245, 250, 255));
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setFakeBoldText(true);

        for (int i = 0; i < buttonBounds.length; ++i) {
            buttonBounds[i] = new RectF();
        }

        feedback = new ControllerFeedback(context);
        controller = new VirtualXInputController(
                new VirtualXInputController.Listener() {
                    @Override
                    public void onButtonChanged(int button, boolean pressed) {
                        if (suppressButtonEvents) {
                            return;
                        }
                        if (pressed) {
                            cancelPendingButtonUp(button);
                            buttonDownAt[button] = SystemClock.uptimeMillis();
                            if (VirtualButtonHoldPolicy.isDpadButton(button)) {
                                int direction = button - VirtualXInputGeometry.BUTTON_DPAD_UP;
                                dpadReadCountAtDown[direction] = nativeDpadReadCount(direction);
                            }
                            buttonHeldDown[button] = true;
                            SDLControllerManager.virtualPadDown(BUTTON_KEYS[button]);
                            if (button < 4) feedback.pulse(-1);
                            if (Log.isLoggable(TAG, Log.INFO)) {
                                Log.i(TAG, "button down index=" + button);
                            }
                        } else if (VirtualButtonHoldPolicy.isDpadButton(button)) {
                            releaseDpadAfterGuestRead(button);
                        } else {
                            long heldMs =
                                    SystemClock.uptimeMillis() - buttonDownAt[button];
                            long delayMs =
                                    VirtualButtonHoldPolicy.remainingHoldMs(button, heldMs);
                            scheduleButtonUp(button, delayMs);
                        }
                        invalidate();
                    }

                    @Override
                    public void onStickChanged(
                            boolean left, float axisX, float axisY) {
                        if (Log.isLoggable(TAG, Log.DEBUG)) {
                            Log.d(TAG, "stick left=" + left + " x=" + axisX + " y=" + axisY);
                        }
                        if (left) {
                            SDLControllerManager.virtualJoy(MotionEvent.AXIS_X, axisX);
                            SDLControllerManager.virtualJoy(MotionEvent.AXIS_Y, axisY);
                        } else {
                            SDLControllerManager.virtualJoy(MotionEvent.AXIS_Z, axisX);
                            SDLControllerManager.virtualJoy(MotionEvent.AXIS_RZ, axisY);
                        }
                        invalidate();
                    }
                });
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        updateGeometry(width, height);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (getWidth() > 0 && getHeight() > 0) {
            updateGeometry(getWidth(), getHeight());
        }
    }

    private void updateGeometry(int width, int height) {
        if (width <= 0 || height <= 0) {
            return;
        }
        int rotation = Surface.ROTATION_0;
        Display display = getDisplay();
        if (display != null) {
            rotation = display.getRotation();
        }
        VirtualXInputGeometry next = VirtualXInputGeometry.forSurface(
                width, height, rotation);
        geometry = next;
        controller.setGeometry(next);
        for (int i = 0; i < buttonBounds.length; ++i) {
            VirtualXInputGeometry.Button button = next.button(i);
            setCircle(
                    buttonBounds[i],
                    button.centerX(),
                    button.centerY(),
                    button.radius());
        }
        if (Log.isLoggable(TAG, Log.INFO)) {
            Log.i(TAG, "layout " + width + "x" + height
                    + " rotation=" + next.rotation()
                    + " landscape=" + next.isLandscape()
                    + " left=" + next.leftStick().centerX()
                    + "," + next.leftStick().centerY()
                    + " right=" + next.rightStick().centerX()
                    + "," + next.rightStick().centerY()
                    + " A=" + buttonBounds[VirtualXInputGeometry.BUTTON_A].centerX()
                    + "," + buttonBounds[VirtualXInputGeometry.BUTTON_A].centerY()
                    + " dpadLeft=" + buttonBounds[VirtualXInputGeometry.BUTTON_DPAD_LEFT].centerX()
                    + "," + buttonBounds[VirtualXInputGeometry.BUTTON_DPAD_LEFT].centerY()
                    + " dpadUp=" + buttonBounds[VirtualXInputGeometry.BUTTON_DPAD_UP].centerX()
                    + "," + buttonBounds[VirtualXInputGeometry.BUTTON_DPAD_UP].centerY());
        }
        invalidate();
    }

    private static void setCircle(RectF out, float x, float y, float radius) {
        out.set(x - radius, y - radius, x + radius, y + radius);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (geometry == null) {
            return;
        }
        VirtualXInputGeometry.Stick left = geometry.leftStick();
        VirtualXInputGeometry.Stick right = geometry.rightStick();
        drawStick(
                canvas,
                left.centerX(),
                left.centerY(),
                left.radius(),
                controller.leftAxisX(),
                controller.leftAxisY());
        drawStick(
                canvas,
                right.centerX(),
                right.centerY(),
                right.radius(),
                controller.rightAxisX(),
                controller.rightAxisY());

        for (int i = 0; i < buttonBounds.length; ++i) {
            RectF bounds = buttonBounds[i];
            float radius = bounds.width() * 0.5f;
            int alpha = controller.isButtonPressed(i) ? 210 : 120;
            fillPaint.setColor(Color.argb(
                    alpha,
                    Color.red(BUTTON_COLORS[i]),
                    Color.green(BUTTON_COLORS[i]),
                    Color.blue(BUTTON_COLORS[i])));
            canvas.drawCircle(bounds.centerX(), bounds.centerY(), radius, fillPaint);
            canvas.drawCircle(bounds.centerX(), bounds.centerY(), radius, strokePaint);
            textPaint.setTextSize(radius * 0.90f);
            Paint.FontMetrics metrics = textPaint.getFontMetrics();
            float baseline = bounds.centerY() - (metrics.ascent + metrics.descent) * 0.5f;
            canvas.drawText(
                    BUTTON_LABELS[i], bounds.centerX(), baseline, textPaint);
        }
    }

    private void drawStick(
            Canvas canvas,
            float centerX,
            float centerY,
            float radius,
            float axisX,
            float axisY) {
        fillPaint.setColor(Color.argb(45, 225, 235, 245));
        canvas.drawCircle(centerX, centerY, radius, fillPaint);
        canvas.drawCircle(centerX, centerY, radius, strokePaint);
        fillPaint.setColor(Color.argb(135, 210, 225, 240));
        canvas.drawCircle(
                centerX + axisX * radius * 0.55f,
                centerY + axisY * radius * 0.55f,
                radius * 0.45f,
                fillPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event == null || geometry == null) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                return handlePointerDown(event, event.getActionIndex());
            case MotionEvent.ACTION_MOVE:
                return handleMove(event);
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                return handlePointerUp(event, event.getActionIndex());
            case MotionEvent.ACTION_CANCEL:
                releaseInput();
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    private boolean handlePointerDown(MotionEvent event, int pointerIndex) {
        int pointerId = event.getPointerId(pointerIndex);
        float x = event.getX(pointerIndex);
        float y = event.getY(pointerIndex);
        boolean handled = controller.onPointerDown(pointerId, x, y);
        if (handled) {
            requestDisallowInterceptTouchEvent(true);
            invalidate();
        }
        return handled;
    }

    private boolean handleMove(MotionEvent event) {
        boolean handled = controller.hasActivePointers();
        for (int i = 0; i < event.getPointerCount(); ++i) {
            if (controller.onPointerMove(
                    event.getPointerId(i), event.getX(i), event.getY(i))) {
                handled = true;
            }
        }
        if (handled) {
            invalidate();
        }
        return handled;
    }

    private boolean handlePointerUp(MotionEvent event, int pointerIndex) {
        boolean handled = controller.onPointerUp(event.getPointerId(pointerIndex));
        if (handled) {
            if (!controller.hasActivePointers()) {
                requestDisallowInterceptTouchEvent(false);
            }
            invalidate();
        }
        return handled;
    }

    public void releaseInput() {
        suppressButtonEvents = true;
        controller.cancelAll();
        suppressButtonEvents = false;
        for (int i = 0; i < buttonHeldDown.length; ++i) {
            cancelPendingButtonUp(i);
            releaseButtonImmediately(i);
        }
        if (!controller.hasActivePointers()) {
            requestDisallowInterceptTouchEvent(false);
        }
        invalidate();
    }

    void injectButton(int button, long holdMs) {
        if (button < 0 || button >= VirtualXInputGeometry.BUTTON_COUNT) {
            return;
        }
        cancelPendingButtonUp(button);
        buttonDownAt[button] = SystemClock.uptimeMillis();
        buttonHeldDown[button] = true;
        SDLControllerManager.virtualPadDown(BUTTON_KEYS[button]);
        scheduleButtonUp(button, Math.max(1, holdMs));
        invalidate();
    }

    private static native long nativeDpadReadCount(int direction);

    private void releaseDpadAfterGuestRead(int button) {
        final int direction = button - VirtualXInputGeometry.BUTTON_DPAD_UP;
        final long initialCount = dpadReadCountAtDown[direction];
        final long deadline = buttonDownAt[button] + DPAD_MAX_HOLD_MS;
        cancelPendingButtonUp(button);
        Runnable release = new Runnable() {
            @Override
            public void run() {
                // Give a quick tap one chance to appear in a guest XInput
                // sample. A held direction keeps its ordinary SDL behavior.
                long remaining = deadline - SystemClock.uptimeMillis();
                if (remaining > 0 && initialCount >= 0
                        && nativeDpadReadCount(direction) == initialCount) {
                    inputHandler.postDelayed(this, Math.min(remaining, DPAD_READ_CHECK_MS));
                    return;
                }
                pendingButtonUp[button] = null;
                releaseButtonImmediately(button);
                invalidate();
            }
        };
        pendingButtonUp[button] = release;
        release.run();
    }

    private void scheduleButtonUp(int button, long delayMs) {
        cancelPendingButtonUp(button);
        Runnable release = () -> {
            pendingButtonUp[button] = null;
            releaseButtonImmediately(button);
            invalidate();
        };
        pendingButtonUp[button] = release;
        if (delayMs <= 0) {
            release.run();
        } else {
            inputHandler.postDelayed(release, delayMs);
        }
    }

    private void cancelPendingButtonUp(int button) {
        Runnable pending = pendingButtonUp[button];
        if (pending != null) {
            inputHandler.removeCallbacks(pending);
            pendingButtonUp[button] = null;
        }
    }

    private void releaseButtonImmediately(int button) {
        if (!buttonHeldDown[button]) {
            return;
        }
        buttonHeldDown[button] = false;
        SDLControllerManager.virtualPadUp(BUTTON_KEYS[button]);
        if (Log.isLoggable(TAG, Log.INFO)) {
            Log.i(TAG, "button up index=" + button);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        releaseInput();
        super.onDetachedFromWindow();
    }

    private void requestDisallowInterceptTouchEvent(boolean disallow) {
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(disallow);
        }
    }
}
