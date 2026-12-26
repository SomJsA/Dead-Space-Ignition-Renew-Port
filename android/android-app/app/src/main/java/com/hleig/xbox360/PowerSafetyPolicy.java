package com.hleig.xbox360;

/** Pure power-safety thresholds and lifecycle timing policy. */
final class PowerSafetyPolicy {
    static final int STOP_BATTERY_PERCENT = 5;
    static final int MAX_BATTERY_TEMPERATURE_TENTHS_C = 450;
    static final long SCREEN_OFF_SHUTDOWN_DELAY_MS = 5000;
    static final long BACKGROUND_SHUTDOWN_DELAY_MS = 30000;

    enum Limit {
        NONE,
        LOW_BATTERY,
        HIGH_TEMPERATURE
    }

    static final class Decision {
        final Limit limit;
        final int batteryPercent;
        final int batteryTemperatureTenthsC;

        private Decision(
                Limit limit, int batteryPercent, int batteryTemperatureTenthsC) {
            this.limit = limit;
            this.batteryPercent = batteryPercent;
            this.batteryTemperatureTenthsC = batteryTemperatureTenthsC;
        }

        boolean isAllowed() {
            return limit == Limit.NONE;
        }
    }

    private PowerSafetyPolicy() {}

    static Decision evaluate(int batteryPercent, int batteryTemperatureTenthsC) {
        if (batteryPercent >= 0 && batteryPercent <= STOP_BATTERY_PERCENT) {
            return new Decision(
                    Limit.LOW_BATTERY, batteryPercent, batteryTemperatureTenthsC);
        }
        if (batteryTemperatureTenthsC >= MAX_BATTERY_TEMPERATURE_TENTHS_C) {
            return new Decision(
                    Limit.HIGH_TEMPERATURE, batteryPercent, batteryTemperatureTenthsC);
        }
        return new Decision(
                Limit.NONE, batteryPercent, batteryTemperatureTenthsC);
    }

    static long backgroundShutdownDelayMs(boolean screenInteractive) {
        return screenInteractive
                ? BACKGROUND_SHUTDOWN_DELAY_MS
                : SCREEN_OFF_SHUTDOWN_DELAY_MS;
    }
}
