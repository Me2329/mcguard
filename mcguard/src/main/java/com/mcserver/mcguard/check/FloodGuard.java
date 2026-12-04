package com.mcserver.mcguard.check;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.config.CheckConfig;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.util.RateCounter;
import org.bukkit.entity.Player;

/**
 * Per-player packet/event flood guard. Crash and lag clients send thousands
 * of interactions, inventory clicks, book edits or plugin channel messages a
 * second; vanilla clients stay far below the per-second limits configured in
 * {@code checks.flood.limits}. Above the limit the event is cancelled and the
 * player flagged (at most once a second per type); far above it the player is
 * kicked and the attack monitor is told, so floods by many bots at once are
 * reported as an attack.
 */
public final class FloodGuard {

    private final McGuardPlugin plugin;

    public FloodGuard(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    /** Current per-second limit for a type; 0 or less disables it. */
    public int limit(FloodType type) {
        return plugin.settings().check(CheckType.FLOOD).integer("limits." + type.id(), type.defaultLimit);
    }

    /**
     * Counts one event. Safe from any thread.
     *
     * @return true when the event should be cancelled
     */
    public boolean hit(Player p, PlayerData d, FloodType type) {
        Settings s = plugin.settings();
        if (!s.enabled || d == null) return false;
        CheckConfig cc = s.check(CheckType.FLOOD);
        if (!cc.enabled) return false;
        long now = System.currentTimeMillis();
        RateCounter rc = d.flood.counter(type);
        long count = rc.add(now);
        int limit = cc.integer("limits." + type.id(), type.defaultLimit);
        if (limit <= 0 || count <= limit) return false;
        if (!plugin.violations().active(p, d, CheckType.FLOOD)) return false;

        double kickAt = limit * Math.max(1.5, cc.num("kick-multiplier", 3.0));
        if (count > kickAt && cc.flag("kick", true)) {
            int i = type.ordinal();
            if (now - d.flood.lastKick[i] > 5_000L) {
                d.flood.lastKick[i] = now;
                d.flood.lastFlag[i] = now;
                plugin.attack().onPacketFlood();
                plugin.violations().flag(p, d, CheckType.FLOOD, 3.0, count + " " + type.id() + " packets in one second (kicked)");
                plugin.punishments().kick(p, cc.str("kick-message", "&cDisconnected: too many packets"),
                        "packet flood (" + type.id() + ")", "McGuard");
            }
            return true;
        }
        int i = type.ordinal();
        if (now - d.flood.lastFlag[i] >= 1_000L) {
            d.flood.lastFlag[i] = now;
            plugin.violations().flag(p, d, CheckType.FLOOD, 1.0 + (count - limit) / (double) limit,
                    count + " " + type.id() + " events in one second (limit " + limit + ")");
        }
        return s.mode.cancels && cc.cancel;
    }

    /** Events counted in the last second, for /mcguard flood info. */
    public long rate(PlayerData d, FloodType type) {
        return d.flood.counter(type).count(System.currentTimeMillis());
    }
}
