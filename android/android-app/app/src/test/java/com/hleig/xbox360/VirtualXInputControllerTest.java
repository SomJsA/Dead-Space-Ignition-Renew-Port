package com.hleig.xbox360;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Test;

public final class VirtualXInputControllerTest {
    private VirtualXInputGeometry geometry;
    private EventRecorder events;
    private VirtualXInputController controller;

    @Before
    public void setUp() {
        geometry = VirtualXInputGeometry.forSurface(1920, 1172, 0);
        events = new EventRecorder();
        controller = new VirtualXInputController(events);
        controller.setGeometry(geometry);
    }

    @Test
    public void twoSticksAndTwoFaceButtonsCanBeHeldAtOnce() {
        VirtualXInputGeometry.Button a =
                geometry.button(VirtualXInputGeometry.BUTTON_A);
        VirtualXInputGeometry.Button b =
                geometry.button(VirtualXInputGeometry.BUTTON_B);

        assertTrue(controller.onPointerDown(
                10, a.centerX(), a.centerY()));
        assertTrue(controller.onPointerDown(
                11, b.centerX(), b.centerY()));
        assertTrue(controller.onPointerDown(
                12,
                geometry.leftStick().centerX(),
                geometry.leftStick().centerY()));
        assertTrue(controller.onPointerDown(
                13,
                geometry.rightStick().centerX(),
                geometry.rightStick().centerY()));

        assertTrue(controller.isButtonPressed(VirtualXInputGeometry.BUTTON_A));
        assertTrue(controller.isButtonPressed(VirtualXInputGeometry.BUTTON_B));
        assertTrue(controller.hasActivePointers());

        controller.onPointerMove(
                12,
                geometry.leftStick().centerX() + geometry.leftStick().radius(),
                geometry.leftStick().centerY());
        controller.onPointerMove(
                13,
                geometry.rightStick().centerX(),
                geometry.rightStick().centerY() + geometry.rightStick().radius());

        assertTrue(controller.leftAxisX() > 0.0f);
        assertTrue(controller.rightAxisY() > 0.0f);

        assertTrue(controller.onPointerUp(10));
        assertFalse(controller.isButtonPressed(VirtualXInputGeometry.BUTTON_A));
        assertTrue(controller.isButtonPressed(VirtualXInputGeometry.BUTTON_B));
    }

    @Test
    public void samePointerCannotOwnTwoControls() {
        VirtualXInputGeometry.Button a =
                geometry.button(VirtualXInputGeometry.BUTTON_A);

        assertTrue(controller.onPointerDown(20, a.centerX(), a.centerY()));
        assertFalse(controller.onPointerDown(
                20,
                geometry.leftStick().centerX(),
                geometry.leftStick().centerY()));
        assertTrue(controller.onPointerUp(20));
        assertFalse(controller.onPointerUp(20));
    }

    @Test
    public void deadZoneDoesNotEmitJitterButLeavingItDoes() {
        VirtualXInputGeometry.Stick stick = geometry.leftStick();
        assertTrue(controller.onPointerDown(30, stick.centerX(), stick.centerY()));
        assertEquals(0, events.stickEvents);

        controller.onPointerMove(
                30,
                stick.centerX() + stick.radius() * 0.10f,
                stick.centerY());
        assertEquals(0, events.stickEvents);

        controller.onPointerMove(
                30,
                stick.centerX() + stick.radius() * 0.50f,
                stick.centerY());
        assertEquals(1, events.stickEvents);
        assertTrue(controller.leftAxisX() > 0.0f);

        controller.onPointerMove(30, stick.centerX(), stick.centerY());
        assertEquals(0.0f, controller.leftAxisX(), 0.0f);
    }

    @Test
    public void cancelReleasesEveryButtonAndBothSticks() {
        VirtualXInputGeometry.Button a =
                geometry.button(VirtualXInputGeometry.BUTTON_A);
        VirtualXInputGeometry.Stick right = geometry.rightStick();
        assertTrue(controller.onPointerDown(40, a.centerX(), a.centerY()));
        assertTrue(controller.onPointerDown(41, right.centerX(), right.centerY()));
        controller.onPointerMove(
                41,
                right.centerX() + right.radius(),
                right.centerY());

        controller.cancelAll();

        assertFalse(controller.isButtonPressed(VirtualXInputGeometry.BUTTON_A));
        assertEquals(0.0f, controller.rightAxisX(), 0.0f);
        assertEquals(0.0f, controller.rightAxisY(), 0.0f);
        assertFalse(controller.hasActivePointers());
        assertFalse(controller.onPointerMove(41, 0.0f, 0.0f));
        assertTrue(events.buttonUpCount >= 1);
    }

    @Test
    public void assigningNewGeometryReleasesOwnedPointers() {
        VirtualXInputGeometry.Button a =
                geometry.button(VirtualXInputGeometry.BUTTON_A);
        assertTrue(controller.onPointerDown(50, a.centerX(), a.centerY()));

        controller.setGeometry(VirtualXInputGeometry.forSurface(
                1920, 1112, 0));

        assertFalse(controller.isButtonPressed(VirtualXInputGeometry.BUTTON_A));
        assertFalse(controller.hasActivePointers());
        assertFalse(controller.onPointerMove(50, 0.0f, 0.0f));
    }

    private static final class EventRecorder
            implements VirtualXInputController.Listener {
        final List<Integer> buttonDowns = new ArrayList<>();
        final List<Integer> buttonUps = new ArrayList<>();
        int stickEvents;
        int buttonUpCount;

        @Override
        public void onButtonChanged(int button, boolean pressed) {
            if (pressed) {
                buttonDowns.add(button);
            } else {
                buttonUps.add(button);
                ++buttonUpCount;
            }
        }

        @Override
        public void onStickChanged(boolean left, float axisX, float axisY) {
            ++stickEvents;
        }
    }
}
