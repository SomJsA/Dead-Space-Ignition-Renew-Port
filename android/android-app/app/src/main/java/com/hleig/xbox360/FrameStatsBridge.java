package com.hleig.xbox360;

public final class FrameStatsBridge {
    private static final int SNAPSHOT_LONG_COUNT = 22;
    static final int FRAME_LONG_STRIDE = 12;

    private FrameStatsBridge() {}

    public static boolean isAvailable() {
        try {
            return nativeIsAvailable();
        } catch (UnsatisfiedLinkError unavailable) {
            return false;
        }
    }

    public static NativeSnapshot getNativeSnapshot() {
        try {
            return decodeSnapshot(nativeGetSnapshot());
        } catch (UnsatisfiedLinkError unavailable) {
            return null;
        }
    }

    public static boolean refresh(FrameStats aggregator) {
        if (aggregator == null) {
            throw new IllegalArgumentException("aggregator must not be null");
        }
        try {
            final NativeSnapshot snapshot = decodeSnapshot(nativeGetSnapshot());
            final long[] rawFrames = nativeCopyRecentFrames();
            if (snapshot != null && aggregator.latestSequence() > snapshot.sequence) {
                aggregator.clear();
            }
            appendFrames(aggregator, rawFrames);
            return snapshot != null;
        } catch (UnsatisfiedLinkError unavailable) {
            return false;
        }
    }

    static int appendFrames(FrameStats aggregator, long[] rawFrames) {
        if (rawFrames == null || rawFrames.length % FRAME_LONG_STRIDE != 0) {
            return 0;
        }
        int appended = 0;
        for (int offset = 0; offset < rawFrames.length; offset += FRAME_LONG_STRIDE) {
            if (rawFrames[offset] != 1) {
                continue;
            }
            final FrameStats.FrameSample sample = new FrameStats.FrameSample(
                    rawFrames[offset + 2],
                    rawFrames[offset + 3],
                    rawFrames[offset + 4],
                    rawFrames[offset + 5],
                    (int) rawFrames[offset + 6],
                    (int) rawFrames[offset + 7],
                    (int) rawFrames[offset + 8],
                    rawFrames[offset + 9] != 0,
                    rawFrames[offset + 10] & 0xffffffffL);
            if (aggregator.record(sample)) {
                appended++;
            }
        }
        return appended;
    }

    static NativeSnapshot decodeSnapshot(long[] values) {
        if (values == null || values.length != SNAPSHOT_LONG_COUNT || values[0] != 1) {
            return null;
        }
        return new NativeSnapshot(values);
    }

    private static native boolean nativeIsAvailable();

    private static native long[] nativeGetSnapshot();

    private static native long[] nativeCopyRecentFrames();

    public static final class NativeSnapshot {
        public final long sequence;
        public final long presentStartNs;
        public final long presentIntervalUs;
        public final long presentApiUs;
        public final int surfaceWidth;
        public final int surfaceHeight;
        public final int presentResult;
        public final boolean guestOutputValid;
        public final long guestOutputMailbox;
        public final int sampleCount;
        public final int intervalSampleCount;
        public final FrameStats.DurationSummary presentIntervals;
        public final FrameStats.DurationSummary presentApiTimes;

        private NativeSnapshot(long[] values) {
            sequence = values[1];
            presentStartNs = values[2];
            presentIntervalUs = values[3];
            presentApiUs = values[4];
            surfaceWidth = (int) values[5];
            surfaceHeight = (int) values[6];
            presentResult = (int) values[7];
            guestOutputValid = values[8] != 0;
            guestOutputMailbox = values[9] & 0xffffffffL;
            sampleCount = (int) values[10];
            intervalSampleCount = (int) values[11];
            presentIntervals = FrameStats.durationSummary(
                    (int) values[11], values[12], values[13], values[14], values[15]);
            presentApiTimes = FrameStats.durationSummary(
                    (int) values[10], values[16], values[17], values[18], values[19]);
        }
    }
}
