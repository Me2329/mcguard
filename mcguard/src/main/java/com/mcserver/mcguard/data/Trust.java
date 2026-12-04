package com.mcserver.mcguard.data;

/**
 * Trust score 0-100. New players start around 55; playtime, account age and
 * staff verification raise it; violations, cheat signatures, spoofed brands and
 * past punishments lower it. Used for alert context, the suspects list and to
 * decide who may join while an attack is in progress.
 */
public final class Trust {

    private Trust() { }

    public static int compute(PlayerData d, PlayerRecord r, long now) {
        double score = 55.0;
        if (r != null) {
            synchronized (r) {
                score += Math.min(25.0, r.playtimeMs / 3_600_000.0);
                score += Math.min(12.0, Math.max(0L, now - r.firstSeen) / 86_400_000.0 * 0.5);
                score -= Math.min(30.0, r.punishments.size() * 8.0);
                score -= Math.min(20.0, r.totalFlags() * 0.04);
                score -= Math.min(10.0, r.warnings * 3.0);
                if (r.verified) score += 10.0;
            }
        }
        if (d != null) {
            score -= Math.min(45.0, d.totalVl() * 0.6);
            score -= Math.min(40.0, d.client.cheatSignals * 20.0);
            if (d.client.spoofSuspected) score -= 15.0;
            if (d.verified) score += 5.0;
        }
        return (int) Math.max(0L, Math.min(100L, Math.round(score)));
    }

    public static String color(int trust) {
        if (trust >= 70) return "&a";
        if (trust >= 45) return "&e";
        if (trust >= 25) return "&6";
        return "&c";
    }
}
