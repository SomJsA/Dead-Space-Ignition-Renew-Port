package com.hleig.xbox360;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class GameSessionPolicyTest {
    @Test
    public void startupIsBlockedAtFivePercentOrFortyFiveCelsius() {
        assertFalse(GameSessionPolicy.canStart(5, 449));
        assertFalse(GameSessionPolicy.canStart(6, 450));
        assertTrue(GameSessionPolicy.canStart(6, 449));
    }

    @Test
    public void unknownPowerReadingsDoNotCreateFalseSafetyBlocks() {
        assertTrue(GameSessionPolicy.canStart(-1, -1));
        assertTrue(GameSessionPolicy.canContinue(-1, -1));
    }

    @Test
    public void runningSessionUsesSameSafetyBoundaries() {
        assertFalse(GameSessionPolicy.canContinue(5, 300));
        assertFalse(GameSessionPolicy.canContinue(50, 450));
        assertTrue(GameSessionPolicy.canContinue(6, 449));
    }

    @Test
    public void backgroundDelayDependsOnScreenState() {
        assertEquals(GameSessionPolicy.SCREEN_OFF_SHUTDOWN_DELAY_MS,
                GameSessionPolicy.backgroundShutdownDelayMs(false));
        assertEquals(GameSessionPolicy.BACKGROUND_SHUTDOWN_DELAY_MS,
                GameSessionPolicy.backgroundShutdownDelayMs(true));
    }

    @Test
    public void keepScreenOnRequiresAForegroundSafeSession() {
        assertTrue(GameSessionPolicy.shouldKeepScreenOn(true, true));
        assertFalse(GameSessionPolicy.shouldKeepScreenOn(false, true));
        assertFalse(GameSessionPolicy.shouldKeepScreenOn(true, false));
    }
}
