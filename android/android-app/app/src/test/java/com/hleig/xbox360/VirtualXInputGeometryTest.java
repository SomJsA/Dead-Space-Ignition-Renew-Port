package com.hleig.xbox360;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class VirtualXInputGeometryTest {
    @Test
    public void dpadButtonsCaptureTheirOwnDirectionAboveTheLeftStick() {
        VirtualXInputGeometry geometry = VirtualXInputGeometry.forSurface(1920, 1200, 1);
        VirtualXInputGeometry.Stick stick = geometry.leftStick();
        for (int index = VirtualXInputGeometry.BUTTON_DPAD_UP;
                index <= VirtualXInputGeometry.BUTTON_DPAD_RIGHT; ++index) {
            VirtualXInputGeometry.Button direction = geometry.button(index);
            assertTrue(direction.centerY() < stick.centerY());
            assertFalse(stick.contains(direction.centerX(), direction.centerY()));
            assertEquals(index, geometry.hitButton(direction.centerX(), direction.centerY()));
            assertEquals(0, VirtualButtonHoldPolicy.remainingHoldMs(index, 0));
        }
    }

    @Test
    public void tabletLandscapeUsesTwoHandedBottomBandAnchors() {
        VirtualXInputGeometry geometry = VirtualXInputGeometry.forSurface(
                1920, 1172, 1);

        VirtualXInputGeometry.Stick left = geometry.leftStick();
        VirtualXInputGeometry.Stick right = geometry.rightStick();
        VirtualXInputGeometry.Button a =
                geometry.button(VirtualXInputGeometry.BUTTON_A);
        VirtualXInputGeometry.Button b =
                geometry.button(VirtualXInputGeometry.BUTTON_B);
        VirtualXInputGeometry.Button x =
                geometry.button(VirtualXInputGeometry.BUTTON_X);
        VirtualXInputGeometry.Button y =
                geometry.button(VirtualXInputGeometry.BUTTON_Y);

        assertTrue(geometry.isLandscape());
        assertTrue(left.centerX() < 1920 * 0.30f);
        assertTrue(right.centerX() > 1920 * 0.60f);
        assertTrue(left.centerY() > 1172 * 0.75f);
        assertTrue(right.centerY() > 1172 * 0.75f);
        assertTrue(a.centerX() > right.centerX());
        assertTrue(a.centerX() + a.radius() <= 1920);
        assertTrue(a.centerY() > 1172 * 0.75f);
        assertTrue(y.centerY() < a.centerY());
        assertTrue(x.centerX() < b.centerX());
        assertTrue(a.centerY() > x.centerY());
        assertTrue(y.centerY() < b.centerY());
    }

    @Test
    public void buttonDiamondDoesNotOverlapAtTabletDensity() {
        VirtualXInputGeometry geometry = VirtualXInputGeometry.forSurface(
                1920, 1172, 0);
        VirtualXInputGeometry.Button a =
                geometry.button(VirtualXInputGeometry.BUTTON_A);
        VirtualXInputGeometry.Button b =
                geometry.button(VirtualXInputGeometry.BUTTON_B);
        VirtualXInputGeometry.Button x =
                geometry.button(VirtualXInputGeometry.BUTTON_X);
        VirtualXInputGeometry.Button y =
                geometry.button(VirtualXInputGeometry.BUTTON_Y);

        assertTrue(distance(a, x) > a.radius() + x.radius());
        assertTrue(distance(x, y) > x.radius() + y.radius());
        assertTrue(distance(y, b) > y.radius() + b.radius());
        assertTrue(distance(b, a) > b.radius() + a.radius());
    }

    @Test
    public void differentLandscapeAspectsKeepControlsInAReachBand() {
        VirtualXInputGeometry wide = VirtualXInputGeometry.forSurface(
                2400, 1080, 0);
        VirtualXInputGeometry tablet = VirtualXInputGeometry.forSurface(
                1600, 1200, 0);

        assertTrue(wide.leftStick().centerX() > 2400 * 0.10f);
        assertTrue(wide.rightStick().centerX() < 2400 * 0.90f);
        assertTrue(tablet.leftStick().centerX() < 1600 * 0.30f);
        assertTrue(tablet.rightStick().centerX() > 1600 * 0.60f);
        assertTrue(tablet.button(VirtualXInputGeometry.BUTTON_A).centerX()
                <= 1600);
    }

    @Test
    public void portraitTransientStillKeepsTheControllerHorizontal() {
        VirtualXInputGeometry geometry = VirtualXInputGeometry.forSurface(
                1200, 1920, 3);

        assertFalse(geometry.isLandscape());
        assertTrue(geometry.rightStick().centerX()
                > geometry.leftStick().centerX());
        assertTrue(geometry.button(VirtualXInputGeometry.BUTTON_START).centerX()
                > geometry.button(VirtualXInputGeometry.BUTTON_BACK).centerX());
    }

    @Test
    public void localCoordinatesIgnorePostRotationTransforms() {
        VirtualXInputGeometry normal = VirtualXInputGeometry.forSurface(
                1920, 1172, 0);
        VirtualXInputGeometry reverse = VirtualXInputGeometry.forSurface(
                1920, 1172, 2);

        assertEquals(normal.leftStick().centerX(), reverse.leftStick().centerX(), 0.0f);
        assertEquals(normal.leftStick().centerY(), reverse.leftStick().centerY(), 0.0f);
        assertEquals(normal.button(VirtualXInputGeometry.BUTTON_A).centerX(),
                reverse.button(VirtualXInputGeometry.BUTTON_A).centerX(), 0.0f);
        assertEquals(3, VirtualXInputGeometry.normalizeRotation(-1));
        assertEquals(1, VirtualXInputGeometry.normalizeRotation(5));
    }

    @Test
    public void stickHasRadialDeadZoneAndSaturatesAtUnitCircle() {
        VirtualXInputGeometry geometry = VirtualXInputGeometry.forSurface(
                1920, 1172, 0);
        VirtualXInputGeometry.Stick stick = geometry.leftStick();
        float[] axes = new float[2];

        stick.writeAxes(stick.centerX(), stick.centerY(), axes);
        assertEquals(0.0f, axes[0], 0.0f);
        assertEquals(0.0f, axes[1], 0.0f);

        stick.writeAxes(
                stick.centerX() + stick.radius() * 0.10f,
                stick.centerY(),
                axes);
        assertEquals(0.0f, axes[0], 0.0f);
        assertEquals(0.0f, axes[1], 0.0f);

        stick.writeAxes(
                stick.centerX() + stick.radius() * 0.50f,
                stick.centerY(),
                axes);
        assertTrue(axes[0] > 0.0f);
        assertEquals(0.0f, axes[1], 0.0001f);

        stick.writeAxes(
                stick.centerX() + stick.radius() * 3.0f,
                stick.centerY() + stick.radius() * 3.0f,
                axes);
        assertEquals(1.0f, (float) Math.hypot(axes[0], axes[1]), 0.0001f);
    }

    @Test
    public void touchCaptureExtendsPastTheVisibleStickAndButton() {
        VirtualXInputGeometry geometry = VirtualXInputGeometry.forSurface(
                1920, 1172, 0);
        VirtualXInputGeometry.Stick stick = geometry.leftStick();
        VirtualXInputGeometry.Button a =
                geometry.button(VirtualXInputGeometry.BUTTON_A);

        assertTrue(stick.contains(
                stick.centerX() + stick.radius() * 1.30f,
                stick.centerY()));
        assertFalse(stick.contains(
                stick.centerX() + stick.radius() * 1.50f,
                stick.centerY()));
        assertTrue(a.contains(
                a.centerX() + a.radius() * 1.10f,
                a.centerY()));
    }

    @Test
    public void overlappingExpandedButtonsChooseTheNearestCenter() {
        VirtualXInputGeometry geometry = VirtualXInputGeometry.forSurface(
                1920, 1172, 0);
        VirtualXInputGeometry.Button a =
                geometry.button(VirtualXInputGeometry.BUTTON_A);
        VirtualXInputGeometry.Button x =
                geometry.button(VirtualXInputGeometry.BUTTON_X);
        float xPosition = x.centerX()
                + (a.centerX() - x.centerX()) * 0.52f;
        float yPosition = x.centerY()
                + (a.centerY() - x.centerY()) * 0.52f;

        assertEquals(
                VirtualXInputGeometry.BUTTON_A,
                geometry.hitButton(xPosition, yPosition));
    }

    private static float distance(
            VirtualXInputGeometry.Button first,
            VirtualXInputGeometry.Button second) {
        float dx = first.centerX() - second.centerX();
        float dy = first.centerY() - second.centerY();
        return (float) Math.hypot(dx, dy);
    }
}
