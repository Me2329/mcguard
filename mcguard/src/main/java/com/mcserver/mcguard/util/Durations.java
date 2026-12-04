package com.mcserver.mcguard.util;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Parses and formats human durations: {@code 30s 10m 2h 7d 2w 1mo 1y},
 * combined forms like {@code 1h30m}, and {@code perm}/{@code permanent}.
 */
public final class Durations {

    /** Returned by {@link #parse} for permanent durations. */
    public static final long PERMANENT = -1L;

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());

    private Durations() { }

    /**
     * @return milliseconds, {@link #PERMANENT}, or {@code null} when the text
     *         is not a duration at all (so callers can treat it as a reason).
     */
    public static Long parse(String text) {
        if (text == null) return null;
        String s = text.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return null;
        if (s.equals("perm") || s.equals("permanent") || s.equals("forever") || s.equals("-1")) return PERMANENT;
        long total = 0;
        int i = 0;
        boolean any = false;
        while (i < s.length()) {
            int start = i;
            while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            if (start == i) return null;
            long value;
            try {
                value = Long.parseLong(s.substring(start, i));
            } catch (NumberFormatException e) {
                return null;
            }
            int unitStart = i;
            while (i < s.length() && Character.isLetter(s.charAt(i))) i++;
            String unit = s.substring(unitStart, i);
            long mult;
            switch (unit) {
                case "ms":
                    mult = 1L;
                    break;
                case "": case "s": case "sec": case "secs": case "second": case "seconds":
                    mult = 1000L;
                    break;
                case "m": case "min": case "mins": case "minute": case "minutes":
                    mult = 60_000L;
                    break;
                case "h": case "hr": case "hrs": case "hour": case "hours":
                    mult = 3_600_000L;
                    break;
                case "d": case "day": case "days":
                    mult = 86_400_000L;
                    break;
                case "w": case "week": case "weeks":
                    mult = 604_800_000L;
                    break;
                case "mo": case "month": case "months":
                    mult = 2_592_000_000L;
                    break;
                case "y": case "year": case "years":
                    mult = 31_536_000_000L;
                    break;
                default:
                    return null;
            }
            total += value * mult;
            any = true;
        }
        return any ? total : null;
    }

    /** "2d 3h", "45s", "permanent". */
    public static String format(long millis) {
        if (millis < 0) return "permanent";
        long seconds = millis / 1000L;
        if (seconds < 1) return millis + "ms";
        long d = seconds / 86_400L;
        long h = (seconds % 86_400L) / 3_600L;
        long m = (seconds % 3_600L) / 60L;
        long s = seconds % 60L;
        StringBuilder b = new StringBuilder();
        if (d > 0) b.append(d).append("d ");
        if (h > 0) b.append(h).append("h ");
        if (m > 0 && d == 0) b.append(m).append("m ");
        if (s > 0 && d == 0 && h == 0) b.append(s).append("s ");
        return b.toString().trim();
    }

    /** "3m ago" style relative time. */
    public static String ago(long epochMillis) {
        if (epochMillis <= 0) return "never";
        long diff = System.currentTimeMillis() - epochMillis;
        if (diff < 0) diff = 0;
        if (diff < 1000L) return "just now";
        return format(diff) + " ago";
    }

    public static String stamp(long epochMillis) {
        if (epochMillis <= 0) return "-";
        return STAMP.format(Instant.ofEpochMilli(epochMillis));
    }
}
