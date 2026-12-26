package com.hleig.xbox360;

/**
 * Android lifecycle decisions kept independent from framework classes so the
 * power policy can be tested on the JVM.
 */
final class PowerLifecycleStateMachine {
    enum State {
        STARTUP_PENDING,
        STARTUP_REJECTED,
        NATIVE_READY,
        FOREGROUND,
        BACKGROUND_GRACE,
        TERMINATING,
        DESTROYED
    }

    static final class BackgroundGrace {
        final boolean scheduled;
        final long delayMs;

        private BackgroundGrace(boolean scheduled, long delayMs) {
            this.scheduled = scheduled;
            this.delayMs = delayMs;
        }

        static BackgroundGrace none() {
            return new BackgroundGrace(false, 0);
        }
    }

    private State state = State.STARTUP_PENDING;
    private long backgroundDeadlineDelayMs;

    PowerSafetyPolicy.Decision preflight(
            int batteryPercent, int batteryTemperatureTenthsC) {
        require(State.STARTUP_PENDING);
        PowerSafetyPolicy.Decision decision = PowerSafetyPolicy.evaluate(
                batteryPercent, batteryTemperatureTenthsC);
        state = decision.isAllowed()
                ? State.NATIVE_READY
                : State.STARTUP_REJECTED;
        return decision;
    }

    boolean canInitializeNative() {
        return state == State.NATIVE_READY
                || state == State.FOREGROUND
                || state == State.BACKGROUND_GRACE;
    }

    boolean canEnterForeground() {
        return state == State.NATIVE_READY
                || state == State.FOREGROUND
                || state == State.BACKGROUND_GRACE;
    }

    PowerSafetyPolicy.Decision enterForeground(
            int batteryPercent, int batteryTemperatureTenthsC) {
        if (state == State.STARTUP_REJECTED
                || state == State.TERMINATING
                || state == State.DESTROYED) {
            return PowerSafetyPolicy.evaluate(
                    batteryPercent, batteryTemperatureTenthsC);
        }
        PowerSafetyPolicy.Decision decision = PowerSafetyPolicy.evaluate(
                batteryPercent, batteryTemperatureTenthsC);
        backgroundDeadlineDelayMs = 0;
        state = decision.isAllowed()
                ? State.FOREGROUND
                : State.TERMINATING;
        return decision;
    }

    BackgroundGrace enterBackground(boolean screenInteractive) {
        if (state != State.FOREGROUND) {
            return BackgroundGrace.none();
        }
        backgroundDeadlineDelayMs =
                PowerSafetyPolicy.backgroundShutdownDelayMs(screenInteractive);
        state = State.BACKGROUND_GRACE;
        return new BackgroundGrace(true, backgroundDeadlineDelayMs);
    }

    boolean backgroundTimeoutElapsed() {
        if (state != State.BACKGROUND_GRACE) {
            return false;
        }
        backgroundDeadlineDelayMs = 0;
        state = State.TERMINATING;
        return true;
    }

    void unsafePower() {
        backgroundDeadlineDelayMs = 0;
        if (state != State.DESTROYED) {
            state = State.TERMINATING;
        }
    }

    void destroy() {
        backgroundDeadlineDelayMs = 0;
        state = State.DESTROYED;
    }

    boolean shouldKeepScreenOn() {
        return state == State.FOREGROUND;
    }

    boolean shouldTerminateTask() {
        return state == State.TERMINATING;
    }

    State state() {
        return state;
    }

    private void require(State expected) {
        if (state != expected) {
            throw new IllegalStateException(
                    "Expected " + expected + " but was " + state);
        }
    }
}
