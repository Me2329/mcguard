package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.client.Signatures;
import com.mcserver.mcguard.data.ClientProfile;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.util.Text;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** The join-time client scanner (hacked clients and single hack mods) and the signature database. */
final class ClientCommands {

    private ClientCommands() { }

    private static final Arg EVENT = Arg.of("event", "blocked", "shielded", "timeout", "missing-brand", "spoof");

    static void register(McGuardCommand cmd, McGuardPlugin plugin) {
        registerClient(cmd, plugin);
        registerSignatures(cmd, plugin);
    }

    private static void registerClient(McGuardCommand cmd, McGuardPlugin plugin) {
        String cat = "client";

        cmd.add(cat, "client", "<player>", Sub.Level.VIEW, "Client report: brand, channels, probe result, detected hacks/mods", c -> {
            Player p = c.player(0);
            plugin.client().report(c.sender, c.data(p));
        }, Arg.PLAYER);

        cmd.add(cat, "client scan", "<player>", Sub.Level.VIEW, "Re-scans a player's client for hacked clients and hack mods now", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            if (d.bedrock) throw Ctx.error(p.getName() + " is on Bedrock; Java client scanning does not apply.");
            c.onTarget(p, () -> plugin.client().scan(p, d, c.sender));
            c.send("&7Scanning " + p.getName() + "...");
        }, Arg.PLAYER);

        cmd.add(cat, "client scanall", "", Sub.Level.ADMIN, "Re-scans every online Java player", c ->
                plugin.client().scanAll(c.sender));

        cmd.add(cat, "client flagged", "", Sub.Level.VIEW, "Online players with hack-client signals, spoofed brands or blocked probes", c -> {
            List<String> list = plugin.client().flagged();
            c.header("Flagged clients (" + list.size() + ")");
            if (list.isEmpty()) c.line("Nobody.");
            for (String name : list) {
                PlayerData d = null;
                for (PlayerData pd : plugin.players().all()) {
                    if (pd.name.equals(name)) d = pd;
                }
                if (d == null) continue;
                c.sender.sendMessage(Text.color(" &c" + name + " &7probe " + d.client.probe.name().toLowerCase(Locale.ROOT)
                        + " &8| ") + Text.sanitize(String.join(", ", d.client.mods.keySet()), 120));
            }
        });

        cmd.add(cat, "client mods", "<player>", Sub.Level.VIEW, "Mods and clients detected on a player, with evidence", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            c.header("Detected on " + p.getName());
            if (d.client.mods.isEmpty()) c.line("Nothing detected.");
            for (Map.Entry<String, String> e : d.client.mods.entrySet()) {
                Signatures.Signature sig = byName(plugin, e.getKey());
                String color = sig != null && sig.isCheat() ? "&c" : "&e";
                c.sender.sendMessage(Text.color(" " + color) + Text.sanitize(e.getKey(), 60) + Text.color(" &8- &7")
                        + Text.sanitize(e.getValue(), 120));
            }
        }, Arg.PLAYER);

        cmd.add(cat, "client brand", "<player>", Sub.Level.VIEW, "Client brand and where it came from", c -> {
            Player p = c.player(0);
            ClientProfile cp = c.data(p).client;
            c.kv("Brand", cp.brand == null ? "none received" : Text.sanitize(cp.brand, 64));
            c.kv("Source", cp.brandSource == null ? "-" : cp.brandSource);
            c.kv("Spoof suspected", cp.spoofSuspected ? Text.sanitize(cp.spoofReason, 120) : "no");
        }, Arg.PLAYER);

        cmd.add(cat, "client channels", "<player>", Sub.Level.VIEW, "Plugin channels a client registered (mods announce themselves here)", c -> {
            Player p = c.player(0);
            ClientProfile cp = c.data(p).client;
            List<String> list = new ArrayList<>(cp.channels);
            list.sort(String::compareTo);
            c.header(p.getName() + " channels (" + list.size() + ")");
            if (list.isEmpty()) c.line("None.");
            StringBuilder b = new StringBuilder();
            for (String ch : list) {
                if (b.length() > 0) b.append(", ");
                b.append(ch);
            }
            if (b.length() > 0) c.sender.sendMessage(Text.sanitize(b.toString(), 2000));
        }, Arg.PLAYER);

        cmd.add(cat, "client brands", "", Sub.Level.VIEW, "Which clients the online players use", c -> {
            Map<String, Integer> counts = new TreeMap<>();
            for (PlayerData d : plugin.players().all()) {
                String b = d.bedrock ? "bedrock" : Text.sanitize(d.client.brandOr("unknown"), 32).toLowerCase(Locale.ROOT);
                counts.merge(b, 1, Integer::sum);
            }
            c.header("Client brands online");
            if (counts.isEmpty()) c.line("Nobody online.");
            for (Map.Entry<String, Integer> e : counts.entrySet()) {
                c.sender.sendMessage(Text.color(" &f" + e.getValue() + "x &7") + e.getKey());
            }
        });

        cmd.add(cat, "client action", "<event> [allow|info|watch|flag|kick|ban]", Sub.Level.ADMIN,
                "What to do when a probe is blocked/shielded/times out, the brand is missing, or spoofed", c -> {
                    String event = c.req(0, "event").toLowerCase(Locale.ROOT);
                    String path;
                    switch (event) {
                        case "blocked":
                            path = "client.probe.on-blocked";
                            break;
                        case "shielded":
                            path = "client.probe.on-shielded";
                            break;
                        case "timeout":
                            path = "client.probe.on-timeout";
                            break;
                        case "missing-brand":
                        case "missingbrand":
                        case "nobrand":
                            path = "client.brand.missing-action";
                            break;
                        case "spoof":
                        case "spoofed":
                            path = "client.brand.spoof-action";
                            break;
                        default:
                            throw Ctx.error("Events: blocked, shielded, timeout, missing-brand, spoof");
                    }
                    if (!c.has(1)) {
                        Common.showValue(c, path);
                        return;
                    }
                    Signatures.Action a = Signatures.Action.parse(c.arg(1), null);
                    if (a == null) throw Ctx.error("Actions: allow, info, watch, flag, kick, ban");
                    plugin.configs().set(path, a.id());
                    c.ok(event + " -> " + a.id());
                }, EVENT, Arg.SIG_ACTION);

        Common.setting(cmd, plugin, cat, "client scanning", "client.scan.enabled", Arg.BOOL, "Scans every Java client on join");
        Common.setting(cmd, plugin, cat, "client delay", "client.scan.delay-ticks", Arg.NUMBER, "Ticks after join before the scan starts");
        Common.setting(cmd, plugin, cat, "client rescan", "client.scan.rescan-minutes", Arg.NUMBER, "Re-scan everyone every N minutes (0 = off)");
        Common.setting(cmd, plugin, cat, "client probe", "client.probe.enabled", Arg.BOOL, "Translation/keybind probe that finds hidden mods (Paper)");
        Common.setting(cmd, plugin, cat, "client proberounds", "client.probe.max-rounds", Arg.NUMBER, "Probe rounds per scan (more = more mods checked)");
        Common.setting(cmd, plugin, cat, "client autowatch", "client.auto-watch", Arg.BOOL, "Adds players with hack signals to the watchlist");
        Common.setting(cmd, plugin, cat, "client maxchannels", "client.channels.max", Arg.NUMBER, "Channel registrations before a client is kicked as a flood");
        Common.setting(cmd, plugin, cat, "client kickmessage", "client.kick-message", Arg.TEXT, "Kick text for disallowed clients ({name})");
        Common.setting(cmd, plugin, cat, "client banduration", "client.ban-duration", Arg.DURATION, "Ban length for signatures with action ban");
        Common.setting(cmd, plugin, cat, "client fairplay", "client.fairplay.enabled", Arg.BOOL, "Sends the Xaero/JourneyMap fair-play codes that disable radar/cave maps");

        cmd.add(cat, "client pack", "[url|off] [sha1]", Sub.Level.ADMIN, "Server resource pack sent on join (overrides x-ray packs)", c -> {
            if (!c.has(0)) {
                Common.showValue(c, "client.resource-pack.url");
                Common.showValue(c, "client.resource-pack.sha1");
                return;
            }
            String url = c.arg(0);
            if (url.equalsIgnoreCase("off") || url.equalsIgnoreCase("none")) {
                plugin.configs().set("client.resource-pack.url", "");
                plugin.configs().set("client.resource-pack.sha1", "");
                c.ok("Server resource pack removed.");
                return;
            }
            if (!url.startsWith("https://") && !url.startsWith("http://")) throw Ctx.error("The pack URL must start with http(s)://");
            String sha1 = c.has(1) ? c.arg(1).toLowerCase(Locale.ROOT) : "";
            if (!sha1.isEmpty() && !sha1.matches("[0-9a-f]{40}")) throw Ctx.error("The SHA-1 must be 40 hex characters.");
            plugin.configs().set("client.resource-pack.url", url);
            plugin.configs().set("client.resource-pack.sha1", sha1);
            c.ok("Resource pack set" + (sha1.isEmpty() ? " (without SHA-1: clients re-download it every join)." : "."));
        }, Arg.of("url", "off"), Arg.TEXT);

        Common.setting(cmd, plugin, cat, "client packenforce", "client.resource-pack.enforce", Arg.BOOL, "Marks the pack as required (1.17+ clients)");
        Common.setting(cmd, plugin, cat, "client packkick", "client.resource-pack.kick-on-decline", Arg.BOOL, "Kicks players who decline or fail the pack");
    }

    private static Signatures.Signature byName(McGuardPlugin plugin, String name) {
        for (Signatures.Signature s : plugin.signatures().all()) {
            if (s.name.equals(name) || s.id.equals(name)) return s;
        }
        return null;
    }

    private static void registerSignatures(McGuardCommand cmd, McGuardPlugin plugin) {
        String cat = "client";

        cmd.add(cat, "signatures", "[category]", Sub.Level.VIEW, "Known hacked clients, hack mods, hiders and allowed mods", c -> {
            String only = c.lower(0);
            List<Signatures.Signature> list = new ArrayList<>();
            for (Signatures.Signature s : plugin.signatures().all()) {
                if (only == null || s.category.equalsIgnoreCase(only)) list.add(s);
            }
            c.header("Signatures (" + list.size() + ")" + (only == null ? "" : " - " + only));
            if (list.isEmpty()) c.line("None. Categories: client, hack, hider, mod, loader, legit");
            for (Signatures.Signature s : list) {
                String color = s.isCheat() ? "&c" : s.category.equals("hider") ? "&6" : "&a";
                c.line(color + s.id + " &7" + s.name + " &8[" + s.category + "] &f" + s.action.id());
            }
        }, Arg.of("category", "client", "hack", "hider", "mod", "loader", "legit"));

        cmd.add(cat, "signatures info", "<id>", Sub.Level.VIEW, "Everything McGuard matches for one signature", c -> {
            Signatures.Signature s = sig(c, plugin, 0);
            c.header(s.name + " (" + s.id + ")");
            c.kv("Category", s.category);
            c.kv("Action", s.action.id());
            if (!s.brands.isEmpty()) c.kv("Brand patterns", s.brands.size());
            if (!s.channelGlobs.isEmpty()) c.kv("Channels", String.join(", ", s.channelGlobs));
            if (!s.keys.isEmpty()) c.kv("Translation keys", String.join(", ", s.keys));
            if (!s.keybinds.isEmpty()) c.kv("Keybinds", String.join(", ", s.keybinds));
            if (!s.features.isEmpty()) c.kv("Features", String.join(", ", s.features));
            if (s.note != null && !s.note.isEmpty()) c.kv("Note", s.note);
        }, Arg.SIGNATURE);

        cmd.add(cat, "signatures action", "<id> [allow|info|watch|flag|kick|ban]", Sub.Level.ADMIN,
                "Changes what happens when a client/mod is detected", c -> {
                    Signatures.Signature s = sig(c, plugin, 0);
                    if (!c.has(1)) {
                        c.kv(s.name, s.action.id());
                        return;
                    }
                    Signatures.Action a = Signatures.Action.parse(c.arg(1), null);
                    if (a == null) throw Ctx.error("Actions: allow, info, watch, flag, kick, ban");
                    if (!plugin.signatures().setAction(s.id, a)) throw Ctx.error("Could not save signatures.yml.");
                    c.ok(s.name + " -> " + a.id());
                }, Arg.SIGNATURE, Arg.SIG_ACTION);

        cmd.add(cat, "signatures reload", "", Sub.Level.ADMIN, "Reloads signatures.yml", c -> {
            plugin.signatures().load();
            c.ok("Loaded " + plugin.signatures().size() + " signatures.");
            for (String w : plugin.signatures().warnings()) c.line("&e" + w);
        });

        cmd.add(cat, "signatures reset", "", Sub.Level.ADMIN, "Restores the bundled signatures.yml", c -> {
            if (!plugin.signatures().reset()) throw Ctx.error("Could not reset signatures.yml.");
            c.ok("signatures.yml restored (" + plugin.signatures().size() + " signatures).");
        });

        cmd.add(cat, "signatures test", "<brand|channel|key> <value>", Sub.Level.VIEW, "Shows which signatures a brand/channel/key would match", c -> {
            String kind = c.req(0, "kind").toLowerCase(Locale.ROOT);
            String value = c.rest(1, null);
            if (value == null) throw c.usage("missing value");
            List<Signatures.Signature> hits;
            switch (kind) {
                case "brand":
                    hits = plugin.signatures().byBrand(value);
                    break;
                case "channel":
                    hits = plugin.signatures().byChannel(value);
                    break;
                case "key":
                case "keybind":
                case "translation":
                    hits = plugin.signatures().byProbe(kind.equals("keybind") ? Signatures.KEYBIND_PREFIX + value : value);
                    break;
                default:
                    throw Ctx.error("Kind must be brand, channel, key or keybind.");
            }
            if (hits.isEmpty()) {
                c.send("&7No signature matches that " + kind + ".");
                return;
            }
            for (Signatures.Signature s : hits) c.line("&f" + s.name + " &8[" + s.category + "] &7" + s.action.id());
        }, Arg.of("kind", "brand", "channel", "key", "keybind"), Arg.TEXT);

        cmd.add(cat, "signatures cheats", "", Sub.Level.VIEW, "Only hacked clients and hack mods", c -> {
            int n = 0;
            c.header("Hacked clients and hack mods");
            for (Signatures.Signature s : plugin.signatures().all()) {
                if (!s.isCheat()) continue;
                n++;
                c.line("&c" + s.name + " &8(" + s.id + ") &7" + s.action.id());
            }
            if (n == 0) c.line("None configured.");
        });
    }

    private static Signatures.Signature sig(Ctx c, McGuardPlugin plugin, int i) {
        String id = c.req(i, "signature id");
        Signatures.Signature s = plugin.signatures().get(id);
        if (s == null) throw Ctx.error("Unknown signature '" + id + "'. See /mcguard signatures.");
        return s;
    }
}
