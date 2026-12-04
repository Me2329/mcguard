package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.network.AttackMonitor;
import com.mcserver.mcguard.network.Firewall;
import com.mcserver.mcguard.util.Durations;
import com.mcserver.mcguard.util.IpRange;
import com.mcserver.mcguard.util.Text;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Live attack (bot flood / DDoS) monitoring, lockdown, the firewall and anti-bot tuning. */
final class NetworkCommands {

    private NetworkCommands() { }

    static void register(McGuardCommand cmd, McGuardPlugin plugin) {
        String cat = "network";

        cmd.add(cat, "attack", "", Sub.Level.VIEW, "Live attack status: join/ping rates, network saturation, current incident", c -> {
            AttackMonitor a = plugin.attack();
            c.header("Attack monitor");
            String state = a.state().name();
            c.kv("State", Text.color(state.equals("ATTACK") ? "&c&lUNDER ATTACK" : state.equals("SUSPECTED") ? "&esuspected" : "&acalm"));
            c.kv("Joins", a.joinRate() + "/s " + Text.color("&8(threshold " + plugin.settings().joinThreshold + "/10s)"));
            c.kv("Server-list pings", a.pingRate() + "/s " + Text.color("&8(threshold " + plugin.settings().pingFloodThreshold + "/s)"));
            c.kv("Average player ping", Text.f1(a.avgPing()) + " ms" + (a.pingBaseline() > 0 ? " (baseline " + Text.f1(a.pingBaseline()) + ")" : "")
                    + (a.networkSpike() ? Text.color(" &c- network saturated") : ""));
            c.kv("Refused (10s)", a.refusedRecently());
            c.kv("Firewall refused", plugin.firewall().refused());
            c.kv("Mode", plugin.settings().attackMode + (plugin.settings().lockdown ? ", lockdown ON" : ""));
            AttackMonitor.Incident i = a.current();
            if (i != null) {
                c.kv("Incident", i.kindsText() + " for " + Durations.format(i.duration()));
                c.kv("Peak", i.peakJoins + " joins/s, " + i.peakPings + " pings/s, " + i.uniqueIps + " IPs, "
                        + i.refused.get() + " refused");
            }
        });

        cmd.add(cat, "attack history", "", Sub.Level.VIEW, "Past attacks (also stored in attacks.yml)", c -> {
            List<AttackMonitor.Incident> list = plugin.attack().history();
            c.header("Attack history (" + list.size() + ")");
            if (list.isEmpty()) c.line("No attacks recorded.");
            for (int i = list.size() - 1; i >= Math.max(0, list.size() - 10); i--) {
                AttackMonitor.Incident x = list.get(i);
                c.line("&f" + Durations.stamp(x.start) + " &7" + x.kindsText() + " &8| &f" + Durations.format(x.duration())
                        + " &7peak &f" + x.peakJoins + "&7 joins/s, &f" + x.peakPings + "&7 pings/s, &f" + x.refused.get() + "&7 refused");
            }
        });

        cmd.add(cat, "attack mode", "[auto|on|off]", Sub.Level.ADMIN, "auto = detect attacks; on = force attack mode; off = never", c -> {
            if (!c.has(0)) {
                Common.showValue(c, "network.attack-mode");
                return;
            }
            String stored = plugin.configs().set("network.attack-mode", c.lower(0));
            c.ok("Attack mode: " + stored);
        }, Arg.of("mode", "auto", "on", "off"));

        cmd.add(cat, "attack end", "", Sub.Level.ADMIN, "Ends the current attack incident now", c -> {
            if (!plugin.attack().attackActive()) throw Ctx.error("No attack is active.");
            plugin.attack().forceEnd();
            c.ok("Attack mode ended.");
        });

        cmd.add(cat, "attack simulate", "<joins-per-second>", Sub.Level.ADMIN, "Injects a fake join burst to test alerts and attack mode", c -> {
            int n = c.integer(0, 1, 10_000);
            plugin.attack().simulate(n);
            c.ok("Injected a burst of " + n + " joins/s; the monitor evaluates it within a second.");
        }, Arg.of("joins", "20", "50", "200"));

        cmd.add(cat, "attack shapes", "", Sub.Level.VIEW, "Bot name shapes currently blocked during the attack", c -> {
            List<String> shapes = new ArrayList<>(plugin.attack().blockedShapes());
            c.kv("Blocked name shapes", shapes.isEmpty() ? "none" : String.join(", ", shapes));
        });

        cmd.add(cat, "lockdown", "[true|false]", Sub.Level.ADMIN, "Only known players may join while on", c -> {
            if (!c.has(0)) {
                Common.showValue(c, "network.lockdown");
                return;
            }
            boolean on = c.bool(0);
            plugin.configs().setValue("network.lockdown", on);
            plugin.alerts().attack(on ? "Lockdown enabled by " + c.by() : "Lockdown disabled by " + c.by());
            c.ok("Lockdown " + (on ? "enabled - new players cannot join." : "disabled."));
        }, Arg.BOOL);

        // ---------------------------------------------------------------- firewall
        cmd.add(cat, "firewall add", "<ip|cidr> [duration] [reason]", Sub.Level.ADMIN, "Refuses connections from an IP or range", c -> {
            String raw = c.req(0, "ip or cidr");
            IpRange range = IpRange.parse(raw);
            if (range == null) throw Ctx.error("'" + raw + "' is not an IP or CIDR range (e.g. 1.2.3.4 or 1.2.3.0/24).");
            if (range.coversLoopback()) {
                throw Ctx.error(range.text() + " includes the loopback address that players behind a proxy share; it would block everyone.");
            }
            long ms = Durations.PERMANENT;
            int reasonFrom = 1;
            if (c.isDuration(1)) {
                ms = c.duration(1);
                reasonFrom = 2;
            }
            String reason = c.rest(reasonFrom, "Blocked by staff");
            plugin.firewall().add(range, ms, reason, c.by());
            c.ok("Firewalled " + range.text() + (ms > 0 ? " for " + Durations.format(ms) : " permanently") + ".");
        }, Arg.IP, Arg.DURATION, Arg.TEXT);

        cmd.add(cat, "firewall remove", "<ip|cidr>", Sub.Level.ADMIN, "Removes a firewall rule", c -> {
            String raw = c.req(0, "ip or cidr");
            if (!plugin.firewall().remove(raw)) throw Ctx.error("No firewall rule for " + raw + ".");
            c.ok("Removed the rule for " + raw + ".");
        }, Arg.FIREWALL);

        cmd.add(cat, "firewall list", "[page]", Sub.Level.VIEW, "Active firewall rules", c -> {
            List<Firewall.Rule> list = plugin.firewall().list();
            int pages = Math.max(1, (list.size() + 9) / 10);
            int page = Math.min(c.page(0), pages);
            c.header("Firewall (" + list.size() + ") " + page + "/" + pages);
            if (list.isEmpty()) c.line("No rules.");
            long now = System.currentTimeMillis();
            for (int i = (page - 1) * 10; i < Math.min(list.size(), page * 10); i++) {
                Firewall.Rule r = list.get(i);
                c.sender.sendMessage(Text.color(" &f" + r.range.text() + " &7" + (r.expires == Durations.PERMANENT ? "permanent"
                        : Durations.format(r.expires - now) + " left") + " &8hits " + r.hits.get() + " by " + r.by + " | ")
                        + Text.sanitize(r.reason, 60));
            }
        }, Arg.PAGE);

        cmd.add(cat, "firewall clear", "[temporary]", Sub.Level.ADMIN, "Removes all rules (or only temporary/automatic ones)", c -> {
            boolean temp = c.has(0) && (c.lower(0).startsWith("temp") || c.lower(0).equals("auto"));
            c.ok("Removed " + plugin.firewall().clear(temp) + (temp ? " temporary" : "") + " rule(s).");
        }, Arg.of("scope", "temporary", "all"));

        cmd.add(cat, "firewall check", "<ip>", Sub.Level.VIEW, "Shows whether an IP is blocked and by which rule", c -> {
            String raw = c.req(0, "ip");
            if (IpRange.parse(raw) == null || raw.contains("/")) throw Ctx.error("'" + raw + "' is not an IP address.");
            InetAddress addr;
            try {
                addr = InetAddress.getByName(raw);
            } catch (UnknownHostException e) {
                throw Ctx.error("'" + raw + "' is not an IP address.");
            }
            Firewall.Rule r = plugin.firewall().match(addr);
            if (r == null) c.send("&a" + raw + " is not blocked by the firewall.");
            else c.send("&c" + raw + " is blocked by " + r.range.text() + " &7(" + Text.sanitize(r.reason, 60) + ")");
        }, Arg.IP);

        cmd.add(cat, "firewall stats", "", Sub.Level.VIEW, "Firewall rule count and refused connections", c -> {
            List<Firewall.Rule> list = plugin.firewall().list();
            long perm = 0;
            for (Firewall.Rule r : list) {
                if (r.expires == Durations.PERMANENT) perm++;
            }
            c.kv("Rules", list.size() + " (" + perm + " permanent)");
            c.kv("Connections refused", plugin.firewall().refused());
        });

        // ---------------------------------------------------------------- anti-bot tuning
        cmd.add(cat, "network", "", Sub.Level.VIEW, "All anti-bot and DDoS settings", c -> {
            c.header("Network settings");
            for (String key : new String[]{"attack-mode", "join-threshold", "ping-threshold", "per-ip-joins", "per-ip-block",
                    "max-accounts-per-ip", "calm-seconds", "allow-known-during-attack", "min-trust-during-attack", "lockdown",
                    "ping-spike.enabled", "ping-spike.multiplier", "ping-spike.min-increase-ms", "ping-spike.min-players"}) {
                Object v = plugin.configs().get("network." + key);
                c.kv(key, Common.show(v));
            }
            c.kv("bot-name-patterns", plugin.settings().botNamePatterns.size() + " (see /mcguard network botpatterns)");
        });

        Common.setting(cmd, plugin, cat, "network jointhreshold", "network.join-threshold", Arg.NUMBER, "Joins per 10 seconds that start attack mode");
        Common.setting(cmd, plugin, cat, "network pingthreshold", "network.ping-threshold", Arg.NUMBER, "Server-list pings per second that count as a ping flood");
        Common.setting(cmd, plugin, cat, "network perip", "network.per-ip-joins", Arg.NUMBER, "Joins per IP per 10 s before the IP is blocked");
        Common.setting(cmd, plugin, cat, "network peripblock", "network.per-ip-block", Arg.DURATION, "How long a flooding IP is blocked");
        Common.setting(cmd, plugin, cat, "network maxaccounts", "network.max-accounts-per-ip", Arg.NUMBER, "Players online from one IP (0 = unlimited)");
        Common.setting(cmd, plugin, cat, "network calm", "network.calm-seconds", Arg.NUMBER, "Quiet seconds before attack mode ends");
        Common.setting(cmd, plugin, cat, "network allowknown", "network.allow-known-during-attack", Arg.BOOL, "Known players may join during attacks");
        Common.setting(cmd, plugin, cat, "network mintrust", "network.min-trust-during-attack", Arg.NUMBER, "Trust a known player needs during attacks");
        Common.setting(cmd, plugin, cat, "network pingspike", "network.ping-spike.enabled", Arg.BOOL, "Detect volumetric DDoS from everyone's ping rising at once");
        Common.setting(cmd, plugin, cat, "network spikemultiplier", "network.ping-spike.multiplier", Arg.NUMBER, "Ping must rise this many times above baseline");
        Common.setting(cmd, plugin, cat, "network attackmessage", "network.attack-message", Arg.TEXT, "Kick text for new players during attacks");
        Common.setting(cmd, plugin, cat, "network lockdownmessage", "network.lockdown-message", Arg.TEXT, "Kick text during lockdown");

        cmd.add(cat, "network botpatterns", "", Sub.Level.VIEW, "Name patterns refused during attacks", c -> {
            List<String> list = patterns(plugin);
            c.header("Bot name patterns (" + list.size() + ")");
            if (list.isEmpty()) c.line("None.");
            for (String s : list) c.sender.sendMessage(Text.color(" &8- &f") + s);
        });

        cmd.add(cat, "network botpattern add", "<regex>", Sub.Level.ADMIN, "Adds a regex for bot names (applied during attacks)", c -> {
            String regex = c.rest(0, null);
            if (regex == null) throw c.usage("missing regex");
            try {
                Pattern.compile(regex);
            } catch (PatternSyntaxException e) {
                throw Ctx.error("Invalid regex: " + e.getDescription());
            }
            List<String> list = patterns(plugin);
            if (list.contains(regex)) throw Ctx.error("That pattern is already listed.");
            list.add(regex);
            plugin.configs().setValue("network.bot-name-patterns", list);
            c.ok("Pattern added (" + list.size() + " total).");
        }, Arg.TEXT);

        cmd.add(cat, "network botpattern remove", "<regex>", Sub.Level.ADMIN, "Removes a bot-name regex", c -> {
            String regex = c.rest(0, null);
            if (regex == null) throw c.usage("missing regex");
            List<String> list = patterns(plugin);
            if (!list.remove(regex)) throw Ctx.error("That pattern is not listed.");
            plugin.configs().setValue("network.bot-name-patterns", list);
            c.ok("Pattern removed.");
        }, Arg.dynamic("regex", (p, s) -> patterns(p)));
    }

    private static List<String> patterns(McGuardPlugin plugin) {
        List<String> out = new ArrayList<>();
        Object raw = plugin.configs().get("network.bot-name-patterns");
        if (raw instanceof List) {
            for (Object o : (List<?>) raw) {
                if (o != null) out.add(String.valueOf(o));
            }
        }
        return out;
    }
}
