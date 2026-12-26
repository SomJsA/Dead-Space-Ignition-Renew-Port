package com.hleig.xbox360;

import java.util.Arrays;

public final class FrameStats {
    public static final int DEFAULT_CAPACITY = 300;
    public static final long INVALID_MAILBOX = 0xffffffffL;

    private final FrameSample[] samples;
    private int nextIndex;
    private int size;
    private long latestSequence = -1;

    public FrameStats() {
        this(DEFAULT_CAPACITY);
    }

    public FrameStats(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        samples = new FrameSample[capacity];
    }

    public synchronized boolean record(FrameSample sample) {
        if (sample == null || sample.sequence <= latestSequence) {
            return false;
        }
        samples[nextIndex] = sample;
        nextIndex = (nextIndex + 1) % samples.length;
        size = Math.min(size + 1, samples.length);
        latestSequence = sample.sequence;
        return true;
    }

    public synchronized void clear() {
        Arrays.fill(samples, null);
        nextIndex = 0;
        size = 0;
        latestSequence = -1;
    }

    public synchronized int size() {
        return size;
    }

    public synchronized long latestSequence() {
        return latestSequence;
    }

    public synchronized Snapshot snapshot() {
        if (size == 0) {
            return Snapshot.empty();
        }

        final FrameSample latest =
                samples[(nextIndex + samples.length - 1) % samples.length];
        final long[] intervals = new long[size];
        final long[] apiTimes = new long[size];
        int intervalCount = 0;
        for (int i = 0; i < size; i++) {
            final int index =
                    (nextIndex + samples.length - size + i) % samples.length;
            final FrameSample sample = samples[index];
            if (sample.presentIntervalUs > 0) {
                intervals[intervalCount++] = sample.presentIntervalUs;
            }
            apiTimes[i] = sample.presentApiUs;
        }

        return new Snapshot(
                size,
                latest,
                summarize(intervals, intervalCount),
                summarize(apiTimes, apiTimes.length));
    }

    static DurationSummary durationSummary(
            int sampleCount, long minUs, long avgUs, long p95Us, long maxUs) {
        return new DurationSummary(sampleCount, minUs, avgUs, p95Us, maxUs);
    }

    private static DurationSummary summarize(long[] values, int count) {
        if (count == 0) {
            return DurationSummary.empty();
        }
        long total = 0;
        for (int i = 0; i < count; i++) {
            total += values[i];
        }
        Arrays.sort(values, 0, count);
        final int p95Index = Math.max(0, (int) Math.ceil(count * 0.95d) - 1);
        return new DurationSummary(
                count,
                values[0],
                total / count,
                values[Math.min(p95Index, count - 1)],
                values[count - 1]);
    }

    public static final class FrameSample {
        public final long sequence;
        public final long presentStartNs;
        public final long presentIntervalUs;
        public final long presentApiUs;
        public final int surfaceWidth;
        public final int surfaceHeight;
        public final int presentResult;
        public final boolean guestOutputValid;
        public final long guestOutputMailbox;

        public FrameSample(
                long sequence,
                long presentStartNs,
                long presentIntervalUs,
                long presentApiUs,
                int surfaceWidth,
                int surfaceHeight,
                int presentResult,
                boolean guestOutputValid,
                long guestOutputMailbox) {
            this.sequence = sequence;
            this.presentStartNs = presentStartNs;
            this.presentIntervalUs = presentIntervalUs;
            this.presentApiUs = presentApiUs;
            this.surfaceWidth = surfaceWidth;
            this.surfaceHeight = surfaceHeight;
            this.presentResult = presentResult;
            this.guestOutputValid = guestOutputValid;
            this.guestOutputMailbox = guestOutputMailbox;
        }
    }

    public static final class DurationSummary {
        public final int sampleCount;
        public final long minUs;
        public final long avgUs;
        public final long p95Us;
        public final long maxUs;

        private DurationSummary(
                int sampleCount, long minUs, long avgUs, long p95Us, long maxUs) {
            this.sampleCount = sampleCount;
            this.minUs = minUs;
            this.avgUs = avgUs;
            this.p95Us = p95Us;
            this.maxUs = maxUs;
        }

        private static DurationSummary empty() {
            return new DurationSummary(0, 0, 0, 0, 0);
        }

        public double averageFps() {
            return avgUs > 0 ? 1_000_000.0d / avgUs : 0.0d;
        }
    }

    public static final class Snapshot {
        public final int sampleCount;
        public final FrameSample latest;
        public final DurationSummary presentIntervals;
        public final DurationSummary presentApiTimes;

        private Snapshot(
                int sampleCount,
                FrameSample latest,
                DurationSummary presentIntervals,
                DurationSummary presentApiTimes) {
            this.sampleCount = sampleCount;
            this.latest = latest;
            this.presentIntervals = presentIntervals;
            this.presentApiTimes = presentApiTimes;
        }

        private static Snapshot empty() {
            final FrameSample latest = new FrameSample(
                    0, 0, 0, 0, 0, 0, 0, false, INVALID_MAILBOX);
            return new Snapshot(
                    0, latest, DurationSummary.empty(), DurationSummary.empty());
        }
    }
}
