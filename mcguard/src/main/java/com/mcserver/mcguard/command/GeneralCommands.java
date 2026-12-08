package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.data.Trust;
import com.mcserver.mcguard.network.AttackMonitor;
import com.mcserver.mcguard.platform.Platform;
import com.mcserver.mcguard.platform.TickMonitor;
import com.mcserver.mcguard.util.Durations;
import com.mcserver.mcguard.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** help, status, version, reload, platform, tps, stats, top, enable/disable, debug, selftest, testalert, permissions. */
final class GeneralCommands {

    private GeneralCommands() { }

    static void register(McGuardCommand cmd, McGuardPlugin plugin) {
        String cat = "general";

        cmd.add(cat, "help", "[page|category|words]", Sub.Level.VIEW, "Lists commands, a category, or searches them",
                cmd::help, Arg.CATEGORY);

        cmd.add(cat, "status", "", Sub.Level.VIEW, "Overview: mode, players, server health and attack state", c -> {
            Settings s = plugin.settings();
            TickMonitor t = plugin.ticks();
            AttackMonitor a = plugin.attack();
            c.header("McGuard " + plugin.getDescription().getVersion());
            c.kv("Protection", s.enabled ? Text.color("&aenabled") : Text.color("&cdisabled"));
            c.kv("Mode", s.mode.id() + Text.color(" &8(" + s.mode.description + ")"));
            c.kv("Sensitivity", s.sensitivityName);
            c.kv("Players tracked", plugin.players().all().size() + " / " + Bukkit.getOnlinePlayers().size() + " online");
            c.kv("Server", Text.f1(t.tps()) + " TPS, " + Text.f1(t.mspt()) + " ms/tick");
            c.kv("Network", Text.lower(a.state().name()) + ", " + a.joinRate() + " joins/s, " + a.pingRate()
                    + " pings/s" + (a.networkSpike() ? Text.color(" &c(ping spike)") : ""));
            c.kv("Flags since start", plugin.violations().totalFlags() + " in " + Durations.format(System.currentTimeMillis() - plugin.enabledAt()));
            c.kv("Client scanner", plugin.client().probeSupported() ? "brand + channels + translation/keybind probe" : "brand + channels");
            c.kv("Signatures", plugin.signatures().size() + " clients/mods known");
            int errors = plugin.errors();
            c.kv("Internal errors", errors == 0 ? Text.color("&anone") : Text.color("&c" + errors + " &7(see the console)"));
            c.kv("Pending command tasks", plugin.pendingTasks());
        });

        cmd.add(cat, "version", "", Sub.Level.VIEW, "Plugin, server and platform versions", c -> {
            c.header("McGuard " + plugin.getDescription().getVersion());
            c.kv("Server", Platform.software() + " " + Platform.serverVersion());
            c.kv("Minecraft", Platform.minecraftVersion());
            c.kv("Scheduler", plugin.scheduler().name());
            c.kv("Java", System.getProperty("java.version"));
            c.kv("Supported", "Minecraft 1.20 - 26.x on CraftBukkit, Spigot, Paper, Purpur, Pufferfish, Folia and hybrids");
        });

        cmd.add(cat, "reload", "", Sub.Level.ADMIN, "Reloads config.yml and signatures.yml", c -> {
            plugin.configs().load();
            plugin.signatures().load();
            plugin.roles().load();
            plugin.violations().invalidateAll();
            List<String> warnings = new ArrayList<>(plugin.configs().warnings());
            warnings.addAll(plugin.signatures().warnings());
            if (warnings.isEmpty()) {
                c.ok("Reloaded config.yml and signatures.yml (" + plugin.signatures().size() + " signatures).");
            } else {
                c.send("&eReloaded with " + warnings.size() + " warning(s):");
                for (String w : warnings) c.line(w);
            }
        });

        cmd.add(cat, "platform", "", Sub.Level.VIEW, "Which optional server APIs McGuard detected and uses", c -> {
            c.header("Platform features");
            c.kv("Software", Platform.software() + (Platform.hybrid() ? " (hybrid)" : ""));
            c.kv("Folia", Text.yesNo(Platform.FOLIA));
            c.kv("Paper API", Text.yesNo(Platform.PAPER));
            c.kv("Purpur", Text.yesNo(Platform.PURPUR));
            c.kv("Geyser/Floodgate", Text.yesNo(Platform.FLOODGATE));
            for (String f : Platform.features()) c.line(f);
        });

        cmd.add(cat, "tps", "", Sub.Level.VIEW, "Server tick rate as McGuard sees it (lag compensation input)", c -> {
            TickMonitor t = plugin.ticks();
            c.header("Server health");
            c.kv("TPS", Text.f2(t.tps()));
            c.kv("MSPT", Text.f2(t.mspt()));
            c.kv("Worst tick gap", Text.f1(t.worstGapMs()) + " ms");
            c.kv("Lagging", Text.yesNo(t.lagging(plugin.settings().tpsThreshold)) + Text.color(" &8(threshold "
                    + Text.f1(plugin.settings().tpsThreshold) + " TPS)"));
        });

        cmd.add(cat, "stats", "", Sub.Level.VIEW, "Flags per check since the server started", c -> {
            List<CheckType> list = new ArrayList<>();
            for (CheckType t : CheckType.values()) {
                if (plugin.violations().flags(t) > 0) list.add(t);
            }
            list.sort((x, y) -> Long.compare(plugin.violations().flags(y), plugin.violations().flags(x)));
            c.header("Flags since " + Durations.stamp(plugin.violations().started()));
            if (list.isEmpty()) c.line("No flags yet.");
            for (CheckType t : list) {
                c.line(Text.fit(t.display, 14) + " &f" + plugin.violations().flags(t));
            }
            c.kv("Total", plugin.violations().totalFlags());
        });

        cmd.add(cat, "top", "[count]", Sub.Level.VIEW, "Online players with the highest total violation level", c -> {
            int n = c.has(0) ? c.integer(0, 1, 50) : 10;
            List<PlayerData> all = new ArrayList<>(plugin.players().all());
            all.removeIf(d -> d.totalVl() <= 0.0);
            all.sort((x, y) -> Double.compare(y.totalVl(), x.totalVl()));
            c.header("Top " + n + " by violation level");
            if (all.isEmpty()) c.line("Nobody has violations right now.");
            long now = System.currentTimeMillis();
            for (int i = 0; i < Math.min(n, all.size()); i++) {
                PlayerData d = all.get(i);
                int trust = Trust.compute(d, plugin.records().cached(d.uuid), now);
                c.line("&f" + d.name + " &7VL &c" + Text.f1(d.totalVl()) + " &7trust " + Trust.color(trust) + trust + " "
                        + Common.state(d));
            }
        }, Arg.of("count", "5", "10", "20"));

        cmd.add(cat, "enable", "", Sub.Level.ADMIN, "Turns all protection on", c -> {
            plugin.configs().setValue("enabled", true);
            c.ok("McGuard protection enabled.");
        });

        cmd.add(cat, "disable", "", Sub.Level.ADMIN, "Turns all checks off (anti-bot and firewall keep running)", c -> {
            plugin.configs().setValue("enabled", false);
            c.send("&eMcGuard checks are disabled. Use &f/mcguard enable &eto turn them back on.");
        });

        Common.setting(cmd, plugin, cat, "debug", "debug", Arg.BOOL, "Verbose debug output in the console");

        cmd.add(cat, "selftest", "", Sub.Level.ADMIN, "Validates config, regexes, signatures and platform support", c -> {
            Settings s = plugin.settings();
            int problems = 0;
            c.header("Self test");
            for (String w : plugin.configs().warnings()) {
                c.line("&ccfg: &7" + w);
                problems++;
            }
            for (String w : plugin.signatures().warnings()) {
                c.line("&csignatures: &7" + w);
                problems++;
            }
            Object raw = plugin.configs().get("network.bot-name-patterns");
            if (raw instanceof List) {
                for (Object o : (List<?>) raw) {
                    try {
                        Pattern.compile(String.valueOf(o));
                    } catch (PatternSyntaxException e) {
                        c.line("&cbot-name pattern &f" + o + " &cis invalid: &7" + e.getDescription());
                        problems++;
                    }
                }
            }
            if (s.webhookEnabled && !s.webhookUrl.startsWith("https://")) {
                c.line("&cwebhook is enabled but webhook.url is not an https:// URL");
                problems++;
            }
            if (!s.packUrl.isEmpty() && s.packSha1.length() != 40) {
                c.line("&eclient.resource-pack.sha1 should be the 40-character SHA-1 of the pack");
                problems++;
            }
            if (!plugin.client().probeSupported()) {
                c.line("&eThe translation/keybind probe needs Paper 1.20.1+; brand and channel scanning still run.");
            }
            if (plugin.errors() > 0) {
                c.line("&c" + plugin.errors() + " internal error(s) since start &7- details are in the console");
                problems++;
            }
            if (!plugin.records().isIndexed()) c.line("&7Player records are still being indexed.");
            c.line("&7Checks: &f" + CheckType.values().length + "&7, signatures: &f" + plugin.signatures().size()
                    + "&7, commands: &f" + cmd.count());
            if (problems == 0) c.ok("Everything looks good.");
            else c.send("&e" + problems + " problem(s) found.");
        });

        cmd.add(cat, "testalert", "[check]", Sub.Level.VIEW, "Shows you a sample alert in the configured format", c -> {
            CheckType t = c.has(0) ? c.check(0) : CheckType.SPEED;
            Settings s = plugin.settings();
            String msg = s.alertFormat.replace("{player}", c.by()).replace("{check}", t.display)
                    .replace("{detail}", "sample alert").replace("{vl}", "12.5").replace("{ping}", "42")
                    .replace("{trust}", "80").replace("{tps}", "20.0");
            c.sender.sendMessage(s.prefix + Text.color(msg));
        }, Arg.CHECK);

        cmd.add(cat, "permissions", "", Sub.Level.VIEW, "Lists McGuard permission nodes", c -> {
            c.header("Permissions");
            c.kv("mcguard.admin", "every command and alert (default: op)");
            c.kv("mcguard.staff", "alerts plus view/moderation commands");
            c.kv("mcguard.alerts", "receive violation alerts");
            c.kv("mcguard.notify.attack", "receive attack/DDoS alerts");
            c.kv("mcguard.bypass", "exempt from every check (if applies-to.bypass-permission is false)");
            c.kv("mcguard.bypass.<check>", "exempt from one check");
            c.kv("mcguard.command.<path>", "one command, e.g. mcguard.command.check.weight");
            int mine = 0;
            for (Sub s : cmd.subs()) {
                if (McGuardCommand.allowed(c.sender, s)) mine++;
            }
            c.kv("You can use", mine + " of " + cmd.count() + " commands");
        });

        cmd.add(cat, "ping", "[player]", Sub.Level.VIEW, "Ping of a player (or yourself) and whether it is lag compensated", c -> {
            Player p = c.selfOr(0);
            PlayerData d = c.data(p);
            int ping = d.ping();
            Settings s = plugin.settings();
            c.kv(p.getName() + "'s ping", ping + " ms" + (s.lagComp && ping > s.pingThreshold
                    ? Text.color(" &e(lag compensated above " + s.pingThreshold + " ms)") : ""));
        }, Arg.PLAYER);
    }
}
