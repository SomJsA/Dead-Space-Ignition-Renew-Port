package com.hleig.xbox360;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.ByteBuffer;
import org.junit.Test;

public class SystemOverridePreviewSnapshotTest {
    private static byte[] board() {
        ByteBuffer data = ByteBuffer.allocate(2462);
        data.putInt(0x4f565231).put((byte) 1).put((byte) 0).putShort((short) 798);
        data.putFloat(240f).putFloat(47.14945f).putInt(2);
        return data.array();
    }

    @Test public void decodedTileOrderAndSignedAxesMatchNativePackets() {
        byte[] board = board();
        int index = 402;
        board[40 + index] = 1;
        board[40 + 798 + index] = 32;
        board[40 + 1596 + index] = (byte) 0xe0;
        ByteBuffer pads = ByteBuffer.allocate(24);
        pads.putShort(0, (short) 0x8000).putShort(4, Short.MIN_VALUE);
        pads.putShort(12, (short) 0x0200).putShort(18, (short) 16384);
        SystemOverridePreviewSnapshot snapshot = SystemOverridePreviewSnapshot.read(board, pads.array(), 2977);
        assertNotNull(snapshot);
        assertEquals(193, snapshot.secondsLeft);
        assertEquals(2, snapshot.outcome);
        assertEquals(0xe02001, snapshot.tile(index));
        assertEquals(0x8000, snapshot.buttons(0));
        assertEquals(-1f, snapshot.stick(0, false), 0f);
        assertEquals(0x0200, snapshot.buttons(1));
        assertEquals(.5f, snapshot.stick(1, true), 0f);
        int tiles = 0;
        for (int row = 0; row < 28; row++) tiles += SystemOverridePreviewSnapshot.rowWidth(row);
        assertEquals(798, tiles);
    }

    @Test public void invalidMapIsRejectedAndTimerChangesDoNotInvalidateBoard() {
        byte[] previousBytes = board();
        byte[] nextBytes = board();
        byte[] pads = new byte[24];
        ByteBuffer.wrap(nextBytes).putFloat(12, 49f);
        SystemOverridePreviewSnapshot previous = SystemOverridePreviewSnapshot.read(previousBytes, pads, 1);
        assertTrue(previous.sameTiles(SystemOverridePreviewSnapshot.read(nextBytes, pads, 2)));
        nextBytes[40 + 797] = 1;
        assertFalse(previous.sameTiles(SystemOverridePreviewSnapshot.read(nextBytes, pads, 2)));
        nextBytes[4] = 2;
        assertNull(SystemOverridePreviewSnapshot.read(nextBytes, pads, 2));
        assertNull(SystemOverridePreviewSnapshot.read(previousBytes, new byte[23], 2));
    }

    @Test public void actorsAreOptionalAndUseTheSameStaggeredBoard() {
        byte[] board = board();
        byte[] pads = new byte[24];
        assertEquals(-1, SystemOverridePreviewSnapshot.read(board, pads, 2).actorCount);
        ByteBuffer extended = ByteBuffer.allocate(board.length + 8 + 20);
        extended.put(board).putInt(0x41435431).putShort((short) 1).putShort((short) 3);
        extended.put((byte) 5).put((byte) 0).put((byte) 13).put((byte) 27);
        SystemOverridePreviewSnapshot next = SystemOverridePreviewSnapshot.read(extended.array(), pads, 2);
        assertNotNull(next);
        assertEquals(1, next.actorCount);
        assertEquals(3, next.unplacedActors);
        assertEquals(5, next.actorGroup(0));
        assertEquals(13, next.actorRow(0));
        assertEquals(27, next.actorColumn(0));
        extended.put(board.length + 11, (byte) 28);
        assertNull(SystemOverridePreviewSnapshot.read(extended.array(), pads, 2));
    }

    @Test public void actorWithoutTileRetainsItsContinuousPosition() {
        byte[] board = board();
        byte[] pads = new byte[24];
        ByteBuffer extended = ByteBuffer.allocate(board.length + 8 + 20);
        extended.put(board).putInt(0x41435432).putShort((short) 1).putShort((short) 1);
        extended.put((byte) 3).put((byte) 1).put((byte) 255).put((byte) 255).putInt(7);
        extended.putFloat((float) (9.25 * Math.sqrt(3) / 2 + 1 / Math.sqrt(3))).putFloat(13.75f);
        SystemOverridePreviewSnapshot next = SystemOverridePreviewSnapshot.read(extended.array(), pads, 8);
        assertNotNull(next);
        assertEquals(1, next.actorCount);
        assertEquals(1, next.unplacedActors);
        assertEquals(9.25f, next.actorGridY(0), .00001f);
        assertEquals(13.25f, next.actorGridX(0), .00001f);
        extended.putFloat(board.length + 16, Float.NaN);
        assertNull(SystemOverridePreviewSnapshot.read(extended.array(), pads, 8));
    }
}
