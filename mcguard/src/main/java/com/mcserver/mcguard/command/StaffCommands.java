package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.util.Text;
import com.mcserver.mcguard.violation.AlertService;
import com.mcserver.mcguard.violation.StaffPrefs;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Personal alert preferences, monitoring, the watchlist and global alert settings. */
final class StaffCommands {

    private StaffCommands() { }

    static void register(McGuardCommand cmd, McGuardPlugin plugin) {
        String cat = "staff";

        cmd.add(cat, "alerts", "[on|off]", Sub.Level.VIEW, "Turns your violation alerts on or off", c -> {
            Player me = c.self();
            StaffPrefs.Pref pref = plugin.staff().get(me.getUniqueId());
            pref.alerts = c.has(0) ? c.bool(0) : !pref.alerts;
            plugin.staff().save();
            c.ok("Your alerts are " + (pref.alerts ? "on." : "off."));
        }, Arg.TOGGLE).playerOnly();

        cmd.add(cat, "alerts status", "", Sub.Level.VIEW, "Shows your alert preferences", c -> {
            StaffPrefs.Pref pref = plugin.staff().get(c.self().getUniqueId());
            c.header("Your alert preferences");
            c.kv("Alerts", Text.onOff(pref.alerts));
            c.kv("Minimum VL", pref.minVl < 0 ? "server default (" + Text.f1(plugin.settings().alertMinVl) + ")" : Text.f1(pref.minVl));
            c.kv("Verbose", Text.onOff(pref.verbose));
            c.kv("Sound", Text.onOff(pref.sound));
            Player monitored = pref.monitor == null ? null : Bukkit.getPlayer(pref.monitor);
            c.kv("Monitoring", pref.monitor == null ? "nobody" : monitored != null ? monitored.getName() : "offline player");
            List<String> muted = new ArrayList<>();
            for (CheckType t : pref.muted) muted.add(t.id);
            c.kv("Muted checks", muted.isEmpty() ? "none" : String.join(", ", muted));
        }).playerOnly();

        cmd.add(cat, "alerts minvl", "<vl|default>", Sub.Level.VIEW, "Only alert you at or above this VL", c -> {
            StaffPrefs.Pref pref = plugin.staff().get(c.self().getUniqueId());
            String raw = c.req(0, "vl");
            pref.minVl = raw.equalsIgnoreCase("default") ? -1.0 : c.number(0, 0.0, 10_000.0);
            plugin.staff().save();
            c.ok("Your minimum alert VL is " + (pref.minVl < 0 ? "the server default." : Text.f1(pref.minVl) + "."));
        }, Arg.of("vl", "default", "5", "10", "20")).playerOnly();

        cmd.add(cat, "alerts verbose", "[on|off]", Sub.Level.VIEW, "Verbose alerts include every flag detail", c -> {
            StaffPrefs.Pref pref = plugin.staff().get(c.self().getUniqueId());
            pref.verbose = c.has(0) ? c.bool(0) : !pref.verbose;
            plugin.staff().save();
            c.ok("Verbose alerts " + (pref.verbose ? "on." : "off."));
        }, Arg.TOGGLE).playerOnly();

        cmd.add(cat, "alerts sound", "[on|off]", Sub.Level.VIEW, "Plays a sound with your alerts", c -> {
            StaffPrefs.Pref pref = plugin.staff().get(c.self().getUniqueId());
            pref.sound = c.has(0) ? c.bool(0) : !pref.sound;
            plugin.staff().save();
            c.ok("Alert sound " + (pref.sound ? "on." : "off."));
        }, Arg.TOGGLE).playerOnly();

        cmd.add(cat, "alerts mute", "<check>", Sub.Level.VIEW, "Stops alerts from one check (for you only)", c -> {
            CheckType t = c.check(0);
            plugin.staff().get(c.self().getUniqueId()).muted.add(t);
            plugin.staff().save();
            c.ok("You will not see " + t.display + " alerts.");
        }, Arg.CHECK).playerOnly();

        cmd.add(cat, "alerts unmute", "<check|all>", Sub.Level.VIEW, "Shows a muted check's alerts again", c -> {
            StaffPrefs.Pref pref = plugin.staff().get(c.self().getUniqueId());
            CheckType t = c.checkOrAll(0);
            if (t == null) pref.muted.clear();
            else pref.muted.remove(t);
            plugin.staff().save();
            c.ok(t == null ? "All checks unmuted." : t.display + " unmuted.");
        }, Arg.CHECK_ALL).playerOnly();

        cmd.add(cat, "alerts reset", "", Sub.Level.VIEW, "Resets your alert preferences", c -> {
            StaffPrefs.Pref pref = plugin.staff().get(c.self().getUniqueId());
            pref.alerts = true;
            pref.minVl = -1.0;
            pref.verbose = false;
            pref.sound = true;
            pref.monitor = null;
            pref.muted.clear();
            plugin.staff().save();
            c.ok("Your alert preferences were reset.");
        }).playerOnly();

        cmd.add(cat, "monitor", "<player|off>", Sub.Level.VIEW, "Shows you every flag of one player, even below the alert VL", c -> {
            StaffPrefs.Pref pref = plugin.staff().get(c.self().getUniqueId());
            String raw = c.req(0, "player");
            if (raw.equalsIgnoreCase("off") || raw.equalsIgnoreCase("none")) {
                pref.monitor = null;
                plugin.staff().save();
                c.ok("Monitoring stopped.");
                return;
            }
            Player p = c.player(0);
            pref.monitor = p.getUniqueId();
            plugin.staff().save();
            c.ok("Monitoring " + p.getName() + ". Stop with /mcguard monitor off.");
        }, Arg.dynamic("player", (p, s) -> {
            List<String> out = new ArrayList<>();
            out.add("off");
            for (Player pl : Bukkit.getOnlinePlayers()) out.add(pl.getName());
            return out;
        })).playerOnly();

        cmd.add(cat, "watch", "<player>", Sub.Level.VIEW, "Adds a player to the watchlist (joins, quits, client scans are announced)", c -> {
            Player p = c.player(0);
            if (plugin.staff().watch(p.getUniqueId(), p.getName())) c.ok(p.getName() + " added to the watchlist.");
            else c.send("&e" + p.getName() + " is already on the watchlist.");
        }, Arg.PLAYER);

        cmd.add(cat, "unwatch", "<player>", Sub.Level.VIEW, "Removes a player from the watchlist", c -> {
            String name = c.req(0, "player");
            UUID id = null;
            for (Map.Entry<UUID, String> e : plugin.staff().watchlist().entrySet()) {
                if (e.getValue().equalsIgnoreCase(name)) id = e.getKey();
            }
            if (id == null || !plugin.staff().unwatch(id)) throw Ctx.error(name + " is not on the watchlist.");
            c.ok(name + " removed from the watchlist.");
        }, Arg.dynamic("player", (p, s) -> new ArrayList<>(p.staff().watchlist().values())));

        cmd.add(cat, "watchlist", "", Sub.Level.VIEW, "Players on the watchlist", c -> {
            Map<UUID, String> list = plugin.staff().watchlist();
            c.header("Watchlist (" + list.size() + ")");
            if (list.isEmpty()) c.line("Empty.");
            for (Map.Entry<UUID, String> e : list.entrySet()) {
                c.line("&f" + e.getValue() + (Bukkit.getPlayer(e.getKey()) != null ? " &a(online)" : " &8(offline)"));
            }
        });

        cmd.add(cat, "staffchat", "<message>", Sub.Level.VIEW, "Sends a message to all online staff", c -> {
            String msg = c.rest(0, null);
            if (msg == null) throw c.usage("missing message");
            Player from = c.sender instanceof Player ? (Player) c.sender : null;
            String line = Text.color("&8[&bStaff&8] ") + RoleCommands.staffTag(plugin, from)
                    + Text.color("&f" + c.by() + "&8: &7") + Text.sanitize(msg, 256);
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.hasPermission("mcguard.staff") || p.hasPermission(AlertService.PERM_ALERTS)) p.sendMessage(line);
            }
            Bukkit.getConsoleSender().sendMessage(line);
        }, Arg.TEXT);

        cmd.add(cat, "staff", "", Sub.Level.VIEW, "Online staff and whether their alerts are on", c -> {
            c.header("Online staff");
            int n = 0;
            for (Player p : Bukkit.getOnlinePlayers()) {
                boolean alerts = p.hasPermission(AlertService.PERM_ALERTS);
                String tag = RoleCommands.staffTag(plugin, p);
                if (!alerts && tag.isEmpty()) continue;
                n++;
                StaffPrefs.Pref pref = plugin.staff().peek(p.getUniqueId());
                boolean on = alerts && (pref == null || pref.alerts);
                c.line(tag + Text.color("&f" + p.getName() + " &7alerts ") + Text.onOff(on));
            }
            if (n == 0) c.line("No staff online.");
        });

        // ---------------------------------------------------------------- global alert settings
        Common.setting(cmd, plugin, cat, "alertconfig enabled", "alerts.enabled", Arg.BOOL, "Server-wide switch for staff alerts");
        Common.setting(cmd, plugin, cat, "alertconfig minvl", "alerts.min-vl", Arg.NUMBER, "Default VL before staff are alerted");
        Common.setting(cmd, plugin, cat, "alertconfig cooldown", "alerts.cooldown-ms", Arg.NUMBER, "Minimum ms between alerts per check and player");
        Common.setting(cmd, plugin, cat, "alertconfig sound", "alerts.sound", Arg.BOOL, "Default alert sound");
        Common.setting(cmd, plugin, cat, "alertconfig clickable", "alerts.clickable", Arg.BOOL, "Click an alert to teleport/inspect");
        Common.setting(cmd, plugin, cat, "alertconfig console", "alerts.console", Arg.BOOL, "Also print alerts to the console");
        Common.setting(cmd, plugin, cat, "alertconfig format", "alerts.format", Arg.TEXT,
                "Alert text; placeholders {player} {check} {detail} {vl} {ping} {trust}");
    }
}
