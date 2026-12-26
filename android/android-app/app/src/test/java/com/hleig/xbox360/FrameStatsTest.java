package com.hleig.xbox360;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class FrameStatsTest {
    @Test
    public void recordDeduplicatesAndRejectsOutOfOrderSamples() {
        FrameStats stats = new FrameStats();
        assertTrue(stats.record(sample(2, 20_000, 500)));
        assertFalse(stats.record(sample(2, 20_000, 500)));
        assertFalse(stats.record(sample(1, 10_000, 400)));

        FrameStats.Snapshot snapshot = stats.snapshot();
        assertEquals(1, snapshot.sampleCount);
        assertEquals(2, snapshot.latest.sequence);
    }

    @Test
    public void retainsOnlyRequestedFrameWindow() {
        FrameStats stats = new FrameStats(3);
        stats.record(sample(1, 0, 100));
        stats.record(sample(2, 16_000, 200));
        stats.record(sample(3, 17_000, 300));
        stats.record(sample(4, 18_000, 400));

        FrameStats.Snapshot snapshot = stats.snapshot();
        assertEquals(3, snapshot.sampleCount);
        assertEquals(4, snapshot.latest.sequence);
        assertEquals(3, snapshot.presentIntervals.sampleCount);
        assertEquals(16_000, snapshot.presentIntervals.minUs);
        assertEquals(18_000, snapshot.presentIntervals.maxUs);
        assertEquals(3, snapshot.presentApiTimes.sampleCount);
        assertEquals(200, snapshot.presentApiTimes.minUs);
        assertEquals(400, snapshot.presentApiTimes.maxUs);
    }

    @Test
    public void p95UsesNearestRankAndIgnoresInitialZeroInterval() {
        FrameStats stats = new FrameStats(100);
        stats.record(sample(1, 0, 10));
        for (int i = 1; i <= 99; i++) {
            stats.record(sample(i + 1, i * 1_000L, i));
        }

        FrameStats.Snapshot snapshot = stats.snapshot();
        assertEquals(99, snapshot.presentIntervals.sampleCount);
        assertEquals(1_000, snapshot.presentIntervals.minUs);
        assertEquals(50_000, snapshot.presentIntervals.avgUs);
        assertEquals(95_000, snapshot.presentIntervals.p95Us);
        assertEquals(99_000, snapshot.presentIntervals.maxUs);
        assertEquals(100, snapshot.presentApiTimes.sampleCount);
    }

    @Test
    public void bridgeDecodesNativeFrameArray() {
        FrameStats stats = new FrameStats();
        long[] frames = new long[FrameStatsBridge.FRAME_LONG_STRIDE * 2];
        writeFrame(frames, 0, 7, 11_000, 700, 1280, 720, 0, true, 2);
        writeFrame(frames, 1, 8, 12_000, 800, 1920, 1080, 1000001003L, false, 0xffffffffL);

        assertEquals(2, FrameStatsBridge.appendFrames(stats, frames));
        FrameStats.Snapshot snapshot = stats.snapshot();
        assertEquals(8, snapshot.latest.sequence);
        assertEquals(1920, snapshot.latest.surfaceWidth);
        assertEquals(1080, snapshot.latest.surfaceHeight);
        assertFalse(snapshot.latest.guestOutputValid);
        assertEquals(FrameStats.INVALID_MAILBOX, snapshot.latest.guestOutputMailbox);
    }

    private static FrameStats.FrameSample sample(
            long sequence, long intervalUs, long apiUs) {
        return new FrameStats.FrameSample(
                sequence, sequence * 1_000_000L, intervalUs, apiUs,
                1920, 1080, 0, true, 1);
    }

    private static void writeFrame(
            long[] frames,
            int index,
            long sequence,
            long intervalUs,
            long apiUs,
            int width,
            int height,
            long result,
            boolean guestValid,
            long mailbox) {
        int offset = index * FrameStatsBridge.FRAME_LONG_STRIDE;
        frames[offset] = 1;
        frames[offset + 1] = 56;
        frames[offset + 2] = sequence;
        frames[offset + 3] = sequence * 1_000_000L;
        frames[offset + 4] = intervalUs;
        frames[offset + 5] = apiUs;
        frames[offset + 6] = width;
        frames[offset + 7] = height;
        frames[offset + 8] = result;
        frames[offset + 9] = guestValid ? 1 : 0;
        frames[offset + 10] = mailbox;
    }
}
