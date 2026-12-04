package com.mcserver.mcguard.util;

import java.util.Collection;
import java.util.Locale;

/**
 * Legacy text helpers. McGuard sends plain section-coded strings because
 * {@code CommandSender#sendMessage(String)} exists unchanged on every Bukkit
 * platform from 1.20 to 26.x, while chat component APIs differ between
 * Spigot (BungeeCord chat) and Paper (Adventure).
 *
 * All number formatting uses {@link Locale#ROOT} so a server running in a
 * locale with comma decimals (ro_RO, de_DE...) still prints "1.5", and the
 * CSV log stays machine-readable.
 */
public final class Text {

    public static final char SECTION = '§';
    private static final String CODES = "0123456789abcdefklmnorABCDEFKLMNOR";

    private Text() { }

    /** Translates {@code &}-codes and {@code &#RRGGBB} hex colours to section codes. */
    public static String color(String input) {
        if (input == null || input.isEmpty()) return "";
        StringBuilder out = new StringBuilder(input.length() + 16);
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '&' && i + 1 < input.length()) {
                char next = input.charAt(i + 1);
                if (next == '#' && i + 7 < input.length() && isHex(input, i + 2)) {
                    out.append(SECTION).append('x');
                    for (int k = i + 2; k < i + 8; k++) {
                        out.append(SECTION).append(Character.toLowerCase(input.charAt(k)));
                    }
                    i += 7;
                    continue;
                }
                if (CODES.indexOf(next) >= 0) {
                    out.append(SECTION).append(Character.toLowerCase(next));
                    i++;
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    private static boolean isHex(String s, int from) {
        for (int k = from; k < from + 6; k++) {
            if (Character.digit(s.charAt(k), 16) < 0) return false;
        }
        return true;
    }

    /** Removes section and ampersand colour codes. */
    public static String strip(String input) {
        if (input == null || input.isEmpty()) return "";
        StringBuilder out = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if ((c == SECTION || c == '&') && i + 1 < input.length()
                    && (CODES.indexOf(input.charAt(i + 1)) >= 0 || input.charAt(i + 1) == 'x' || input.charAt(i + 1) == '#')) {
                i++;
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }

    public static String f1(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    public static String f2(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    public static String f3(double v) {
        return String.format(Locale.ROOT, "%.3f", v);
    }

    public static String pct(double ratio) {
        return String.format(Locale.ROOT, "%.1f%%", ratio * 100.0D);
    }

    public static String format(String pattern, Object... args) {
        return String.format(Locale.ROOT, pattern, args);
    }

    public static String onOff(boolean value) {
        return value ? color("&aon") : color("&coff");
    }

    public static String yesNo(boolean value) {
        return value ? color("&ayes") : color("&cno");
    }

    /** A compact coloured meter, e.g. for VL or trust. */
    public static String bar(double value, double max, int width) {
        double ratio = max <= 0 ? 0 : Math.max(0.0D, Math.min(1.0D, value / max));
        int filled = (int) Math.round(ratio * width);
        String colour = ratio >= 0.75 ? "&c" : ratio >= 0.4 ? "&e" : "&a";
        StringBuilder b = new StringBuilder(color(colour));
        for (int i = 0; i < width; i++) {
            if (i == filled) b.append(color("&8"));
            b.append('|');
        }
        return b.toString();
    }

    public static String join(Collection<String> parts, String separator) {
        return String.join(separator, parts);
    }

    /** Pads/truncates to a fixed width for aligned chat tables. */
    public static String fit(String s, int width) {
        if (s == null) s = "";
        if (s.length() > width) return s.substring(0, Math.max(0, width - 1)) + "~";
        StringBuilder b = new StringBuilder(s);
        while (b.length() < width) b.append(' ');
        return b.toString();
    }

    /** Lower-case, trimmed, locale independent. */
    public static String lower(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    /** Shortens free text to keep chat lines and logs bounded. */
    public static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, Math.max(0, max - 3)) + "...";
    }

    /** Replaces control characters so client-supplied strings can be shown safely. */
    public static String sanitize(String s, int max) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(Math.min(s.length(), max));
        for (int i = 0; i < s.length() && b.length() < max; i++) {
            char c = s.charAt(i);
            if (c == SECTION) {
                b.append('&');
            } else if (Character.isISOControl(c)) {
                b.append('?');
            } else {
                b.append(c);
            }
        }
        if (s.length() > max) b.append("...");
        return b.toString();
    }
}
