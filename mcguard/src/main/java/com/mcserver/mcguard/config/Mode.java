package com.mcserver.mcguard.config;

import java.util.Locale;

/** Global enforcement mode. */
public enum Mode {
    /** Detect and alert only: never cancel, set back or punish. Use while tuning. */
    OBSERVE(1.0, false, false, "Alerts only. Nothing is cancelled or punished."),
    /** Default: cancel/set back cheating actions, punish at configured VLs. */
    BALANCED(1.0, true, true, "Cancels cheats and punishes at the configured VLs."),
    /** Tighter buffers and tolerances. */
    STRICT(0.85, true, true, "15% tighter tolerances than balanced."),
    /** Tightest: for events, tournaments or when a cheater is suspected. */
    PARANOID(0.7, true, true, "30% tighter tolerances; expect more false positives.");

    public final double factor;
    public final boolean cancels;
    public final boolean punishes;
    public final String description;

    Mode(double factor, boolean cancels, boolean punishes, String description) {
        this.factor = factor;
        this.cancels = cancels;
        this.punishes = punishes;
        this.description = description;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Mode parse(String s, Mode def) {
        if (s == null) return def;
        String n = s.trim().toUpperCase(Locale.ROOT);
        if (n.equals("SILENT") || n.equals("MONITOR") || n.equals("TEST")) return OBSERVE;
        if (n.equals("NORMAL") || n.equals("DEFAULT")) return BALANCED;
        for (Mode m : values()) {
            if (m.name().equals(n)) return m;
        }
        return def;
    }

    /** Global sensitivity level: multiplier applied to every check's buffers/tolerances. */
    public static double sensitivity(String level) {
        if (level == null) return 1.0;
        switch (level.trim().toLowerCase(Locale.ROOT)) {
            case "low":
                return 1.3;
            case "high":
                return 0.85;
            case "extreme":
                return 0.7;
            case "normal":
            case "medium":
            default:
                return 1.0;
        }
    }

    public static boolean validSensitivity(String level) {
        if (level == null) return false;
        String l = level.trim().toLowerCase(Locale.ROOT);
        return l.equals("low") || l.equals("normal") || l.equals("medium") || l.equals("high") || l.equals("extreme");
    }
}
