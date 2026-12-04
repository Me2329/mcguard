package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.config.CheckConfig;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.data.PlayerRecord;
import com.mcserver.mcguard.network.BanStore;
import com.mcserver.mcguard.util.Durations;
import com.mcserver.mcguard.util.IpRange;
import com.mcserver.mcguard.util.Text;
import com.mcserver.mcguard.violation.PunishmentService;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Kicks, bans, warnings, the punishment log, freezing and muting. */
final class PunishCommands {

    private PunishCommands() { }

    static void register(McGuardCommand cmd, McGuardPlugin plugin) {
        registerPunish(cmd, plugin);
        registerModeration(cmd, plugin);
    }

    private static void registerPunish(McGuardCommand cmd, McGuardPlugin plugin) {
        String cat = "punish";

        cmd.add(cat, "kick", "<player> [reason]", Sub.Level.ADMIN, "Kicks a player and records it", c -> {
            Player p = c.player(0);
            String reason = c.rest(1, "Kicked by staff");
            plugin.punishments().kick(p, "&c" + reason, reason, c.by());
            c.ok(p.getName() + " kicked.");
        }, Arg.PLAYER, Arg.TEXT);

        cmd.add(cat, "ban", "<player> [duration] [reason]", Sub.Level.ADMIN, "Bans a player (online or offline); permanent without a duration", c ->
                ban(c, plugin, false, false), Arg.OFFLINE, Arg.DURATION, Arg.TEXT);

        cmd.add(cat, "tempban", "<player> <duration> [reason]", Sub.Level.ADMIN, "Bans a player for a time", c ->
                ban(c, plugin, true, false), Arg.OFFLINE, Arg.DURATION, Arg.TEXT);

        cmd.add(cat, "ipban", "<player|ip> [duration] [reason]", Sub.Level.ADMIN, "Bans a player's IP (and the player)", c ->
                ban(c, plugin, false, true), Arg.OFFLINE, Arg.DURATION, Arg.TEXT);

        cmd.add(cat, "unban", "<player|ip>", Sub.Level.ADMIN, "Lifts a McGuard ban", c -> {
            String target = c.req(0, "player or ip");
            int n = plugin.bans().remove(target);
            if (n == 0) throw Ctx.error("No McGuard ban matches " + target + ".");
            plugin.punishments().record(null, target, "unban", "unbanned", c.by(), 0L);
            c.ok("Removed " + n + " ban(s) for " + target + ".");
        }, Arg.BANNED);

        cmd.add(cat, "bans", "[page]", Sub.Level.VIEW, "Active McGuard bans", c -> {
            List<BanStore.Ban> list = plugin.bans().list();
            int pages = Math.max(1, (list.size() + 9) / 10);
            int page = Math.min(c.page(0), pages);
            c.header("Bans (" + list.size() + ") " + page + "/" + pages);
            if (list.isEmpty()) c.line("No active bans.");
            long now = System.currentTimeMillis();
            for (int i = (page - 1) * 10; i < Math.min(list.size(), page * 10); i++) {
                BanStore.Ban b = list.get(i);
                c.sender.sendMessage(Text.color(" &f" + b.target() + " &7"
                        + (b.expires == Durations.PERMANENT ? "permanent" : Durations.format(b.expires - now) + " left")
                        + " &8by " + b.by + " | ") + Text.sanitize(b.reason, 80));
            }
        }, Arg.PAGE);

        cmd.add(cat, "baninfo", "<player|ip>", Sub.Level.VIEW, "Details of a ban", c -> {
            String target = c.req(0, "player or ip");
            BanStore.Ban b = null;
            for (BanStore.Ban ban : plugin.bans().list()) {
                if (target.equalsIgnoreCase(ban.target()) || target.equalsIgnoreCase(ban.name) || target.equals(ban.ip)
                        || ban.uuid != null && target.equalsIgnoreCase(ban.uuid.toString())) {
                    b = ban;
                }
            }
            if (b == null) throw Ctx.error("No active McGuard ban for " + target + ".");
            c.header("Ban: " + b.target());
            c.kv("Player", b.name == null ? "-" : b.name);
            c.kv("IP", b.ip == null ? "-" : b.ip);
            c.kv("Reason", Text.sanitize(b.reason, 200));
            c.kv("By", b.by);
            c.kv("Since", Durations.stamp(b.created));
            c.kv("Expires", b.expires == Durations.PERMANENT ? "never" : Durations.stamp(b.expires));
        }, Arg.BANNED);

        cmd.add(cat, "banpurge", "", Sub.Level.ADMIN, "Removes expired bans now", c ->
                c.ok("Removed " + plugin.bans().purgeExpired() + " expired ban(s)."));

        cmd.add(cat, "warn", "<player> <reason>", Sub.Level.VIEW, "Warns a player (counts toward trust)", c -> {
            Player p = c.player(0);
            String reason = c.rest(1, null);
            if (reason == null) throw c.usage("missing reason");
            p.sendMessage(Text.color("&c&lWarning: &f") + Text.sanitize(reason, 200));
            plugin.punishments().record(p.getUniqueId(), p.getName(), "warn", reason, c.by(), 0L);
            c.ok(p.getName() + " warned.");
        }, Arg.PLAYER, Arg.TEXT);

        cmd.add(cat, "punish", "<player> <check> [reason]", Sub.Level.ADMIN, "Runs a check's configured punishment on a player now", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            CheckType t = c.check(1);
            CheckConfig cc = plugin.settings().check(t);
            if (cc.punish.equalsIgnoreCase("none")) throw Ctx.error(t.display + " has no punishment configured (punish: none).");
            String reason = c.rest(2, "Cheating (" + t.display + ")");
            plugin.punishments().execute(p, d, t, cc.punish, reason, c.by(), false);
            c.ok("Ran '" + cc.punish + "' on " + p.getName() + ".");
        }, Arg.PLAYER, Arg.CHECK, Arg.TEXT);

        cmd.add(cat, "punishlog", "[player]", Sub.Level.VIEW, "Recent kicks, bans, warnings and commands", c -> {
            List<PunishmentService.LogEntry> log = plugin.punishments().log(c.arg(0));
            c.header("Punishments" + (c.has(0) ? " of " + c.arg(0) : "") + " (" + log.size() + ")");
            if (log.isEmpty()) c.line("Nothing logged since the server started.");
            for (int i = 0; i < Math.min(15, log.size()); i++) {
                PunishmentService.LogEntry e = log.get(i);
                c.sender.sendMessage(Text.color(" &8" + Durations.ago(e.time) + " &f" + e.player + " &c" + e.type + " &7by " + e.by + " &8| ")
                        + Text.sanitize(e.reason, 80));
            }
        }, Arg.OFFLINE);

        cmd.add(cat, "punishments", "<player>", Sub.Level.VIEW, "Lifetime punishment history from the player's record", c -> {
            String name = c.req(0, "player");
            c.async(() -> {
                PlayerRecord r = PlayerCommands.find(plugin, name);
                c.header("Punishment history of " + r.name);
                synchronized (r) {
                    if (r.punishments.isEmpty()) c.line("None.");
                    for (PlayerRecord.Punishment pu : r.punishments) {
                        c.sender.sendMessage(Text.color(" &8" + Durations.stamp(pu.time) + " &c" + pu.type
                                + (pu.duration > 0 ? " &7" + Durations.format(pu.duration) : "") + " &7by " + pu.by + " &8| ")
                                + Text.sanitize(pu.reason, 80));
                    }
                }
            });
        }, Arg.OFFLINE);

        Common.setting(cmd, plugin, cat, "autokick", "punishments.autokick", Arg.BOOL, "Lets checks kick automatically");
        Common.setting(cmd, plugin, cat, "autoban", "punishments.autoban", Arg.BOOL, "Lets checks ban automatically");
        Common.setting(cmd, plugin, cat, "announce", "punishments.announce", Arg.BOOL, "Tells staff about every punishment");
        Common.setting(cmd, plugin, cat, "banduration", "punishments.default-ban-duration", Arg.DURATION, "Length of 'ban' punishments");
        Common.setting(cmd, plugin, cat, "kickmessage", "punishments.kick-message", Arg.TEXT, "Kick screen text ({check}, {reason})");
        Common.setting(cmd, plugin, cat, "banmessage", "punishments.ban-message", Arg.TEXT, "Ban screen text ({reason}, {expires}, {by})");
        Common.setting(cmd, plugin, cat, "totalvl kick", "punishments.total-vl-kick", Arg.NUMBER, "Kick when a player's total VL reaches this (0 = off)");
        Common.setting(cmd, plugin, cat, "totalvl ban", "punishments.total-vl-ban", Arg.NUMBER, "Ban when a player's total VL reaches this (0 = off)");
    }

    private static final String SHARED_IP = "{ip} is a proxy/loopback address shared by every player on this connection; "
            + "an IP ban would lock everyone out. Ban the player instead, or enable IP forwarding on your proxy.";

    private static void ban(Ctx c, McGuardPlugin plugin, boolean needDuration, boolean ip) {
        String target = c.req(0, ip ? "player or ip" : "player");
        long duration = Durations.PERMANENT;
        int reasonFrom = 1;
        if (c.isDuration(1)) {
            duration = c.duration(1);
            reasonFrom = 2;
        } else if (needDuration) {
            throw c.usage("missing duration (e.g. 7d)");
        }
        String reason = c.rest(reasonFrom, "Banned by staff");
        String by = c.by();
        long ms = duration;
        Player online = Bukkit.getPlayerExact(target);
        if (online != null) {
            PlayerData d = plugin.players().get(online.getUniqueId());
            String addr = ip && d != null && !d.ip.equals("?") ? d.ip : null;
            if (ip && addr == null) throw Ctx.error("Could not read " + online.getName() + "'s IP.");
            if (ip && IpRange.isShared(addr)) throw Ctx.error(SHARED_IP.replace("{ip}", addr));
            plugin.punishments().ban(by, online.getUniqueId(), online.getName(), addr, ms, reason, false);
            c.ok(online.getName() + (addr != null ? " and their IP" : "") + " banned " + (ms > 0 ? "for " + Durations.format(ms) : "permanently") + ".");
            return;
        }
        if (ip && IpRange.isShared(target)) throw Ctx.error(SHARED_IP.replace("{ip}", target));
        if (ip && IpRange.parse(target) != null) {
            plugin.punishments().ban(by, null, null, target, ms, reason, false);
            c.ok("IP " + target + " banned " + (ms > 0 ? "for " + Durations.format(ms) : "permanently") + ".");
            return;
        }
        c.async(() -> {
            PlayerRecord r = plugin.records().find(target);
            if (r == null) throw Ctx.error("No player or record named '" + target + "'.");
            String addr = null;
            UUID id;
            String name;
            synchronized (r) {
                id = r.uuid;
                name = r.name;
                if (ip) addr = r.lastIp();
            }
            if (ip && addr == null) throw Ctx.error("No IP is recorded for " + name + ".");
            if (ip && IpRange.isShared(addr)) throw Ctx.error(SHARED_IP.replace("{ip}", addr));
            String fAddr = addr;
            plugin.scheduler().global(() -> plugin.punishments().ban(by, id, name, fAddr, ms, reason, false));
            c.ok(name + (fAddr != null ? " and their last IP" : "") + " banned " + (ms > 0 ? "for " + Durations.format(ms) : "permanently") + ".");
        });
    }

    // ================================================================== freeze & mute

    private static void registerModeration(McGuardCommand cmd, McGuardPlugin plugin) {
        String cat = "moderation";

        cmd.add(cat, "freeze", "<player> [reason]", Sub.Level.VIEW, "Freezes a player for a screenshare (no moving, hitting, items)", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            if (d.frozen) throw Ctx.error(p.getName() + " is already frozen.");
            String reason = c.rest(1, "Staff check");
            String by = c.by();
            c.onTarget(p, () -> plugin.playerChecks().freeze(p, d, reason, by));
            c.ok(p.getName() + " frozen. Unfreeze with /mcguard unfreeze " + p.getName() + ".");
        }, Arg.PLAYER, Arg.TEXT);

        cmd.add(cat, "unfreeze", "<player>", Sub.Level.VIEW, "Unfreezes a player", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            if (!d.frozen) throw Ctx.error(p.getName() + " is not frozen.");
            String by = c.by();
            c.onTarget(p, () -> plugin.playerChecks().unfreeze(p, d, by));
            c.ok(p.getName() + " unfrozen.");
        }, Arg.PLAYER);

        cmd.add(cat, "frozen", "", Sub.Level.VIEW, "Lists frozen players", c -> {
            c.header("Frozen players");
            int n = 0;
            for (PlayerData d : plugin.players().all()) {
                if (!d.frozen) continue;
                n++;
                c.sender.sendMessage(Text.color(" &b" + d.name + " &8| ") + Text.sanitize(d.freezeReason, 80));
            }
            if (n == 0) c.line("Nobody is frozen.");
        });

        cmd.add(cat, "freezeall", "[reason]", Sub.Level.ADMIN, "Freezes everyone without mcguard.staff", c -> {
            String reason = c.rest(0, "Server-wide freeze");
            String by = c.by();
            int n = 0;
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.hasPermission("mcguard.staff")) continue;
                PlayerData d = plugin.players().get(p.getUniqueId());
                if (d == null || d.frozen) continue;
                plugin.scheduler().entity(p, () -> plugin.playerChecks().freeze(p, d, reason, by));
                n++;
            }
            c.ok("Freezing " + n + " players.");
        }, Arg.TEXT);

        cmd.add(cat, "unfreezeall", "", Sub.Level.ADMIN, "Unfreezes everyone", c -> {
            String by = c.by();
            int n = 0;
            for (Player p : Bukkit.getOnlinePlayers()) {
                PlayerData d = plugin.players().get(p.getUniqueId());
                if (d == null || !d.frozen) continue;
                plugin.scheduler().entity(p, () -> plugin.playerChecks().unfreeze(p, d, by));
                n++;
            }
            c.ok("Unfreezing " + n + " players.");
        });

        cmd.add(cat, "mute", "<player> <duration> [reason]", Sub.Level.VIEW, "Mutes a player (chat and blocked commands); survives relogs", c -> {
            String name = c.req(0, "player");
            long ms = c.duration(1);
            String reason = c.rest(2, "");
            long until = ms == Durations.PERMANENT ? Long.MAX_VALUE / 2 : System.currentTimeMillis() + ms;
            Player p = Bukkit.getPlayerExact(name);
            if (p != null) {
                PlayerData d = plugin.players().get(p.getUniqueId());
                if (d != null) {
                    d.mutedUntil = until;
                    d.muteReason = reason;
                }
                p.sendMessage(Text.color(plugin.settings().muteMessage
                        .replace("{time}", ms == Durations.PERMANENT ? "ever" : Durations.format(ms))
                        .replace("{reason}", reason.isEmpty() ? "muted by staff" : Text.sanitize(reason, 120))));
            }
            String by = c.by();
            c.async(() -> {
                PlayerRecord r = PlayerCommands.find(plugin, name);
                synchronized (r) {
                    r.mutedUntil = until;
                    r.muteReason = reason;
                    r.dirty = true;
                }
                plugin.records().save(r);
                plugin.punishments().record(r.uuid, r.name, "mute", reason.isEmpty() ? "muted" : reason, by,
                        ms == Durations.PERMANENT ? 0L : ms);
                c.ok(r.name + " muted " + (ms == Durations.PERMANENT ? "permanently" : "for " + Durations.format(ms)) + ".");
            });
        }, Arg.OFFLINE, Arg.DURATION, Arg.TEXT);

        cmd.add(cat, "unmute", "<player>", Sub.Level.VIEW, "Lifts a mute", c -> {
            String name = c.req(0, "player");
            Player p = Bukkit.getPlayerExact(name);
            if (p != null) {
                PlayerData d = plugin.players().get(p.getUniqueId());
                if (d != null) d.mutedUntil = 0L;
                p.sendMessage(Text.color("&aYou can chat again."));
            }
            c.async(() -> {
                PlayerRecord r = PlayerCommands.find(plugin, name);
                synchronized (r) {
                    r.mutedUntil = 0L;
                    r.muteReason = "";
                    r.dirty = true;
                }
                plugin.records().save(r);
                c.ok(r.name + " unmuted.");
            });
        }, Arg.OFFLINE);

        cmd.add(cat, "muted", "", Sub.Level.VIEW, "Lists muted players who are online", c -> {
            long now = System.currentTimeMillis();
            c.header("Muted players online");
            int n = 0;
            for (PlayerData d : plugin.players().all()) {
                if (d.mutedUntil <= now) continue;
                n++;
                c.sender.sendMessage(Text.color(" &6" + d.name + " &7" + (d.mutedUntil > now + 3_153_600_000_000L
                        ? "permanent" : Durations.format(d.mutedUntil - now)) + " &8| ") + Text.sanitize(d.muteReason, 80));
            }
            if (n == 0) c.line("Nobody online is muted.");
        });

        cmd.add(cat, "freezemessage", "[text]", Sub.Level.ADMIN, "Message frozen players see ({reason}, {staff})", c -> {
            String text = c.rest(0, null);
            if (text == null) {
                Common.showValue(c, "freeze.message");
                return;
            }
            plugin.configs().set("freeze.message", text);
            c.ok("Freeze message updated.");
        }, Arg.TEXT);

        cmd.add(cat, "freezespot", "<player>", Sub.Level.VIEW, "Teleports you to where a frozen player was frozen", c -> {
            Player me = c.self();
            Player p = c.player(0);
            PlayerData d = c.data(p);
            Location at = d.freezeAt;
            if (!d.frozen || at == null) throw Ctx.error(p.getName() + " is not frozen.");
            plugin.scheduler().entity(me, () -> com.mcserver.mcguard.platform.Compat.teleport(me, at));
            c.ok("Teleporting to " + p.getName() + "'s freeze spot.");
        }, Arg.PLAYER).playerOnly();
    }
}
