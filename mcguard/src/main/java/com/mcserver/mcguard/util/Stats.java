package com.mcserver.mcguard.util;

import java.util.Collection;

/** Small statistics toolkit used by the click, aim and timing checks. */
public final class Stats {

    private Stats() { }

    public static double clamp(double v, double min, double max) {
        return v < min ? min : (v > max ? max : v);
    }

    public static double mean(double[] values) {
        if (values.length == 0) return 0;
        double sum = 0;
        for (double v : values) sum += v;
        return sum / values.length;
    }

    public static double variance(double[] values) {
        if (values.length < 2) return 0;
        double m = mean(values);
        double sum = 0;
        for (double v : values) sum += (v - m) * (v - m);
        return sum / values.length;
    }

    public static double stdDev(double[] values) {
        return Math.sqrt(variance(values));
    }

    /** Third standardised moment. */
    public static double skewness(double[] values) {
        if (values.length < 3) return 0;
        double m = mean(values);
        double sd = stdDev(values);
        if (sd < 1.0E-9) return 0;
        double sum = 0;
        for (double v : values) {
            double z = (v - m) / sd;
            sum += z * z * z;
        }
        return sum / values.length;
    }

    /** Excess kurtosis (0 for a normal distribution). */
    public static double kurtosis(double[] values) {
        if (values.length < 4) return 0;
        double m = mean(values);
        double sd = stdDev(values);
        if (sd < 1.0E-9) return 0;
        double sum = 0;
        for (double v : values) {
            double z = (v - m) / sd;
            sum += z * z * z * z;
        }
        return sum / values.length - 3.0D;
    }

    /** Number of distinct values after rounding to {@code step}. */
    public static int distinct(double[] values, double step) {
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        for (double v : values) seen.add(Math.round(v / step));
        return seen.size();
    }

    public static double[] toArray(Collection<? extends Number> values) {
        double[] out = new double[values.size()];
        int i = 0;
        for (Number n : values) out[i++] = n.doubleValue();
        return out;
    }

    /** Successive differences of a timestamp series. */
    public static double[] intervals(long[] stamps) {
        if (stamps.length < 2) return new double[0];
        double[] out = new double[stamps.length - 1];
        for (int i = 1; i < stamps.length; i++) out[i - 1] = stamps[i] - stamps[i - 1];
        return out;
    }

    /** Greatest common divisor of two values, via scaled-integer Euclid. */
    public static long gcd(long a, long b) {
        a = Math.abs(a);
        b = Math.abs(b);
        while (b != 0) {
            long t = a % b;
            a = b;
            b = t;
        }
        return a;
    }

    /** Smallest absolute angle between two yaw values, in degrees. */
    public static double yawDiff(double a, double b) {
        double d = (a - b) % 360.0D;
        if (d < -180.0D) d += 360.0D;
        if (d > 180.0D) d -= 360.0D;
        return Math.abs(d);
    }
}
