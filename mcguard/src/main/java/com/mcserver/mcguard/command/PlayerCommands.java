package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.check.CombatChecks;
import com.mcserver.mcguard.data.FlagEntry;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.data.PlayerRecord;
import com.mcserver.mcguard.data.Trust;
import com.mcserver.mcguard.platform.Compat;
import com.mcserver.mcguard.util.Durations;
import com.mcserver.mcguard.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Player profiles, violation levels, history, exemptions, notes and lookups. */
final class PlayerCommands {

    private PlayerCommands() { }

    static void register(McGuardCommand cmd, McGuardPlugin plugin) {
        String cat = "players";

        cmd.add(cat, "player", "<player>", Sub.Level.VIEW, "Full profile: violations, trust, client, state", c -> {
            Player p = Bukkit.getPlayerExact(c.req(0, "player"));
            if (p == null) {
                lookup(c, plugin, c.arg(0));
                return;
            }
            PlayerData d = c.data(p);
            PlayerRecord r = Common.record(plugin, p);
            long now = System.currentTimeMillis();
            int trust = Trust.compute(d, r, now);
            c.header(p.getName() + " " + Common.state(d));
            c.kv("Trust", Text.color(Trust.color(trust) + trust + "/100"));
            c.kv("Total VL", Text.f1(d.totalVl()) + " (" + d.totalFlags() + " flags this session)");
            c.kv("Ping", d.ping() + " ms");
            c.kv("Client", d.client.brandOr("unknown") + (d.client.mods.isEmpty() ? "" : " + " + d.client.mods.size() + " mods"));
            c.kv("Online for", Durations.format(now - d.joinTime));
            synchronized (r) {
                c.kv("Playtime", Durations.format(r.playtimeMs + (now - d.joinTime)) + " over " + r.sessions + " sessions");
                c.kv("Lifetime flags", r.totalFlags() + ", punishments " + r.punishments.size() + ", warnings " + r.warnings);
            }
            List<CheckType> active = new ArrayList<>();
            for (CheckType t : CheckType.values()) {
                if (d.vl(t) > 0.0) active.add(t);
            }
            active.sort((a, b) -> Double.compare(d.vl(b), d.vl(a)));
            for (int i = 0; i < Math.min(8, active.size()); i++) {
                CheckType t = active.get(i);
                c.line(Text.fit(t.display, 13) + " " + Common.meter(d.vl(t), plugin.settings().check(t).punishVl));
            }
            Compat.clickable(c.sender, Text.color("&8[&bhistory&8] "), Text.color("&7Recent flags"), "/mcguard history " + p.getName());
        }, Arg.OFFLINE);

        cmd.add(cat, "vl", "<player> [check]", Sub.Level.VIEW, "Violation levels of a player", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            if (c.has(1)) {
                CheckType t = c.check(1);
                c.kv(p.getName() + " " + t.display, Text.f1(d.vl(t)) + " VL, " + d.flags(t) + " flags, last "
                        + Durations.ago(d.lastFlag(t)));
                return;
            }
            c.header(p.getName() + " - total VL " + Text.f1(d.totalVl()));
            boolean any = false;
            for (CheckType t : CheckType.values()) {
                if (d.vl(t) <= 0.0 && d.flags(t) == 0) continue;
                any = true;
                c.line(Text.fit(t.display, 13) + " " + Common.meter(d.vl(t), plugin.settings().check(t).punishVl)
                        + Text.color(" &8(" + d.flags(t) + " flags)"));
            }
            if (!any) c.line("Clean.");
        }, Arg.PLAYER, Arg.CHECK);

        cmd.add(cat, "setvl", "<player> <check> <value>", Sub.Level.ADMIN, "Sets a player's VL for one check", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            CheckType t = c.check(1);
            double v = c.number(2, 0.0, 100_000.0);
            d.setVl(t, v);
            c.ok(p.getName() + " " + t.display + " VL set to " + Text.f1(v) + ".");
        }, Arg.PLAYER, Arg.CHECK, Arg.NUMBER);

        cmd.add(cat, "reset", "<player> [check|all]", Sub.Level.ADMIN, "Clears a player's violations", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            CheckType t = c.checkOrAll(1);
            d.reset(t);
            c.ok("Reset " + (t == null ? "all" : t.display) + " violations of " + p.getName() + ".");
        }, Arg.PLAYER, Arg.CHECK_ALL);

        cmd.add(cat, "resetall", "[check|all]", Sub.Level.ADMIN, "Clears violations of everyone online", c -> {
            CheckType t = c.checkOrAll(0);
            int n = 0;
            for (PlayerData d : plugin.players().all()) {
                d.reset(t);
                n++;
            }
            c.ok("Reset " + (t == null ? "all" : t.display) + " violations of " + n + " players.");
        }, Arg.CHECK_ALL);

        cmd.add(cat, "history", "<player> [page]", Sub.Level.VIEW, "Recent flags of a player with details", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            List<FlagEntry> list = new ArrayList<>(d.history);
            int pages = Math.max(1, (list.size() + 9) / 10);
            int page = Math.min(c.page(1), pages);
            c.header(p.getName() + " flags (" + page + "/" + pages + ")");
            if (list.isEmpty()) c.line("No flags this session.");
            for (int i = (page - 1) * 10; i < Math.min(list.size(), page * 10); i++) {
                FlagEntry e = list.get(i);
                c.sender.sendMessage(Text.color(" &8" + Durations.ago(e.time) + " &b" + e.check.display + " &7vl &f"
                        + Text.f1(e.vl) + " &7ping &f" + e.ping + " &8| ") + Text.sanitize(e.detail, 120));
            }
        }, Arg.PLAYER, Arg.PAGE);

        cmd.add(cat, "flags", "<player>", Sub.Level.VIEW, "Flag counts this session and lifetime", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            PlayerRecord r = Common.record(plugin, p);
            c.header("Flags of " + p.getName());
            Map<String, Integer> life;
            synchronized (r) {
                life = new LinkedHashMap<>(r.flagTotals);
            }
            for (CheckType t : CheckType.values()) {
                int session = d.flags(t);
                Integer total = life.get(t.id);
                if (session == 0 && (total == null || total == 0)) continue;
                c.line(Text.fit(t.display, 13) + " &fsession " + session + " &7lifetime " + (total == null ? 0 : total));
            }
        }, Arg.PLAYER);

        cmd.add(cat, "trust", "<player>", Sub.Level.VIEW, "Trust score and what lowers or raises it", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            PlayerRecord r = Common.record(plugin, p);
            int trust = Trust.compute(d, r, System.currentTimeMillis());
            c.header("Trust of " + p.getName() + ": " + trust);
            synchronized (r) {
                c.kv("Playtime", Durations.format(r.playtimeMs));
                c.kv("Account age", Durations.ago(r.firstSeen));
                c.kv("Punishments", r.punishments.size());
                c.kv("Lifetime flags", r.totalFlags());
                c.kv("Warnings", r.warnings);
                c.kv("Verified", Text.yesNo(r.verified || d.verified));
            }
            c.kv("Session VL", Text.f1(d.totalVl()));
            c.kv("Hack-client signals", d.client.cheatSignals);
            c.kv("Brand spoof suspected", Text.yesNo(d.client.spoofSuspected));
        }, Arg.PLAYER);

        cmd.add(cat, "exempt", "<player> [check|all] [duration]", Sub.Level.ADMIN, "Temporarily exempts a player (default all, 10m)", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            CheckType t = null;
            int durIndex = 1;
            if (c.has(1) && !c.isDuration(1)) {
                t = c.checkOrAll(1);
                durIndex = 2;
            }
            long ms = c.has(durIndex) ? c.duration(durIndex) : 600_000L;
            long until = ms == Durations.PERMANENT ? Long.MAX_VALUE : System.currentTimeMillis() + ms;
            if (t == null) d.exemptAllUntil = until;
            else d.exemptUntil.put(t, until);
            c.ok(p.getName() + " is exempt from " + (t == null ? "every check" : t.display) + " for "
                    + (ms == Durations.PERMANENT ? "this session" : Durations.format(ms)) + ".");
        }, Arg.PLAYER, Arg.CHECK_ALL, Arg.DURATION);

        cmd.add(cat, "unexempt", "<player> [check|all]", Sub.Level.ADMIN, "Removes exemptions", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            CheckType t = c.checkOrAll(1);
            if (t == null) {
                d.exemptAllUntil = 0L;
                d.exemptUntil.clear();
            } else {
                d.exemptUntil.remove(t);
            }
            c.ok("Removed " + (t == null ? "all exemptions" : "the " + t.display + " exemption") + " of " + p.getName() + ".");
        }, Arg.PLAYER, Arg.CHECK_ALL);

        cmd.add(cat, "exemptions", "<player>", Sub.Level.VIEW, "Lists a player's active exemptions", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            long now = System.currentTimeMillis();
            c.header("Exemptions of " + p.getName());
            boolean any = false;
            if (d.exemptAllUntil > now) {
                c.line("&fall checks &7for " + left(d.exemptAllUntil, now));
                any = true;
            }
            for (Map.Entry<CheckType, Long> e : d.exemptUntil.entrySet()) {
                if (e.getValue() <= now) continue;
                c.line("&f" + e.getKey().display + " &7for " + left(e.getValue(), now));
                any = true;
            }
            if (!any) c.line("None.");
        }, Arg.PLAYER);

        cmd.add(cat, "verify", "<player>", Sub.Level.ADMIN, "Marks a player as trusted (raises trust, lets them in during attacks)", c ->
                setVerified(c, plugin, true), Arg.OFFLINE);

        cmd.add(cat, "unverify", "<player>", Sub.Level.ADMIN, "Removes the verified mark", c ->
                setVerified(c, plugin, false), Arg.OFFLINE);

        cmd.add(cat, "notes", "<player>", Sub.Level.VIEW, "Staff notes about a player", c -> {
            String name = c.req(0, "player");
            c.async(() -> {
                PlayerRecord r = find(plugin, name);
                c.header("Notes on " + r.name);
                synchronized (r) {
                    if (r.notes.isEmpty()) c.line("No notes.");
                    for (int i = 0; i < r.notes.size(); i++) {
                        PlayerRecord.Note n = r.notes.get(i);
                        c.sender.sendMessage(Text.color(" &8#" + (i + 1) + " " + Durations.stamp(n.time) + " &7" + n.author + "&8: &f")
                                + Text.sanitize(n.text, 200));
                    }
                }
            });
        }, Arg.OFFLINE);

        cmd.add(cat, "note", "<player> <text>", Sub.Level.VIEW, "Adds a staff note to a player's record", c -> {
            String name = c.req(0, "player");
            String text = c.rest(1, null);
            if (text == null) throw c.usage("missing note text");
            String by = c.by();
            c.async(() -> {
                PlayerRecord r = find(plugin, name);
                synchronized (r) {
                    r.notes.add(new PlayerRecord.Note(System.currentTimeMillis(), by, Text.clip(text, 300)));
                    r.dirty = true;
                }
                plugin.records().save(r);
                c.ok("Note added to " + r.name + ".");
            });
        }, Arg.OFFLINE, Arg.TEXT);

        cmd.add(cat, "delnote", "<player> <number>", Sub.Level.ADMIN, "Deletes a staff note", c -> {
            String name = c.req(0, "player");
            int index = c.integer(1, 1, 10_000);
            c.async(() -> {
                PlayerRecord r = find(plugin, name);
                synchronized (r) {
                    if (index > r.notes.size()) throw Ctx.error(r.name + " has only " + r.notes.size() + " notes.");
                    r.notes.remove(index - 1);
                    r.dirty = true;
                }
                plugin.records().save(r);
                c.ok("Note #" + index + " of " + r.name + " deleted.");
            });
        }, Arg.OFFLINE, Arg.NUMBER);

        cmd.add(cat, "lookup", "<player|uuid>", Sub.Level.VIEW, "Stored record of any player, online or not", c ->
                lookup(c, plugin, c.req(0, "player")), Arg.OFFLINE);

        cmd.add(cat, "alts", "<player>", Sub.Level.VIEW, "Accounts that shared an IP with this player", c -> {
            String name = c.req(0, "player");
            c.async(() -> {
                PlayerRecord r = find(plugin, name);
                List<String> ips;
                synchronized (r) {
                    ips = new ArrayList<>(r.ips.keySet());
                }
                Map<UUID, String> alts = new LinkedHashMap<>();
                for (String ip : ips) {
                    Set<UUID> ids = plugin.records().byIp(ip);
                    if (ids == null) continue;
                    for (UUID id : ids) {
                        if (id.equals(r.uuid)) continue;
                        PlayerRecord other = plugin.records().find(id.toString());
                        alts.put(id, other == null ? id.toString() : other.name);
                    }
                }
                c.header("Possible alts of " + r.name + " (" + alts.size() + ")");
                if (alts.isEmpty()) c.line("None found.");
                for (String n : alts.values()) {
                    Player online = Bukkit.getPlayerExact(n);
                    c.line("&f" + n + (online != null ? " &a(online)" : ""));
                }
            });
        }, Arg.OFFLINE);

        cmd.add(cat, "ips", "<player>", Sub.Level.ADMIN, "IP addresses a player used (last 20)", c -> {
            String name = c.req(0, "player");
            c.async(() -> {
                PlayerRecord r = find(plugin, name);
                c.header("IPs of " + r.name);
                synchronized (r) {
                    if (r.ips.isEmpty()) c.line("None recorded.");
                    for (Map.Entry<String, Long> e : r.ips.entrySet()) {
                        c.line("&f" + e.getKey() + " &8last " + Durations.ago(e.getValue()));
                    }
                }
            });
        }, Arg.OFFLINE);

        cmd.add(cat, "online", "", Sub.Level.VIEW, "Everyone online with VL, trust, ping and client", c -> {
            long now = System.currentTimeMillis();
            List<PlayerData> list = new ArrayList<>(plugin.players().all());
            list.sort((a, b) -> Double.compare(b.totalVl(), a.totalVl()));
            c.header("Online (" + list.size() + ")");
            for (PlayerData d : list) {
                int trust = Trust.compute(d, plugin.records().cached(d.uuid), now);
                c.sender.sendMessage(Text.color(" &f" + Text.fit(d.name, 16) + " &7VL &c" + Text.f1(d.totalVl()) + " &7trust "
                        + Trust.color(trust) + trust + " &7ping &f" + d.ping() + " &8") + Text.sanitize(d.client.brandOr("?"), 24)
                        + " " + Common.state(d));
            }
        });

        cmd.add(cat, "suspects", "[max-trust]", Sub.Level.VIEW, "Online players with low trust or hack-client signals", c -> {
            int max = c.has(0) ? c.integer(0, 0, 100) : 40;
            long now = System.currentTimeMillis();
            List<PlayerData> list = new ArrayList<>();
            for (PlayerData d : plugin.players().all()) {
                int trust = Trust.compute(d, plugin.records().cached(d.uuid), now);
                if (trust <= max || d.client.cheatSignals > 0) list.add(d);
            }
            list.sort((a, b) -> Integer.compare(Trust.compute(a, plugin.records().cached(a.uuid), now),
                    Trust.compute(b, plugin.records().cached(b.uuid), now)));
            c.header("Suspects (trust <= " + max + ")");
            if (list.isEmpty()) c.line("Nobody.");
            for (PlayerData d : list) {
                int trust = Trust.compute(d, plugin.records().cached(d.uuid), now);
                c.line("&f" + d.name + " &7trust " + Trust.color(trust) + trust + " &7VL &c" + Text.f1(d.totalVl()) + " "
                        + Common.state(d));
            }
        }, Arg.of("max-trust", "25", "40", "60"));

        cmd.add(cat, "teleport", "<player>", Sub.Level.VIEW, "Teleports you to a player to watch them", c -> {
            Player me = c.self();
            Player p = c.player(0);
            if (p.equals(me)) throw Ctx.error("That is you.");
            Location to = p.getLocation();
            plugin.scheduler().entity(me, () -> Compat.teleport(me, to));
            c.ok("Teleporting to " + p.getName() + ".");
        }, Arg.PLAYER).playerOnly();

        cmd.add(cat, "inspect", "<player>", Sub.Level.VIEW, "Live movement and combat state of a player", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            c.onTarget(p, () -> {
                PlayerData.Movement m = d.move;
                long now = System.currentTimeMillis();
                c.header("Live state of " + p.getName());
                c.kv("On ground", Text.yesNo(m.wasGround) + Text.color(" &8(client says " + m.clientGround + ")"));
                c.kv("Speed", Text.f3(m.lastSpeed) + " b/move, peak " + Text.f3(m.peakSpeed));
                c.kv("Air time", m.airSince > 0 ? Durations.format(now - m.airSince) : "-");
                c.kv("Fall start", m.falling ? Text.f1(m.fallStartY - p.getLocation().getY()) + " blocks ago" : "-");
                c.kv("Timer balance", Text.f1(m.timerBalance) + " ms");
                c.kv("Buffers", "speed " + Text.f1(m.speedBuffer) + ", flight " + Text.f1(m.flightBuffer) + ", timer "
                        + Text.f1(m.timerBuffer) + ", noslow " + Text.f1(m.noslowBuffer));
                c.kv("CPS", CombatChecks.cps(d.combat, now));
                c.kv("Last teleport/velocity", Durations.ago(d.lastTeleport) + " / " + Durations.ago(d.lastVelocity));
                c.kv("Flying/gliding", p.isFlying() + " / " + p.isGliding());
            });
        }, Arg.PLAYER);

        cmd.add(cat, "mining", "<player>", Sub.Level.VIEW, "Mining statistics of a player this session", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            c.onTarget(p, () -> {
                PlayerData.Mining m = d.mining;
                c.header("Mining of " + p.getName());
                c.kv("Broken / placed", m.totalBroken + " / " + m.totalPlaced);
                c.kv("Last break", Durations.ago(m.lastBreak));
                c.kv("Session ores", d.xray.sessionOres.isEmpty() ? "none" : d.xray.sessionOres.toString());
                c.kv("Session stone", d.xray.sessionStone);
                c.kv("X-ray window", plugin.xray().summary(d));
            });
        }, Arg.PLAYER);
    }

    private static String left(long until, long now) {
        return until == Long.MAX_VALUE ? "this session" : Durations.format(until - now);
    }

    /** Loads a record (disk IO: call from async). */
    static PlayerRecord find(McGuardPlugin plugin, String query) {
        Player online = Bukkit.getPlayerExact(query);
        if (online != null) return Common.record(plugin, online);
        PlayerRecord r = plugin.records().find(query);
        if (r == null) throw Ctx.error("No McGuard record for '" + query + "'.");
        return r;
    }

    private static void setVerified(Ctx c, McGuardPlugin plugin, boolean value) {
        String name = c.req(0, "player");
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            PlayerData d = plugin.players().get(online.getUniqueId());
            if (d != null) d.verified = value;
        }
        c.async(() -> {
            PlayerRecord r = find(plugin, name);
            synchronized (r) {
                r.verified = value;
                r.dirty = true;
            }
            plugin.records().save(r);
            c.ok(r.name + (value ? " is now verified." : " is no longer verified."));
        });
    }

    private static void lookup(Ctx c, McGuardPlugin plugin, String query) {
        c.async(() -> {
            PlayerRecord r = find(plugin, query);
            Player online = Bukkit.getPlayer(r.uuid);
            c.header(r.name + (online != null ? " (online)" : " (offline)"));
            synchronized (r) {
                c.kv("UUID", r.uuid);
                c.kv("First seen", Durations.stamp(r.firstSeen));
                c.kv("Last seen", online != null ? "now" : Durations.ago(r.lastSeen));
                c.kv("Playtime", Durations.format(r.playtimeMs) + " over " + r.sessions + " sessions");
                c.kv("Verified", Text.yesNo(r.verified));
                c.kv("Last trust", r.lastTrust < 0 ? "-" : Integer.toString(r.lastTrust));
                c.kv("Lifetime flags", r.totalFlags());
                c.kv("Punishments", r.punishments.size() + ", warnings " + r.warnings);
                if (!r.brands.isEmpty()) c.kv("Brands", Text.sanitize(String.join(", ", r.brands), 120));
                if (!r.mods.isEmpty()) c.kv("Detected mods", Text.sanitize(String.join(", ", r.mods.keySet()), 160));
                if (r.mutedUntil > System.currentTimeMillis()) c.kv("Muted for", Durations.format(r.mutedUntil - System.currentTimeMillis()));
                c.kv("Notes", r.notes.size());
            }
        });
    }
}
