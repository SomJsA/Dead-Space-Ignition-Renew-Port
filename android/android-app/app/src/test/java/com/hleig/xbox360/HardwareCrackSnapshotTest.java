package com.hleig.xbox360;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class HardwareCrackSnapshotTest {
    @Test
    public void fromPublishCopiesBoundedSnapshot() {
        int[] fields = {
                2, 7, 12, 0x1100, 0x1200, 2, 1, 1, 0, 9,
                0x2000, 17, 7
        };
        float[] floats = {0.75f, 12.5f};
        int[] types = {3, 11, 99};
        int[] owners = {1, 0, 2};
        int[] flags = {1, 0, 0, 0, 0, 1, 0, 1, 9, 9, 9, 9};

        HardwareCrackSnapshot snapshot = HardwareCrackSnapshot.fromPublish(
                fields, floats, types, owners, flags, 0x1234L, "Hack_1_3");

        assertNotNull(snapshot);
        assertEquals(7, snapshot.generation);
        assertEquals(12, snapshot.sequence);
        assertEquals(2, snapshot.width);
        assertEquals(1, snapshot.height);
        assertEquals(0x2000, snapshot.levelContainer);
        assertEquals(17, snapshot.guestUpdateEpoch);
        assertEquals(7, snapshot.identityFlags);
        assertEquals(-1, snapshot.cursorColumn);
        assertEquals(-1, snapshot.cursorRow);
        assertTrue(Float.isNaN(snapshot.mirrorAngleRadians(0)));
        assertFalse(snapshot.hasReceiverState(1));
        assertEquals(0x1234L, snapshot.pathHash);
        assertEquals("Hack_1_3", snapshot.path);
        assertArrayEquals(new int[] {3, 11}, snapshot.cellTypes);
        assertArrayEquals(new int[] {1, 0}, snapshot.cellOwners);
        assertArrayEquals(new int[] {1, 0, 0, 0, 0, 1, 0, 1}, snapshot.cellFlags);

        fields[5] = 20;
        types[0] = 15;
        assertEquals(2, snapshot.width);
        assertEquals(3, snapshot.cellTypes[0]);
    }

    @Test
    public void versionFourKeepsTheOriginalFlagsAndPublishesCellStates() {
        int[] fields = {4, 1, 1, 1, 1, 4, 1, 0, 0, 1, 0, 17, 14, 2, 0};
        float[] floats = {0.75f, 12.5f, 0.7853982f, Float.NaN, Float.NaN, Float.NaN};
        int[] types = {2, 2, 13, 14};
        int[] owners = {0, 0, 0, 0};
        int[] flags = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 1, 1, 0};
        HardwareCrackSnapshot snapshot = HardwareCrackSnapshot.fromPublish(
                fields, floats, types, owners, flags, 1L, "Hack_1_3");
        assertNotNull(snapshot);
        assertEquals(2, snapshot.cursorColumn);
        assertEquals(0.75f, snapshot.latchTimer, 0.0f);
        assertEquals(12.5f, snapshot.sceneTimer, 0.0f);
        assertFalse(snapshot.hasToolInventory());
        assertArrayEquals(java.util.Arrays.copyOf(flags, 16), snapshot.cellFlags);

        floats[2] = 0.0f;
        flags[18] = 0;
        assertEquals(0.7853982f, snapshot.mirrorAngleRadians(0), 0.0f);
        assertTrue(Float.isNaN(snapshot.mirrorAngleRadians(1)));
        assertFalse(snapshot.hasReceiverState(1));
        assertFalse(snapshot.isActiveReceiver(1));
        assertTrue(snapshot.hasReceiverState(2));
        assertTrue(snapshot.isActiveReceiver(2));
        assertTrue(snapshot.hasReceiverState(3));
        assertFalse(snapshot.isActiveReceiver(3));

        assertNull(HardwareCrackSnapshot.fromPublish(
                fields, java.util.Arrays.copyOf(floats, 2), types, owners, flags, 1L, "Hack_1_3"));
        assertNull(HardwareCrackSnapshot.fromPublish(
                fields, floats, types, owners, java.util.Arrays.copyOf(flags, 16), 1L, "Hack_1_3"));
    }

    @Test
    public void schemaFiveCopiesTheCurrentSeatInventory() {
        int[] fields = {
            5, 1, 1, 1, 1, 1, 1, 1, 0, 1, 0, 17, 14, 0, 0,
            7, 8, 0, 0, 0, 0, 0, 0, 0,
            2, 3, 0, 1, 1, 1, 0, 0, 0,
        };
        float[] floats = {0, 592.5f, Float.NaN};
        int[] cells = {0};
        int[] flags = new int[5];
        HardwareCrackSnapshot snapshot = HardwareCrackSnapshot.fromPublish(
                fields, floats, cells, cells, flags, 1L, "Hack_1_3");
        assertNotNull(snapshot);
        assertTrue(snapshot.hasToolInventory());
        assertEquals(2, snapshot.availableToolCount(0));
        assertTrue(snapshot.toolLocked(1));
        fields[24] = 4;
        assertEquals(2, snapshot.availableToolCount(0));
        assertNull(HardwareCrackSnapshot.fromPublish(
                fields, floats, cells, cells, flags, 1L, "Hack_1_3"));
        assertNull(HardwareCrackSnapshot.fromPublish(
                java.util.Arrays.copyOf(fields, 15), floats, cells, cells, flags, 1L, "Hack_1_3"));
    }

    @Test
    public void schemaSixCopiesCompleteColorPathsAndRejectsMalformedLegs() {
        int[] fields = {
            6, 1, 1, 1, 1, 2, 1, 0, 0, 1, 0, 17, 14, 0, 0,
            1, 8, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 1, 0, 0, 1, 0, 0, 1,
            2, 1,
        };
        float[] floats = {0, 592.5f, Float.NaN, 0.7853982f,
                0, 0, 0.25f, 0, 0.25f, 0, 0.25f, -0.5f,
                1, 0, 1, 0.5f};
        int[] types = {0, 2};
        int[] flags = new int[10];
        HardwareCrackSnapshot snapshot = HardwareCrackSnapshot.fromPublish(
                fields, floats, types, types, flags, 1L, "Hack_1_3");
        assertNotNull(snapshot);
        assertTrue(snapshot.hasBeams());
        assertEquals(2, snapshot.beamLegCount(0));
        assertEquals(1, snapshot.beamLegCount(1));
        assertEquals(-0.5f, snapshot.beamCoordinate(0, 1, 3), 0.0f);
        assertEquals(1, snapshot.availableToolCount(0));
        floats[15] = Float.POSITIVE_INFINITY;
        assertEquals(0.5f, snapshot.beamCoordinate(1, 0, 3), 0.0f);
        assertNull(HardwareCrackSnapshot.fromPublish(
                fields, floats, types, types, flags, 1L, "Hack_1_3"));
        floats[15] = 0.5f;
        fields[33] = 3;
        assertNull(HardwareCrackSnapshot.fromPublish(
                fields, floats, types, types, flags, 1L, "Hack_1_3"));
    }

    @Test
    public void fromPublishValidatesVersionThreeCursorPair() {
        int[] fields = {3, 1, 1, 1, 1, 10, 8, 0, 0, 1, 0, 17, 14, 9, 2};
        float[] floats = {0.0f, 1.0f};
        int[] cells = new int[80];
        int[] flags = new int[80 * 4];

        HardwareCrackSnapshot snapshot = HardwareCrackSnapshot.fromPublish(
                fields, floats, cells, cells, flags, 1L, "Hack_1_3");
        assertNotNull(snapshot);
        assertEquals(9, snapshot.cursorColumn);
        assertEquals(2, snapshot.cursorRow);

        fields[14] = 8;
        HardwareCrackSnapshot invalidCursor = HardwareCrackSnapshot.fromPublish(
                fields, floats, cells, cells, flags, 1L, "Hack_1_3");
        assertNotNull(invalidCursor);
        assertEquals(-1, invalidCursor.cursorColumn);
        assertEquals(-1, invalidCursor.cursorRow);
        assertNull(HardwareCrackSnapshot.fromPublish(
                java.util.Arrays.copyOf(fields, 13), floats, cells, cells, flags, 1L, "Hack_1_3"));
    }

    @Test
    public void fromPublishRejectsMalformedArrays() {
        int[] fields = {
                2, 1, 1, 1, 1, 10, 8, 0, 0, 1,
                0x2000, 17, 7
        };
        float[] floats = {0.0f, 1.0f};
        int[] tooFew = new int[10];
        int[] enough = new int[80];
        int[] flags = new int[80 * 4];

        assertNull(HardwareCrackSnapshot.fromPublish(
                null, floats, enough, enough, flags, 1L, "Hack_1_3"));
        assertNull(HardwareCrackSnapshot.fromPublish(
                fields, floats, tooFew, enough, flags, 1L, "Hack_1_3"));
        assertNull(HardwareCrackSnapshot.fromPublish(
                fields, floats, enough, enough, null, 1L, "Hack_1_3"));
        assertNull(HardwareCrackSnapshot.fromPublish(
                fields, floats, enough, enough, flags, 1L, null));
    }
}
