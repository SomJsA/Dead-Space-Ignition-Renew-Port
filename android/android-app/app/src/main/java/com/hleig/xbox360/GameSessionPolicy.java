package com.hleig.xbox360;

/** Pure policy rules shared by launcher and game lifecycle code. */
final class GameSessionPolicy {
    static final int STOP_BATTERY_PERCENT = 5;
    static final int MAX_BATTERY_TEMPERATURE_TENTHS_C = 450;
    static final long SCREEN_OFF_SHUTDOWN_DELAY_MS = 5000;
    static final long BACKGROUND_SHUTDOWN_DELAY_MS = 30000;

    private GameSessionPolicy() {}

    static boolean atBatteryLimit(int percent) {
        return percent >= 0 && percent <= STOP_BATTERY_PERCENT;
    }

    static boolean atTemperatureLimit(int tenthsCelsius) {
        return tenthsCelsius >= MAX_BATTERY_TEMPERATURE_TENTHS_C;
    }

    static boolean canStart(int percent, int tenthsCelsius) {
        return !atBatteryLimit(percent) && !atTemperatureLimit(tenthsCelsius);
    }

    static boolean canContinue(int percent, int tenthsCelsius) {
        return canStart(percent, tenthsCelsius);
    }

    static long backgroundShutdownDelayMs(boolean screenInteractive) {
        return screenInteractive
                ? BACKGROUND_SHUTDOWN_DELAY_MS
                : SCREEN_OFF_SHUTDOWN_DELAY_MS;
    }

    static boolean shouldKeepScreenOn(boolean resumed, boolean safeToContinue) {
        return resumed && safeToContinue;
    }
}
