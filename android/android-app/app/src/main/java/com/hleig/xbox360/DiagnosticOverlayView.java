package com.hleig.xbox360;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.TextView;
import java.util.Locale;

/** Compact, non-interactive performance overlay for the SDL surface. */
final class DiagnosticOverlayView extends TextView implements FrameDiagnosticsOverlay {
    private static final long UPDATE_INTERVAL_MS = 500;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final FrameStats stats = new FrameStats();
    private int batteryPercent = -1;
    private int batteryTemperatureTenthsC = -1;

    private final Runnable update = new Runnable() {
        @Override
        public void run() {
            pollNative();
            render(stats.snapshot());
            handler.postDelayed(this, UPDATE_INTERVAL_MS);
        }
    };

    DiagnosticOverlayView(Context context) {
        super(context);
        setTextColor(Color.rgb(150, 229, 255));
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        setTypeface(Typeface.MONOSPACE);
        setGravity(Gravity.START);
        setIncludeFontPadding(false);
        setPadding(dp(10), dp(8), dp(10), dp(8));
        setBackground(background());
        setClickable(false);
        setFocusable(false);
        setFocusableInTouchMode(false);
        render(stats.snapshot());
    }

    void start() {
        handler.removeCallbacks(update);
        handler.post(update);
    }

    void stop() {
        handler.removeCallbacks(update);
    }

    void setPowerStatus(int percent, int temperatureTenthsC) {
        batteryPercent = percent;
        batteryTemperatureTenthsC = temperatureTenthsC;
    }

    private void pollNative() {
        FrameStatsBridge.refresh(stats);
    }

    @Override
    public void render(FrameStats.Snapshot snapshot) {
        if (snapshot.sampleCount == 0) {
            setText(String.format(
                    Locale.US,
                    "HLEIG DIAG\n"
                            + "%s\n"
                            + "%s | input %d ms",
                    FrameStatsBridge.isAvailable()
                            ? "waiting for guest present..."
                            : "native frame metrics unavailable",
                    powerLabel(),
                    VirtualButtonHoldPolicy.minimumHoldMs(
                            VirtualXInputGeometry.BUTTON_START)));
            return;
        }
        FrameStats.FrameSample latest = snapshot.latest;
        FrameStats.DurationSummary intervals = snapshot.presentIntervals;
        FrameStats.DurationSummary presents = snapshot.presentApiTimes;
        double currentFps = latest.presentIntervalUs > 0
                ? 1_000_000.0 / latest.presentIntervalUs
                : 0.0;
        double minimumFps = intervals.maxUs > 0
                ? 1_000_000.0 / intervals.maxUs
                : 0.0;
        String power = powerLabel();
        String nativeState = String.format(
                Locale.US,
                "seq %d | %dx%d | guest %s/%d | present 0x%X",
                latest.sequence,
                latest.surfaceWidth,
                latest.surfaceHeight,
                latest.guestOutputValid ? "ok" : "none",
                latest.guestOutputMailbox,
                latest.presentResult);
        setText(String.format(
                Locale.US,
                "HLEIG DIAG\n"
                        + "FPS %.1f  low %.1f  avg %.1f\n"
                        + "frame %.1f ms  p95 %.1f  max %.1f\n"
                        + "present avg %.2f  p95 %.2f  max %.2f ms\n"
                        + "%s\n"
                        + "%s | host movie %s\n"
                        + "input A/Start %d ms",
                currentFps,
                minimumFps,
                intervals.averageFps(),
                latest.presentIntervalUs / 1000.0,
                intervals.p95Us / 1000.0,
                intervals.maxUs / 1000.0,
                presents.avgUs / 1000.0,
                presents.p95Us / 1000.0,
                presents.maxUs / 1000.0,
                nativeState,
                power,
                HostMovieBridge.isHostMovieEnabled()
                        ? Integer.toString(HostMovieBridge.getStateForNative())
                        : "off",
                VirtualButtonHoldPolicy.minimumHoldMs(
                        VirtualXInputGeometry.BUTTON_START)));
    }

    private String powerLabel() {
        return batteryTemperatureTenthsC < 0
                ? "power --"
                : String.format(
                        Locale.US,
                        "%d%% %.1fC",
                        batteryPercent,
                        batteryTemperatureTenthsC / 10.0);
    }

    private GradientDrawable background() {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(Color.argb(205, 4, 12, 18));
        drawable.setStroke(dp(1), Color.argb(190, 72, 180, 214));
        drawable.setCornerRadius(dp(6));
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
