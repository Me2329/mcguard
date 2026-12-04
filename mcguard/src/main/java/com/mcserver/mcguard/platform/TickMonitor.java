package com.mcserver.mcguard.platform;

import com.mcserver.mcguard.compat.paper.PaperFeatures;

/**
 * Server health. Uses Paper's TPS/MSPT when available (not on Folia, where the
 * values are per region), otherwise measures tick spacing itself with a
 * 1-tick global timer.
 */
public final class TickMonitor {

    private static final int SAMPLES = 100;

    private final long[] tickNanos = new long[SAMPLES];
    private int index;
    private int filled;
    private long lastTick;
    private volatile double measuredTps = 20.0;
    private volatile double worstGapMs = 50.0;
    private TaskHandle task = TaskHandle.NONE;

    public void start(Scheduler scheduler) {
        task = scheduler.globalTimer(this::tick, 1L, 1L);
    }

    public void stop() {
        task.cancel();
    }

    private void tick() {
        long now = System.nanoTime();
        if (lastTick != 0L) {
            tickNanos[index] = now - lastTick;
            index = (index + 1) % SAMPLES;
            if (filled < SAMPLES) filled++;
            long sum = 0L;
            long worst = 0L;
            for (int i = 0; i < filled; i++) {
                sum += tickNanos[i];
                worst = Math.max(worst, tickNanos[i]);
            }
            double avgMs = sum / (double) filled / 1_000_000.0;
            measuredTps = Math.min(20.0, 1000.0 / Math.max(1.0, avgMs));
            worstGapMs = worst / 1_000_000.0;
        }
        lastTick = now;
    }

    public double tps() {
        if (Platform.TPS_API && !Platform.FOLIA) {
            try {
                return Math.min(20.0, PaperFeatures.tps());
            } catch (Throwable ignored) {
                // use our own measurement
            }
        }
        return measuredTps;
    }

    /** Milliseconds per tick, or -1 when the server cannot report it. */
    public double mspt() {
        if (Platform.MSPT_API && !Platform.FOLIA) {
            try {
                return PaperFeatures.mspt();
            } catch (Throwable ignored) {
                // unknown
            }
        }
        return -1.0;
    }

    /** Longest gap between two ticks in the last 5 seconds (lag spike indicator). */
    public double worstGapMs() {
        return worstGapMs;
    }

    /** True when the server is lagging enough that movement data is unreliable. */
    public boolean lagging(double tpsThreshold) {
        return tps() < tpsThreshold || worstGapMs > 400.0 && System.nanoTime() - lastTick < 5_000_000_000L && tps() < 19.0;
    }
}
