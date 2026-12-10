package com.mcserver.mcguard.listener;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.data.PlayerRecord;
import com.mcserver.mcguard.data.Trust;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.UUID;

/** Session bookkeeping: player data, persistent records and the per-player timer. */
public final class CoreListener implements Listener {

    private final McGuardPlugin plugin;

    public CoreListener(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        track(e.getPlayer());
        plugin.roleSync().refresh(e.getPlayer());
    }

    /** Starts tracking a player: on join, and for everyone online after a reload. Player's thread. */
    public PlayerData track(Player p) {
        PlayerData d = plugin.players().create(p);
        long now = System.currentTimeMillis();
        PlayerRecord r = plugin.records().loadOrCreate(p.getUniqueId(), p.getName());
        synchronized (r) {
            r.name = p.getName();
            if (r.firstSeen == 0L) r.firstSeen = now;
            r.lastSeen = now;
            r.sessions++;
            r.dirty = true;
        }
        plugin.records().noteIp(r, d.ip, now);
        d.verified = r.verified;
        synchronized (r) {
            if (r.mutedUntil > now) {
                d.mutedUntil = r.mutedUntil;
                d.muteReason = r.muteReason == null ? "" : r.muteReason;
            }
        }
        plugin.alerts().watchEvent(d, "joined" + (d.bedrock ? " (Bedrock)" : "") + " from " + d.ip);
        plugin.startPlayerTimer(p, d);
        return d;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        plugin.roleSync().forget(id);
        PlayerData d = plugin.players().get(id);
        plugin.stopPlayerTimer(id);
        if (d == null) return;
        long now = System.currentTimeMillis();
        plugin.playerChecks().onQuit(p, d);
        plugin.client().onQuit(p, d);
        PlayerRecord r = plugin.records().cached(id);
        if (r != null) {
            synchronized (r) {
                r.lastSeen = now;
                r.playtimeMs += Math.max(0L, now - d.joinTime);
                r.lastTrust = Trust.compute(d, r, now);
                r.dirty = true;
            }
            plugin.records().unload(id);
        }
        plugin.alerts().watchEvent(d, "left after " + com.mcserver.mcguard.util.Durations.format(now - d.joinTime));
        plugin.players().remove(id);
        d.player = null;
    }
}
