package com.hleig.xbox360;

import org.junit.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.TreeSet;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public final class CampaignCheckpointTest {
    @Test
    public void storyJumpKeepsSavedProgressAndDoesNotModifyTheOriginal() throws IOException {
        byte[] seed = new byte[2048];
        ByteBuffer words = ByteBuffer.wrap(seed);
        words.putInt(4, 19);
        words.putInt(12, 500);
        words.putInt(0x18, 13);
        words.putInt(0x1c, 0x13);
        words.putInt(0x1d4, 17);
        int checksum = 19 + 500 + 13 + 0x13 + 17;
        words.putInt(0, checksum);
        byte[] original = seed.clone();
        TreeSet<Integer> route = new TreeSet<>();
        route.add(0x40);

        ByteBuffer result = ByteBuffer.wrap(CampaignCheckpoint.buildStoryPayload(seed, new byte[328], route, 0x50));

        assertEquals(19 + 500 + 13 + 0x40 + 17 + 0x50, result.getInt(0));
        assertEquals(13, result.getInt(0x18));
        assertEquals(0x40, result.getInt(0x1c));
        assertEquals(0, result.getInt(0x20));
        assertEquals(17, result.getInt(0x1d4));
        assertEquals(0x50, result.getInt(0x1ec));
        assertArrayEquals(original, seed);
    }

    @Test(expected = IOException.class)
    public void rejectsInvalidSeedBeforeCreatingAStoryPayload() throws IOException {
        CampaignCheckpoint.buildStoryPayload(new byte[2048], new byte[328], new TreeSet<>(), 0x50);
    }
}
