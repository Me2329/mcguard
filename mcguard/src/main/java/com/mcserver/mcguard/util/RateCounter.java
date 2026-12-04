package com.mcserver.mcguard.util;

/**
 * Thread-safe sliding-window event counter with O(1) updates.
 *
 * The window is split into fixed buckets; old buckets are zeroed lazily as
 * time advances. Used for per-player packet/event flood detection (events can
 * arrive on the region thread AND on async chat/tab threads) and for the
 * server-wide connection-rate monitor.
 */
public final class RateCounter {

    private final long bucketMs;
    private final long[] counts;
    private final long[] stamps;
    private long total;

    /**
     * @param windowMs width of the window, e.g. 1000 for "per second"
     * @param buckets  resolution; 10 buckets over 1000 ms = 100 ms granularity
     */
    public RateCounter(long windowMs, int buckets) {
        this.bucketMs = Math.max(1L, windowMs / buckets);
        this.counts = new long[buckets];
        this.stamps = new long[buckets];
    }

    public RateCounter() {
        this(1000L, 10);
    }

    /** Records one event and returns the count inside the window. */
    public synchronized long add(long now) {
        return add(now, 1L);
    }

    public synchronized long add(long now, long amount) {
        long slot = now / bucketMs;
        int idx = (int) (slot % counts.length);
        if (stamps[idx] != slot) {
            stamps[idx] = slot;
            counts[idx] = 0;
        }
        counts[idx] += amount;
        total += amount;
        return sumLocked(now);
    }

    public synchronized long count(long now) {
        return sumLocked(now);
    }

    /** Events ever recorded (not windowed). */
    public synchronized long total() {
        return total;
    }

    public synchronized void reset() {
        java.util.Arrays.fill(counts, 0L);
        java.util.Arrays.fill(stamps, 0L);
    }

    private long sumLocked(long now) {
        long current = now / bucketMs;
        long oldest = current - counts.length + 1;
        long sum = 0;
        for (int i = 0; i < counts.length; i++) {
            if (stamps[i] >= oldest && stamps[i] <= current) sum += counts[i];
        }
        return sum;
    }
}
