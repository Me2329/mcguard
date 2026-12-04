package com.mcserver.mcguard.data;

import com.mcserver.mcguard.check.CheckType;

/** One recorded detection, kept in the player's session history and the log. */
public final class FlagEntry {

    public final long time;
    public final CheckType check;
    public final double vl;
    public final double severity;
    public final String detail;
    public final String world;
    public final double x;
    public final double y;
    public final double z;
    public final int ping;
    public final double tps;

    public FlagEntry(long time, CheckType check, double vl, double severity, String detail,
                     String world, double x, double y, double z, int ping, double tps) {
        this.time = time;
        this.check = check;
        this.vl = vl;
        this.severity = severity;
        this.detail = detail == null ? "" : detail;
        this.world = world == null ? "?" : world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.ping = ping;
        this.tps = tps;
    }
}
