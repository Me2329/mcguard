package com.mcserver.mcguard.violation;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.config.CheckConfig;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.data.PlayerRecord;
import com.mcserver.mcguard.network.BanStore;
import com.mcserver.mcguard.platform.Compat;
import com.mcserver.mcguard.util.Durations;
import com.mcserver.mcguard.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Turns VL into consequences. Automatic kicks and bans are gated by
 * {@code punishments.autokick/autoban} and by the mode (observe never punishes).
 * Bans are kept in McGuard's own list (bans.yml) and enforced at login, so they
 * work identically on every server software and version.
 */
public final class PunishmentService {

    public static final class LogEntry {
        public final long time;
        public final String player;
        public final String type;
        public final String reason;
        public final String by;

        LogEntry(long time, String player, String type, String reason, String by) {
            this.time = time;
            this.player = player;
            this.type = type;
            this.reason = reason;
            this.by = by;
        }
    }

    private final McGuardPlugin plugin;
    private final ConcurrentLinkedDeque<LogEntry> log = new ConcurrentLinkedDeque<>();

    public PunishmentService(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    /** Called after every flag. */
    public void evaluate(Player p, PlayerData d, CheckType t, double vl, CheckConfig c) {
        Settings s = plugin.settings();
        if (!s.mode.punishes) return;
        long now = System.currentTimeMillis();
        if (now - d.lastPunish < 3000L) return;
        String action = c.punish == null ? "none" : c.punish.trim();
        if (c.punishVl > 0 && vl >= c.punishVl && !action.equalsIgnoreCase("none")) {
            d.lastPunish = now;
            execute(p, d, t, action, "McGuard: " + t.display + " (VL " + Math.round(vl) + ")", "McGuard", true);
            d.setVl(t, c.punishVl * 0.5);
            return;
        }
        double total = d.totalVl();
        if (s.totalBanVl > 0 && total >= s.totalBanVl) {
            d.lastPunish = now;
            execute(p, d, t, "ban", "McGuard: total VL " + Math.round(total), "McGuard", true);
        } else if (s.totalKickVl > 0 && total >= s.totalKickVl) {
            d.lastPunish = now;
            execute(p, d, t, "kick", "McGuard: total VL " + Math.round(total), "McGuard", true);
            for (CheckType ct : CheckType.values()) d.setVl(ct, d.vl(ct) * 0.5);
        }
    }

    /**
     * Runs a punishment action string ({@code kick}, {@code ban}, {@code tempban:7d}, {@code command:...}).
     *
     * @param automatic true when triggered by VL (respects autokick/autoban)
     */
    public void execute(Player p, PlayerData d, CheckType t, String action, String reason, String by, boolean automatic) {
        Settings s = plugin.settings();
        String a = action.trim();
        String lower = a.toLowerCase(Locale.ROOT);
        if (lower.equals("kick")) {
            if (automatic && !s.autokick) {
                plugin.alerts().staff("&e" + d.name + " &7would be kicked for &f" + t.display + " &8(autokick is off)", AlertService.PERM_ALERTS);
                return;
            }
            kick(p, s.kickMessage.replace("{check}", t.display).replace("{reason}", reason), reason, by);
        } else if (lower.equals("ban") || lower.startsWith("tempban:")) {
            if (automatic && !s.autoban) {
                plugin.alerts().staff("&c" + d.name + " &7would be banned for &f" + t.display + " &8(autoban is off)", AlertService.PERM_ALERTS);
                return;
            }
            long duration = lower.equals("ban") ? s.defaultBanMs : orDefault(Durations.parse(a.substring(8)), s.defaultBanMs);
            ban(by, d.uuid, d.name, null, duration, reason, false);
        } else if (lower.startsWith("command:")) {
            if (automatic && !s.autokick) {
                plugin.alerts().staff("&e" + d.name + " &7would trigger &f" + a + " &8(autokick is off)", AlertService.PERM_ALERTS);
                return;
            }
            String cmd = a.substring(8).trim()
                    .replace("{player}", d.name)
                    .replace("{uuid}", d.uuid.toString())
                    .replace("{check}", t.id)
                    .replace("{vl}", Long.toString(Math.round(d.vl(t))));
            console(cmd);
            record(d.uuid, d.name, "command", cmd, by, 0L);
        }
    }

    private static long orDefault(Long v, long def) {
        return v == null ? def : v;
    }

    /** The staff member's name with their role tag ("[Mod] Alex"), or McGuard. */
    private String byTag(String by) {
        String who = by == null ? "McGuard" : Text.sanitize(by, 48);
        if (by == null || plugin.roles() == null || !plugin.settings().rolesEnabled) return "&f" + who;
        return plugin.roles().tagged(who).replace(who, "&f" + who);
    }

    public void kick(Player p, String message, String reason, String by) {
        PlayerData d = plugin.players().get(p.getUniqueId());
        String name = p.getName();
        plugin.scheduler().entity(p, () -> Compat.kick(p, Text.color(message)));
        record(p.getUniqueId(), name, "kick", reason, by, 0L);
        if (plugin.settings().announce) {
            plugin.alerts().staff("&c" + name + " &7was kicked by " + byTag(by) + " &8(" + Text.sanitize(reason, 80) + ")", AlertService.PERM_ALERTS);
        }
        if (d != null) d.lastPunish = System.currentTimeMillis();
    }

    /**
     * Bans a player (and optionally an IP), kicking them if online.
     *
     * @param duration ms, or {@link Durations#PERMANENT}
     */
    public void ban(String by, UUID uuid, String name, String ip, long duration, String reason, boolean silent) {
        BanStore bans = plugin.bans();
        long now = System.currentTimeMillis();
        long expires = duration <= 0 ? Durations.PERMANENT : now + duration;
        bans.add(new BanStore.Ban(uuid, name, ip, reason, by, now, expires));
        record(uuid, name, duration <= 0 ? "ban" : "tempban", reason, by, Math.max(0L, duration));
        Player online = uuid != null ? Bukkit.getPlayer(uuid) : (name != null ? Bukkit.getPlayerExact(name) : null);
        // colour the configured template first: the reason can contain client-supplied text
        String why = Text.sanitize(reason, 200);
        String who = by == null ? "McGuard" : Text.sanitize(by, 48);
        String length = duration <= 0 ? "permanent" : Durations.format(duration);
        String msg = Text.color(plugin.settings().banMessage)
                .replace("{reason}", why)
                .replace("{expires}", expires == Durations.PERMANENT ? "never" : Durations.format(expires - now))
                .replace("{by}", who);
        if (online != null) {
            plugin.scheduler().entity(online, () -> Compat.kick(online, msg));
        }
        if (ip != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getAddress() != null && p.getAddress().getAddress() != null
                        && ip.equals(p.getAddress().getAddress().getHostAddress()) && p != online) {
                    plugin.scheduler().entity(p, () -> Compat.kick(p, msg));
                }
            }
        }
        for (String c : plugin.settings().banCommands) {
            if (c == null || c.trim().isEmpty()) continue;
            console(c.replace("{player}", name == null ? "?" : name).replace("{reason}", why)
                    .replace("{uuid}", uuid == null ? "" : uuid.toString()).replace("{duration}", length)
                    .replace("{by}", who).replace("{ip}", ip == null ? "" : ip));
        }
        if (!silent && plugin.settings().announce) {
            plugin.alerts().staff("&c" + (name == null ? ip : name) + " &7was banned"
                    + (duration > 0 ? " for &f" + Durations.format(duration) : " &fpermanently")
                    + " &7by " + byTag(by) + " &8(" + Text.sanitize(reason, 80) + ")", AlertService.PERM_ALERTS);
        }
        if (plugin.settings().webhookEnabled && plugin.settings().webhookPunish) {
            plugin.webhook().queue(":hammer: **" + (name == null ? ip : name) + "** banned by " + by
                    + (duration > 0 ? " for " + Durations.format(duration) : " permanently") + " - " + reason);
        }
    }

    public void console(String command) {
        plugin.scheduler().global(() -> {
            try {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
            } catch (Throwable e) {
                plugin.getLogger().warning("Punishment command failed: " + command + " (" + e.getMessage() + ")");
            }
        });
    }

    public void record(UUID uuid, String name, String type, String reason, String by, long duration) {
        long now = System.currentTimeMillis();
        log.addFirst(new LogEntry(now, name == null ? "?" : name, type, reason, by));
        while (log.size() > 300) log.pollLast();
        plugin.logger().punishment(name, type, reason, by, duration);
        if (uuid != null) {
            PlayerRecord r = plugin.records().cached(uuid);
            if (r == null) r = plugin.records().find(uuid.toString());
            if (r != null) {
                synchronized (r) {
                    r.punishments.add(new PlayerRecord.Punishment(now, type, reason, by, duration));
                    if (type.equals("warn")) r.warnings++;
                    r.dirty = true;
                }
                plugin.records().save(r);
            }
        }
    }

    public List<LogEntry> log(String player) {
        List<LogEntry> out = new ArrayList<>();
        for (LogEntry e : log) {
            if (player == null || e.player.equalsIgnoreCase(player)) out.add(e);
        }
        return out;
    }
}
