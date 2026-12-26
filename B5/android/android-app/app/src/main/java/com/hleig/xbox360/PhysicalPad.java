package com.hleig.xbox360;

import android.hardware.input.InputManager;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.util.SparseBooleanArray;

import org.libsdl.app.SDLControllerManager;

/** Route physical input to the same first-player slot as the existing touch overlay. */
final class PhysicalPad implements InputManager.InputDeviceListener {
    private final DeadSpaceIgnitionActivity activity;
    private final ControllerFeedback feedback;
    private final SparseBooleanArray pressed = new SparseBooleanArray();
    private int device = -1;
    private int hatX;
    private int hatY;
    private boolean movieConfirm;
    private boolean rightTrigger;
    private boolean leftTrigger;

    PhysicalPad(DeadSpaceIgnitionActivity activity) {
        this.activity = activity;
        feedback = new ControllerFeedback(activity);
    }

    private boolean accepts(InputDevice pad) {
        return pad != null && !pad.isVirtual()
                && (pad.supportsSource(InputDevice.SOURCE_GAMEPAD)
                || pad.supportsSource(InputDevice.SOURCE_JOYSTICK));
    }

    boolean key(KeyEvent event) {
        if (!accepts(event.getDevice())) return false;
        int key = event.getKeyCode();
        if (!KeyEvent.isGamepadButton(key) &&
                (key < KeyEvent.KEYCODE_DPAD_UP || key > KeyEvent.KEYCODE_DPAD_RIGHT)) return false;
        if (device != -1 && device != event.getDeviceId()) return true;
        if (event.getAction() != KeyEvent.ACTION_DOWN && event.getAction() != KeyEvent.ACTION_UP)
            return true;
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        if (down && event.getRepeatCount() > 0) return true;
        if (key == KeyEvent.KEYCODE_BUTTON_MODE) {
            if (down) {
                clear();
                CampaignAssistant.toggle(activity);
            }
            return true;
        }
        if (CampaignAssistant.handlePad(activity, event)) return true;
        if (down) device = event.getDeviceId();
        if (key == KeyEvent.KEYCODE_BUTTON_A && (movieConfirm ||
                (down && HostMovieBridge.requestControllerSkip(activity)))) {
            movieConfirm = down;
            return true;
        }
        if (key == KeyEvent.KEYCODE_BUTTON_L2 || key == KeyEvent.KEYCODE_BUTTON_R2) {
            trigger(key == KeyEvent.KEYCODE_BUTTON_L2, down ? 1 : 0);
            return true;
        }
        button(key, down);
        return true;
    }

    private void button(int key, boolean down) {
        if (pressed.get(key) == down) return;
        if (down) {
            pressed.put(key, true);
            SDLControllerManager.virtualPadDown(key);
            if (key == KeyEvent.KEYCODE_BUTTON_A || key == KeyEvent.KEYCODE_BUTTON_X
                    || key == KeyEvent.KEYCODE_BUTTON_Y || key == KeyEvent.KEYCODE_BUTTON_B) {
                feedback.pulse(device);
            }
        } else {
            pressed.delete(key);
            SDLControllerManager.virtualPadUp(key);
        }
    }

    private void trigger(boolean left, float amount) {
        boolean active = amount > .55f;
        if (left) {
            if (active && !leftTrigger) feedback.pulse(device);
            leftTrigger = active;
        } else {
            if (active && !rightTrigger) feedback.pulse(device);
            rightTrigger = active;
        }
        SDLControllerManager.virtualJoy(left ? 4 : 5, amount * 2 - 1);
    }

    boolean motion(MotionEvent event) {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK) || !accepts(event.getDevice())) return false;
        if (event.getActionMasked() != MotionEvent.ACTION_MOVE
                || (device != -1 && device != event.getDeviceId())) return true;
        if (CampaignAssistant.expanded(activity)) return true;
        float x = axis(event, MotionEvent.AXIS_X), y = axis(event, MotionEvent.AXIS_Y);
        float rx = axis(event, MotionEvent.AXIS_Z), ry = axis(event, MotionEvent.AXIS_RZ);
        float l = Math.max(axis(event, MotionEvent.AXIS_LTRIGGER), axis(event, MotionEvent.AXIS_BRAKE));
        float r = Math.max(axis(event, MotionEvent.AXIS_RTRIGGER), axis(event, MotionEvent.AXIS_GAS));
        int hx = Math.round(event.getAxisValue(MotionEvent.AXIS_HAT_X));
        int hy = Math.round(event.getAxisValue(MotionEvent.AXIS_HAT_Y));
        if (device == -1 && x == 0 && y == 0 && rx == 0 && ry == 0 && l == 0 && r == 0
                && hx == 0 && hy == 0) return true;
        device = event.getDeviceId();
        SDLControllerManager.virtualJoy(0, x);
        SDLControllerManager.virtualJoy(1, y);
        SDLControllerManager.virtualJoy(2, rx);
        SDLControllerManager.virtualJoy(3, ry);
        if (event.getDevice().getMotionRange(MotionEvent.AXIS_LTRIGGER) != null
                || event.getDevice().getMotionRange(MotionEvent.AXIS_BRAKE) != null) trigger(true, l);
        if (event.getDevice().getMotionRange(MotionEvent.AXIS_RTRIGGER) != null
                || event.getDevice().getMotionRange(MotionEvent.AXIS_GAS) != null) trigger(false, r);
        if (hx != hatX || hy != hatY) {
            SDLControllerManager.virtualHat(hx, hy);
            hatX = hx;
            hatY = hy;
        }
        return true;
    }

    private float axis(MotionEvent event, int axis) {
        InputDevice.MotionRange range = event.getDevice().getMotionRange(axis, event.getSource());
        if (range == null) return 0;
        float value = event.getAxisValue(axis);
        return Math.abs(value) <= Math.max(.12f, range.getFlat()) ? 0 : value;
    }

    void clear() {
        if (device == -1) return;
        for (int i = 0; i < pressed.size(); i++) SDLControllerManager.virtualPadUp(pressed.keyAt(i));
        pressed.clear();
        SDLControllerManager.virtualHat(0, 0);
        for (int axis = 0; axis < 6; axis++) SDLControllerManager.virtualJoy(axis, axis < 4 ? 0 : -1);
        leftTrigger = rightTrigger = movieConfirm = false;
        hatX = hatY = 0;
        device = -1;
    }

    @Override public void onInputDeviceAdded(int id) {}
    @Override public void onInputDeviceChanged(int id) { if (device == id) clear(); }
    @Override public void onInputDeviceRemoved(int id) { if (device == id) clear(); }
}
