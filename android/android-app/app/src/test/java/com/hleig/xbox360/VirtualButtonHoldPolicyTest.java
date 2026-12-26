package com.hleig.xbox360;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class VirtualButtonHoldPolicyTest {
    @Test
    public void faceButtonsSpanLowFrameRatePolling() {
        assertEquals(1200, VirtualButtonHoldPolicy.minimumHoldMs(
                VirtualXInputGeometry.BUTTON_A));
        assertEquals(1200, VirtualButtonHoldPolicy.minimumHoldMs(
                VirtualXInputGeometry.BUTTON_B));
    }

    @Test
    public void startAndBackUseLongerMenuPulse() {
        assertEquals(1200, VirtualButtonHoldPolicy.minimumHoldMs(
                VirtualXInputGeometry.BUTTON_START));
        assertEquals(1000, VirtualButtonHoldPolicy.minimumHoldMs(
                VirtualXInputGeometry.BUTTON_BACK));
    }

    @Test
    public void remainingHoldNeverUnderflows() {
        assertEquals(1200, VirtualButtonHoldPolicy.remainingHoldMs(
                VirtualXInputGeometry.BUTTON_START, 0));
        assertEquals(700, VirtualButtonHoldPolicy.remainingHoldMs(
                VirtualXInputGeometry.BUTTON_START, 500));
        assertEquals(1200, VirtualButtonHoldPolicy.remainingHoldMs(
                VirtualXInputGeometry.BUTTON_A, -1));
        assertEquals(0, VirtualButtonHoldPolicy.remainingHoldMs(
                VirtualXInputGeometry.BUTTON_START, 1200));
    }
}
