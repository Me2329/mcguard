package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.data.FlagEntry;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.data.PlayerRecord;
import com.mcserver.mcguard.util.Durations;
import com.mcserver.mcguard.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** config get/set, backups, profiles, presets, server-wide tuning, the webhook and storage. */
final class ConfigCommands {

    private ConfigCommands() { }

    /** Ready-made setting bundles. Each entry is path -> value. */
    static final Map<String, Object[][]> PRESETS = new LinkedHashMap<>();

    static {
        PRESETS.put("default", new Object[][]{{"mode", "balanced"}, {"sensitivity", "normal"}});
        PRESETS.put("lenient", new Object[][]{{"mode", "balanced"}, {"sensitivity", "low"}, {"punishments.autoban", false}});
        PRESETS.put("strict", new Object[][]{{"mode", "strict"}, {"sensitivity", "high"}});
        PRESETS.put("paranoid", new Object[][]{{"mode", "paranoid"}, {"sensitivity", "extreme"}});
        PRESETS.put("observe", new Object[][]{{"mode", "observe"}, {"punishments.autokick", false}, {"punishments.autoban", false}});
        PRESETS.put("survival", new Object[][]{{"mode", "balanced"}, {"checks.xray.enabled", true}, {"checks.bait.enabled", true},
                {"checks.esp.enabled", true}, {"client.scan.enabled", true}});
        PRESETS.put("pvp", new Object[][]{{"mode", "strict"}, {"checks.reach.sensitivity", 0.85}, {"checks.killaura.sensitivity", 0.85},
                {"checks.aim.sensitivity", 0.85}, {"checks.autoclicker.sensitivity", 0.85}, {"checks.xray.enabled", false},
                {"checks.bait.enabled", false}});
        PRESETS.put("minigame", new Object[][]{{"mode", "balanced"}, {"checks.xray.enabled", false}, {"checks.bait.enabled", false},
                {"checks.esp.enabled", false}, {"applies-to.adventure", true}});
        PRESETS.put("creative", new Object[][]{{"applies-to.creative", false}, {"applies-to.allow-flight", false},
                {"checks.xray.enabled", false}, {"checks.bait.enabled", false}});
        PRESETS.put("anarchy", new Object[][]{{"mode", "balanced"}, {"checks.speed.enabled", false}, {"checks.flight.enabled", false},
                {"checks.glide.enabled", false}, {"checks.killaura.enabled", false}, {"checks.reach.enabled", false},
                {"checks.aim.enabled", false}, {"checks.xray.enabled", false}, {"checks.bait.enabled", false},
                {"checks.esp.enabled", false}, {"client.scan.enabled", false}});
    }

    static void register(McGuardCommand cmd, McGuardPlugin plugin) {
        registerConfig(cmd, plugin);
        registerTuning(cmd, plugin);
        registerStorage(cmd, plugin);
    }

    // ================================================================== config

    private static void registerConfig(McGuardCommand cmd, McGuardPlugin plugin) {
        String cat = "config";

        cmd.add(cat, "config get", "<path>", Sub.Level.VIEW, "Shows any config.yml value", c -> {
            String path = c.req(0, "path");
            if (!plugin.configs().exists(path)) throw Ctx.error("No such setting: " + path);
            if (plugin.configs().isSection(path)) {
                c.kv(path, "section: " + String.join(", ", plugin.configs().children(path)));
                return;
            }
            Common.showValue(c, path);
        }, Arg.PATH);

        cmd.add(cat, "config set", "<path> <value>", Sub.Level.ADMIN, "Sets any config.yml value (type-checked, saved, applied live)", c -> {
            String path = c.req(0, "path");
            String value = c.rest(1, null);
            if (value == null) throw c.usage("missing value");
            if (!plugin.configs().exists(path) && !path.startsWith("applies-to.players.") && !path.contains(".applies-to.")) {
                throw Ctx.error("No such setting: " + path + ". Use /mcguard config search <text>.");
            }
            String stored = plugin.configs().set(path, value);
            plugin.violations().invalidateAll();
            c.ok(path + " = " + stored);
        }, Arg.PATH, Arg.TEXT);

        cmd.add(cat, "config reset", "<path>", Sub.Level.ADMIN, "Restores one value or section to its default", c -> {
            String path = c.req(0, "path");
            if (!plugin.configs().reset(path)) throw Ctx.error("No default for " + path + ".");
            plugin.violations().invalidateAll();
            c.ok(path + " reset to default.");
        }, Arg.PATH);

        cmd.add(cat, "config resetall", "confirm", Sub.Level.ADMIN, "Restores the whole config.yml to defaults (backs up first)", c -> {
            if (!"confirm".equals(c.lower(0))) throw Ctx.error("This replaces your whole config. Run /mcguard config resetall confirm");
            String backup = plugin.configs().backup(null);
            plugin.configs().resetAll();
            plugin.violations().invalidateAll();
            c.ok("config.yml reset to defaults. Your old config was saved as backups/" + backup);
        }, Arg.of("confirm", "confirm"));

        cmd.add(cat, "config list", "[section]", Sub.Level.VIEW, "Lists the keys of a config section", c -> {
            String section = c.arg(0);
            List<String> keys = section == null ? plugin.configs().children("") : plugin.configs().children(section);
            if (keys.isEmpty()) throw Ctx.error(section == null ? "Empty config." : "No section named " + section + ".");
            c.header(section == null ? "config.yml" : section);
            for (String k : keys) {
                String full = section == null ? k : section + "." + k;
                if (plugin.configs().isSection(full)) c.line("&b" + k + "/");
                else c.kv(k, Common.show(plugin.configs().get(full)));
            }
        }, Arg.dynamic("section", (p, s) -> {
            List<String> out = new ArrayList<>();
            for (String k : p.configs().leafPaths()) {
                int dot = k.lastIndexOf('.');
                if (dot > 0 && !out.contains(k.substring(0, dot))) out.add(k.substring(0, dot));
            }
            return out;
        }));

        cmd.add(cat, "config search", "<text>", Sub.Level.VIEW, "Finds settings whose path contains the text", c -> {
            String q = c.req(0, "text").toLowerCase(Locale.ROOT);
            List<String> hits = new ArrayList<>();
            for (String k : plugin.configs().leafPaths()) {
                if (k.toLowerCase(Locale.ROOT).contains(q)) hits.add(k);
            }
            c.header(hits.size() + " setting(s) match '" + Text.sanitize(q, 24) + "'");
            for (int i = 0; i < Math.min(25, hits.size()); i++) {
                c.kv(hits.get(i), Common.show(plugin.configs().get(hits.get(i))));
            }
            if (hits.size() > 25) c.line("... and " + (hits.size() - 25) + " more; narrow the search.");
        }, Arg.TEXT);

        cmd.add(cat, "config warnings", "", Sub.Level.VIEW, "Problems found while loading config.yml", c -> {
            List<String> w = plugin.configs().warnings();
            if (w.isEmpty()) {
                c.ok("No warnings.");
                return;
            }
            for (String s : w) c.line("&e" + s);
        });

        cmd.add(cat, "config backup", "[name]", Sub.Level.ADMIN, "Saves a copy of config.yml in backups/", c -> {
            String name = plugin.configs().backup(c.arg(0));
            c.ok("Saved backups/" + name);
        }, Arg.TEXT);

        cmd.add(cat, "config restore", "<name>", Sub.Level.ADMIN, "Restores config.yml from a backup", c -> {
            String name = c.req(0, "backup name");
            plugin.flushIo(5000L);
            try {
                plugin.configs().restore(name.endsWith(".yml") ? name.substring(0, name.length() - 4) : name);
            } catch (IOException | InvalidConfigurationException e) {
                throw Ctx.error("Restore failed: " + e.getMessage());
            }
            plugin.violations().invalidateAll();
            c.ok("Restored " + name + ".");
        }, Arg.BACKUP);

        cmd.add(cat, "config backups", "", Sub.Level.VIEW, "Lists config backups", c -> {
            List<String> list = plugin.configs().backups();
            c.header("Backups (" + list.size() + ")");
            if (list.isEmpty()) c.line("None.");
            for (String s : list) c.line("&f" + s);
        });

        cmd.add(cat, "profile save", "<name>", Sub.Level.ADMIN, "Saves the current settings as a named profile", c -> {
            String name = c.req(0, "name");
            plugin.configs().saveProfile(name);
            c.ok("Profile '" + name + "' saved.");
        }, Arg.PROFILE);

        cmd.add(cat, "profile load", "<name>", Sub.Level.ADMIN, "Switches to a saved profile (backs up first)", c -> {
            String name = c.req(0, "name");
            plugin.flushIo(5000L);
            try {
                plugin.configs().loadProfile(name);
            } catch (IOException | InvalidConfigurationException e) {
                throw Ctx.error("Could not load profile: " + e.getMessage());
            }
            plugin.violations().invalidateAll();
            c.ok("Profile '" + name + "' loaded.");
        }, Arg.PROFILE);

        cmd.add(cat, "profile delete", "<name>", Sub.Level.ADMIN, "Deletes a saved profile", c -> {
            String name = c.req(0, "name");
            if (!plugin.configs().deleteProfile(name)) throw Ctx.error("No profile named " + name + ".");
            c.ok("Profile '" + name + "' deleted.");
        }, Arg.PROFILE);

        cmd.add(cat, "profile list", "", Sub.Level.VIEW, "Lists saved profiles", c -> {
            List<String> list = plugin.configs().profiles();
            c.header("Profiles (" + list.size() + ")");
            if (list.isEmpty()) c.line("None. Save one with /mcguard profile save <name>");
            for (String s : list) c.line("&f" + s);
        });

        cmd.add(cat, "preset", "<name>", Sub.Level.ADMIN, "Applies a ready-made setting bundle (backs up first)", c -> {
            String name = c.req(0, "preset").toLowerCase(Locale.ROOT);
            Object[][] values = PRESETS.get(name);
            if (values == null) throw Ctx.error("Presets: " + String.join(", ", PRESETS.keySet()));
            String backup = plugin.configs().backup("before-preset-" + name);
            for (Object[] kv : values) plugin.configs().setValue((String) kv[0], kv[1]);
            plugin.violations().invalidateAll();
            c.ok("Preset '" + name + "' applied (" + values.length + " settings). Previous config: backups/" + backup);
        }, Arg.dynamic("preset", (p, s) -> new ArrayList<>(PRESETS.keySet())));

        cmd.add(cat, "preset list", "", Sub.Level.VIEW, "Shows what each preset changes", c -> {
            c.header("Presets");
            for (Map.Entry<String, Object[][]> e : PRESETS.entrySet()) {
                List<String> parts = new ArrayList<>();
                for (Object[] kv : e.getValue()) parts.add(kv[0] + "=" + kv[1]);
                c.raw(" &b" + e.getKey() + " &8- &7" + String.join(", ", parts));
            }
        });
    }

    // ================================================================== tuning

    private static void registerTuning(McGuardCommand cmd, McGuardPlugin plugin) {
        String cat = "tuning";

        cmd.add(cat, "mode", "[observe|balanced|strict|paranoid]", Sub.Level.ADMIN, "Global enforcement mode", c -> {
            if (!c.has(0)) {
                c.kv("Mode", plugin.settings().mode.id() + " - " + plugin.settings().mode.description);
                return;
            }
            String stored = plugin.configs().set("mode", c.lower(0));
            c.ok("Mode set to " + stored + ": " + plugin.settings().mode.description);
        }, Arg.MODE);

        cmd.add(cat, "sensitivity", "[low|normal|high|extreme]", Sub.Level.ADMIN, "Global detection sensitivity", c -> {
            if (!c.has(0)) {
                c.kv("Sensitivity", plugin.settings().sensitivityName);
                return;
            }
            String stored = plugin.configs().set("sensitivity", c.lower(0));
            c.ok("Sensitivity set to " + stored + ".");
        }, Arg.SENSITIVITY);

        Common.setting(cmd, plugin, cat, "lagcomp", "lag-compensation.enabled", Arg.BOOL, "Compensates checks for high ping");
        Common.setting(cmd, plugin, cat, "pingthreshold", "lag-compensation.ping-threshold-ms", Arg.NUMBER, "Ping above which lag compensation kicks in");
        Common.setting(cmd, plugin, cat, "maxping", "lag-compensation.max-ping-ms", Arg.NUMBER, "Ping above which movement checks pause");
        Common.setting(cmd, plugin, cat, "tpsthreshold", "lag-compensation.tps-threshold", Arg.NUMBER, "TPS below which checks relax");
        Common.setting(cmd, plugin, cat, "setbacks", "setbacks.enabled", Arg.BOOL, "Teleports cheaters back instead of only flagging");
        Common.setting(cmd, plugin, cat, "nofalldamage", "setbacks.nofall-damage", Arg.BOOL, "Applies the fall damage NoFall avoided");
        Common.setting(cmd, plugin, cat, "bedrocklenient", "setbacks.bedrock-lenient", Arg.BOOL, "Looser tolerances for Bedrock players");
        Common.setting(cmd, plugin, cat, "decay", "violations.decay-per-second", Arg.NUMBER, "VL removed per second from quiet checks");
        Common.setting(cmd, plugin, cat, "decayinterval", "violations.decay-interval-seconds", Arg.NUMBER, "How often decay runs");
        Common.setting(cmd, plugin, cat, "historysize", "violations.history-size", Arg.NUMBER, "Flags kept per player for /mcguard history");
        Common.setting(cmd, plugin, cat, "prefix", "prefix", Arg.TEXT, "Chat prefix of McGuard messages");

        cmd.add(cat, "grace", "<join|teleport|world|respawn|velocity|gamemode> [ms]", Sub.Level.ADMIN,
                "Pause after an event during which checks are lenient", c -> {
                    String which = c.req(0, "event").toLowerCase(Locale.ROOT);
                    String path;
                    switch (which) {
                        case "join":
                            path = "grace.join-ms";
                            break;
                        case "teleport":
                            path = "grace.teleport-ms";
                            break;
                        case "world":
                            path = "grace.world-change-ms";
                            break;
                        case "respawn":
                            path = "grace.respawn-ms";
                            break;
                        case "velocity":
                            path = "grace.velocity-ms";
                            break;
                        case "gamemode":
                            path = "grace.gamemode-ms";
                            break;
                        default:
                            throw Ctx.error("Events: join, teleport, world, respawn, velocity, gamemode");
                    }
                    if (!c.has(1)) {
                        Common.showValue(c, path);
                        return;
                    }
                    long ms = c.integer(1, 0, 60_000);
                    plugin.configs().setValue(path, ms);
                    c.ok(path + " = " + ms + " ms");
                }, Arg.of("event", "join", "teleport", "world", "respawn", "velocity", "gamemode"), Arg.NUMBER);

        cmd.add(cat, "worlds", "", Sub.Level.VIEW, "Worlds where McGuard checks are off", c -> {
            c.header("Worlds");
            for (World w : Bukkit.getWorlds()) {
                boolean off = plugin.settings().disabledWorlds.contains(w.getName().toLowerCase(Locale.ROOT));
                c.line("&f" + w.getName() + " " + (off ? "&cchecks off" : "&achecks on"));
            }
        });

        cmd.add(cat, "world disable", "<world>", Sub.Level.ADMIN, "Turns checks off in a world", c -> setWorld(c, plugin, false), Arg.WORLD);
        cmd.add(cat, "world enable", "<world>", Sub.Level.ADMIN, "Turns checks back on in a world", c -> setWorld(c, plugin, true), Arg.WORLD);
    }

    private static void setWorld(Ctx c, McGuardPlugin plugin, boolean enable) {
        String name = c.req(0, "world");
        World w = Bukkit.getWorld(name);
        if (w == null) throw Ctx.error("No world named " + name + ".");
        List<String> list = new ArrayList<>();
        Object raw = plugin.configs().get("disabled-worlds");
        if (raw instanceof List) {
            for (Object o : (List<?>) raw) {
                if (o != null && !String.valueOf(o).equalsIgnoreCase(w.getName())) list.add(String.valueOf(o));
            }
        }
        if (!enable) list.add(w.getName());
        plugin.configs().setValue("disabled-worlds", list);
        c.ok("Checks " + (enable ? "enabled" : "disabled") + " in " + w.getName() + ".");
    }

    // ================================================================== webhook & storage

    private static void registerStorage(McGuardCommand cmd, McGuardPlugin plugin) {
        String cat = "storage";

        cmd.add(cat, "webhook", "[true|false]", Sub.Level.ADMIN, "Discord webhook on/off", c -> {
            if (!c.has(0)) {
                Common.showValue(c, "webhook.enabled");
                c.kv("Last result", plugin.webhook().lastResult() == null ? "-" : plugin.webhook().lastResult());
                c.kv("Queued", plugin.webhook().pending());
                return;
            }
            boolean on = c.bool(0);
            if (on && plugin.settings().webhookUrl.isEmpty()) throw Ctx.error("Set the URL first: /mcguard webhook url <https://discord.com/api/webhooks/...>");
            plugin.configs().setValue("webhook.enabled", on);
            c.ok("Webhook " + (on ? "enabled." : "disabled."));
        }, Arg.BOOL);

        cmd.add(cat, "webhook url", "<url>", Sub.Level.ADMIN, "Discord webhook URL (https://)", c -> {
            String url = c.req(0, "url");
            plugin.configs().set("webhook.url", url);
            c.ok("Webhook URL saved. Test it with /mcguard webhook test");
        }, Arg.TEXT);

        cmd.add(cat, "webhook test", "", Sub.Level.ADMIN, "Sends a test message to the webhook", c -> {
            if (!plugin.webhook().test(c.by())) throw Ctx.error("No webhook URL set.");
            c.ok("Test sent; check /mcguard webhook for the result.");
        });

        Common.setting(cmd, plugin, cat, "webhook minvl", "webhook.min-vl", Arg.NUMBER, "Minimum VL before flags are posted");
        Common.setting(cmd, plugin, cat, "webhook username", "webhook.username", Arg.TEXT, "Name the webhook posts as");

        cmd.add(cat, "webhook event", "<flags|punishments|attacks> [true|false]", Sub.Level.ADMIN, "Chooses what is posted", c -> {
            String which = c.req(0, "event").toLowerCase(Locale.ROOT);
            if (!Arrays.asList("flags", "punishments", "attacks").contains(which)) throw Ctx.error("Events: flags, punishments, attacks");
            String path = "webhook.events." + which;
            if (!c.has(1)) {
                Common.showValue(c, path);
                return;
            }
            boolean on = c.bool(1);
            plugin.configs().setValue(path, on);
            c.ok("Webhook " + which + ": " + (on ? "on" : "off"));
        }, Arg.of("event", "flags", "punishments", "attacks"), Arg.BOOL);

        Common.setting(cmd, plugin, cat, "logfile", "logging.file", Arg.BOOL, "Writes flags to logs/flags-<date>.log");
        Common.setting(cmd, plugin, cat, "logconsole", "logging.console-flags", Arg.BOOL, "Prints every flag to the console");
        Common.setting(cmd, plugin, cat, "saveinterval", "storage.save-interval-seconds", Arg.NUMBER, "How often player records are saved");
        Common.setting(cmd, plugin, cat, "retention", "storage.retention-days", Arg.NUMBER, "Days before inactive records may be purged");

        cmd.add(cat, "logs", "[player] [lines]", Sub.Level.VIEW, "Today's flag log, optionally for one player", c -> {
            String who = c.arg(0);
            int lines = c.has(1) ? c.integer(1, 1, 100) : 15;
            File f = new File(plugin.logger().directory(), "flags-" + new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date()) + ".log");
            c.async(() -> {
                if (!f.isFile()) throw Ctx.error("No flags logged today.");
                Deque<String> tail = new ArrayDeque<>();
                try {
                    for (String l : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                        if (who != null && !l.toLowerCase(Locale.ROOT).contains("| " + who.toLowerCase(Locale.ROOT) + " |")) continue;
                        tail.addLast(l);
                        if (tail.size() > lines) tail.pollFirst();
                    }
                } catch (IOException e) {
                    throw Ctx.error("Could not read the log: " + e.getMessage());
                }
                c.header("Flags today" + (who == null ? "" : " - " + who) + " (" + tail.size() + ")");
                if (tail.isEmpty()) c.line("Nothing.");
                for (String l : tail) c.sender.sendMessage(Text.sanitize(l, 250));
            });
        }, Arg.OFFLINE, Arg.of("lines", "10", "25", "50"));

        cmd.add(cat, "save", "", Sub.Level.ADMIN, "Saves all McGuard data now", c -> {
            plugin.records().saveAllNow();
            plugin.bans().save();
            plugin.firewall().save();
            plugin.staff().save();
            plugin.configs().save();
            c.ok("Saved records, bans, firewall, staff preferences and config.");
        });

        cmd.add(cat, "purge", "<days>", Sub.Level.ADMIN, "Deletes records of players not seen for N days", c -> {
            int days = c.integer(0, 1, 36_500);
            c.async(() -> c.ok("Deleted " + plugin.records().purge(days) + " record(s) older than " + days + " days."));
        }, Arg.of("days", "30", "90", "365"));

        cmd.add(cat, "records", "", Sub.Level.VIEW, "Player record storage statistics", c -> {
            c.kv("Known players", plugin.records().knownCount());
            c.kv("Index ready", Text.yesNo(plugin.records().isIndexed()));
            c.kv("Folder", plugin.records().directory().getPath());
        });

        cmd.add(cat, "export", "<player>", Sub.Level.ADMIN, "Writes a full evidence report for a player to logs/", c -> {
            String name = c.req(0, "player");
            Player online = Bukkit.getPlayerExact(name);
            PlayerData live = online == null ? null : plugin.players().get(online.getUniqueId());
            List<FlagEntry> flags = live == null ? new ArrayList<>() : new ArrayList<>(live.history);
            c.async(() -> {
                PlayerRecord r = PlayerCommands.find(plugin, name);
                StringBuilder b = new StringBuilder();
                b.append("McGuard evidence report\nGenerated: ").append(Durations.stamp(System.currentTimeMillis()))
                        .append(" by ").append(c.by()).append('\n');
                synchronized (r) {
                    b.append("Player: ").append(r.name).append(" (").append(r.uuid).append(")\n");
                    b.append("First seen: ").append(Durations.stamp(r.firstSeen)).append("\nLast seen: ")
                            .append(Durations.stamp(r.lastSeen)).append("\nPlaytime: ").append(Durations.format(r.playtimeMs))
                            .append(" (").append(r.sessions).append(" sessions)\n");
                    b.append("Verified: ").append(r.verified).append("\nWarnings: ").append(r.warnings).append('\n');
                    b.append("Brands: ").append(String.join(", ", r.brands)).append('\n');
                    b.append("Detected mods:\n");
                    for (Map.Entry<String, String> e : r.mods.entrySet()) b.append("  ").append(e.getKey()).append(" - ").append(e.getValue()).append('\n');
                    b.append("Lifetime flags:\n");
                    for (Map.Entry<String, Integer> e : r.flagTotals.entrySet()) b.append("  ").append(e.getKey()).append(": ").append(e.getValue()).append('\n');
                    b.append("Ores: ").append(r.ores).append(" stone: ").append(r.stone).append('\n');
                    b.append("Punishments:\n");
                    for (PlayerRecord.Punishment pu : r.punishments) {
                        b.append("  ").append(Durations.stamp(pu.time)).append(' ').append(pu.type).append(" by ").append(pu.by)
                                .append(": ").append(pu.reason).append('\n');
                    }
                    b.append("Notes:\n");
                    for (PlayerRecord.Note n : r.notes) b.append("  ").append(Durations.stamp(n.time)).append(' ').append(n.author).append(": ").append(n.text).append('\n');
                }
                if (!flags.isEmpty()) {
                    b.append("Session flags (newest first):\n");
                    for (FlagEntry e : flags) {
                        b.append("  ").append(Durations.stamp(e.time)).append(' ').append(e.check.id).append(" vl=").append(Text.f1(e.vl))
                                .append(" ping=").append(e.ping).append(" tps=").append(Text.f1(e.tps)).append(' ').append(e.world)
                                .append(' ').append(Text.f1(e.x)).append(' ').append(Text.f1(e.y)).append(' ').append(Text.f1(e.z))
                                .append(" | ").append(e.detail).append('\n');
                    }
                }
                String file = "export-" + r.name.replaceAll("[^A-Za-z0-9_.-]", "_") + "-" + Durations.stamp(System.currentTimeMillis()).replace(' ', '_').replace(':', '-') + ".txt";
                plugin.logger().write(file, b.toString());
                c.ok("Wrote logs/" + file);
            });
        }, Arg.OFFLINE);

        cmd.add(cat, "checkids", "", Sub.Level.VIEW, "Every check id (for permissions like mcguard.bypass.<id>)", c -> {
            List<String> ids = new ArrayList<>();
            for (CheckType t : CheckType.values()) ids.add(t.id);
            c.raw("&f" + String.join("&7, &f", ids));
        });
    }
}
