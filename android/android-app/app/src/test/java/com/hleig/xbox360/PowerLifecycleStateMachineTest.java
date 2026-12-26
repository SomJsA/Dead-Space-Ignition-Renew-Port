package com.hleig.xbox360;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class PowerLifecycleStateMachineTest {
    @Test
    public void fivePercentRejectsBeforeNativeInitialization() {
        PowerLifecycleStateMachine machine = new PowerLifecycleStateMachine();

        PowerSafetyPolicy.Decision decision = machine.preflight(5, 250);

        assertEquals(PowerSafetyPolicy.Limit.LOW_BATTERY, decision.limit);
        assertEquals(
                PowerLifecycleStateMachine.State.STARTUP_REJECTED,
                machine.state());
        assertFalse(machine.canInitializeNative());
        assertFalse(machine.canEnterForeground());
        assertFalse(machine.shouldKeepScreenOn());
    }

    @Test
    public void sixPercentAndBelowFortyFiveCAllowsLaunch() {
        PowerLifecycleStateMachine machine = new PowerLifecycleStateMachine();

        PowerSafetyPolicy.Decision decision = machine.preflight(6, 449);

        assertTrue(decision.isAllowed());
        assertTrue(machine.canInitializeNative());
    }

    @Test
    public void fortyFiveCRejectsBeforeNativeInitialization() {
        PowerLifecycleStateMachine machine = new PowerLifecycleStateMachine();

        PowerSafetyPolicy.Decision decision = machine.preflight(80, 450);

        assertEquals(PowerSafetyPolicy.Limit.HIGH_TEMPERATURE, decision.limit);
        assertFalse(machine.canInitializeNative());
    }

    @Test
    public void rejectedStartupCannotBecomeForegroundIfSensorReadIsMissing() {
        PowerLifecycleStateMachine machine = new PowerLifecycleStateMachine();
        machine.preflight(4, 250);

        machine.enterForeground(-1, -1);

        assertEquals(
                PowerLifecycleStateMachine.State.STARTUP_REJECTED,
                machine.state());
        assertFalse(machine.canInitializeNative());
        assertFalse(machine.shouldKeepScreenOn());
    }

    @Test
    public void foregroundKeepsScreenOnAndScreenOffUsesFiveSecondGrace() {
        PowerLifecycleStateMachine machine = readyMachine(70, 250);

        assertTrue(machine.enterForeground(70, 250).isAllowed());
        assertTrue(machine.shouldKeepScreenOn());

        PowerLifecycleStateMachine.BackgroundGrace grace =
                machine.enterBackground(false);

        assertTrue(grace.scheduled);
        assertEquals(5000, grace.delayMs);
        assertFalse(machine.shouldKeepScreenOn());
        assertEquals(
                PowerLifecycleStateMachine.State.BACKGROUND_GRACE,
                machine.state());
    }

    @Test
    public void ordinaryBackgroundUsesThirtySecondGraceAndResumeCancelsIt() {
        PowerLifecycleStateMachine machine = readyMachine(70, 250);
        machine.enterForeground(70, 250);

        PowerLifecycleStateMachine.BackgroundGrace grace =
                machine.enterBackground(true);
        assertTrue(grace.scheduled);
        assertEquals(30000, grace.delayMs);

        machine.enterForeground(70, 250);

        assertEquals(PowerLifecycleStateMachine.State.FOREGROUND, machine.state());
        assertFalse(machine.backgroundTimeoutElapsed());
        assertTrue(machine.shouldKeepScreenOn());
    }

    @Test
    public void backgroundDeadlineTerminatesExactlyOnce() {
        PowerLifecycleStateMachine machine = readyMachine(70, 250);
        machine.enterForeground(70, 250);
        machine.enterBackground(false);

        assertTrue(machine.backgroundTimeoutElapsed());
        assertTrue(machine.shouldTerminateTask());
        assertFalse(machine.backgroundTimeoutElapsed());
    }

    @Test
    public void unsafeRunningPowerTerminatesAndReleasesKeepScreenOn() {
        PowerLifecycleStateMachine machine = readyMachine(70, 250);
        machine.enterForeground(70, 250);

        machine.unsafePower();

        assertTrue(machine.shouldTerminateTask());
        assertFalse(machine.shouldKeepScreenOn());
    }

    @Test
    public void fivePercentStopsAnAlreadyForegroundTitle() {
        PowerLifecycleStateMachine machine = readyMachine(10, 250);

        PowerSafetyPolicy.Decision decision = machine.enterForeground(5, 250);

        assertEquals(PowerSafetyPolicy.Limit.LOW_BATTERY, decision.limit);
        assertEquals(PowerLifecycleStateMachine.State.TERMINATING, machine.state());
        assertTrue(machine.shouldTerminateTask());
        assertFalse(machine.canEnterForeground());
    }

    private static PowerLifecycleStateMachine readyMachine(
            int batteryPercent, int batteryTemperatureTenthsC) {
        PowerLifecycleStateMachine machine = new PowerLifecycleStateMachine();
        assertTrue(machine.preflight(
                batteryPercent, batteryTemperatureTenthsC).isAllowed());
        return machine;
    }
}
