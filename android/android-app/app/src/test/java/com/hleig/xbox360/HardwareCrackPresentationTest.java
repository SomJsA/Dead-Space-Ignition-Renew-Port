package com.hleig.xbox360;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class HardwareCrackPresentationTest {
    private static final HardwareCrackSnapshot SNAPSHOT = HardwareCrackSnapshot.fromPublish(
            new int[] {3, 1, 1, 1, 1, 1, 1, 0, 0, 1, 0, 17, 14, 0, 0},
            new float[] {0.0f, 1.0f}, new int[] {1}, new int[] {0}, new int[4], 1, "Hack_1_3");

    private static HardwareCrackPresentation.Frame frame(long ticket) {
        return new HardwareCrackPresentation.Frame(ticket, ticket, 100, SNAPSHOT);
    }

    @Test
    public void revocationArrivingFirstRejectsTheDelayedOffer() {
        HardwareCrackPresentation presentation = new HardwareCrackPresentation();
        presentation.setActive(true);
        assertTrue(presentation.revoke(8));
        assertFalse(presentation.offer(frame(8)));
        assertFalse(presentation.offer(frame(7)));

        HardwareCrackPresentation.Frame newer = frame(9);
        assertTrue(presentation.offer(newer));
        assertFalse(presentation.revoke(8));
        assertTrue(presentation.isCurrent(newer, 99));
        assertFalse(presentation.isCurrent(newer, 100));
        assertTrue(presentation.revoke(9));
        assertFalse(presentation.isCurrent(newer, 99));
    }

    @Test
    public void replacingAnOfferKeepsAnUnexpiredAlreadyDrawnFrameEligible() {
        HardwareCrackPresentation presentation = new HardwareCrackPresentation();
        presentation.setActive(true);
        HardwareCrackPresentation.Frame first = frame(1);
        HardwareCrackPresentation.Frame second = frame(2);
        assertTrue(presentation.offer(first));
        assertTrue(presentation.offer(second));
        assertFalse(presentation.isCurrent(first, 20));
        assertTrue(presentation.isLive(first, 20));
        assertFalse(presentation.isLive(first, 100));
        assertTrue(presentation.isCurrent(second, 20));

        // A delayed revocation still fences its older receipt.
        assertTrue(presentation.revoke(1));
        assertFalse(presentation.isLive(first, 20));
        assertTrue(presentation.isCurrent(second, 20));
    }

    @Test
    public void resumeNeedsAFrameNewerThanThePausedOffers() {
        HardwareCrackPresentation presentation = new HardwareCrackPresentation();
        presentation.setActive(true);
        HardwareCrackPresentation.Frame beforePause = frame(4);
        assertTrue(presentation.offer(beforePause));
        assertTrue(presentation.setActive(false));
        assertFalse(presentation.isCurrent(beforePause, 20));
        HardwareCrackPresentation.Frame pausedOffer = frame(5);
        assertFalse(presentation.offer(pausedOffer));
        presentation.setActive(true);
        assertFalse(presentation.offer(frame(5)));
        assertFalse(presentation.isLive(beforePause, 20));
        assertFalse(presentation.isLive(pausedOffer, 20));
        assertTrue(presentation.offer(frame(6)));
    }

    @Test
    public void dispatchCoalescesOffersAndRespectsRevocation() {
        HardwareCrackPresentation presentation = new HardwareCrackPresentation();
        presentation.setActive(true);
        assertTrue(presentation.offer(frame(1)));
        assertTrue(presentation.requestDispatch());
        HardwareCrackPresentation.Frame newest = frame(2);
        assertTrue(presentation.offer(newest));
        assertFalse(presentation.requestDispatch());
        assertSame(newest, presentation.takeForDispatch(20));

        assertTrue(presentation.offer(frame(3)));
        assertTrue(presentation.requestDispatch());
        assertTrue(presentation.revoke(3));
        assertNull(presentation.takeForDispatch(20));

        assertTrue(presentation.offer(frame(4)));
        assertTrue(presentation.requestDispatch());
        assertNull(presentation.takeForDispatch(100));
    }
}

