package com.hleig.xbox360;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.InputDevice;
import android.widget.CheckBox;
import android.widget.LinearLayout;

/** Output is opt-in for the phone and independent of the attached pad. */
public final class ControllerFeedback {
    private static final String PAD = "controller_vibration";
    private static final String DEVICE = "device_vibration";
    private static final int PULSE_MS = 42;
    private static final int MIN_INTERVAL_MS = 100;
    private final Context context;
    private long previousPulse;

    public ControllerFeedback(Context context) {
        this.context = context.getApplicationContext();
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("controller_feedback", Context.MODE_PRIVATE);
    }

    public static boolean controllerVibrationEnabled(Context context) {
        return preferences(context).getBoolean(PAD, true);
    }

    public static boolean deviceVibrationEnabled(Context context) {
        return preferences(context).getBoolean(DEVICE, false);
    }

    public static void addControls(LinearLayout panel, int color) {
        Context context = panel.getContext();
        addChoice(panel, color, R.string.controller_vibration, PAD,
                controllerVibrationEnabled(context));
        addChoice(panel, color, R.string.device_vibration, DEVICE,
                deviceVibrationEnabled(context));
    }

    private static void addChoice(LinearLayout panel, int color, int label,
                                  String key, boolean enabled) {
        CheckBox box = new CheckBox(panel.getContext());
        box.setText(label);
        box.setTextColor(color);
        box.setChecked(enabled);
        box.setOnCheckedChangeListener((view, value) ->
                preferences(view.getContext()).edit().putBoolean(key, value).apply());
        panel.addView(box, new LinearLayout.LayoutParams(-1, -2));
    }

    public synchronized void pulse(int inputDeviceId) {
        long now = SystemClock.uptimeMillis();
        if (now - previousPulse < MIN_INTERVAL_MS) return;
        previousPulse = now;
        if (inputDeviceId >= 0 && controllerVibrationEnabled(context)) {
            InputDevice pad = InputDevice.getDevice(inputDeviceId);
            if (pad != null && !pad.isVirtual()
                    && (pad.supportsSource(android.view.InputDevice.SOURCE_GAMEPAD)
                    || pad.supportsSource(android.view.InputDevice.SOURCE_JOYSTICK))) {
                vibrate(Build.VERSION.SDK_INT >= 31
                        ? pad.getVibratorManager().getDefaultVibrator() : pad.getVibrator());
            }
        }
        if (deviceVibrationEnabled(context)) {
            vibrate(context.getSystemService(Vibrator.class));
        }
    }

    private static void vibrate(Vibrator vibrator) {
        if (vibrator == null || !vibrator.hasVibrator()) return;
        vibrator.vibrate(VibrationEffect.createOneShot(PULSE_MS,
                VibrationEffect.DEFAULT_AMPLITUDE));
    }
}
