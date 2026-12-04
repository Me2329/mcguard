package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.CheckCategory;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.check.FloodType;
import com.mcserver.mcguard.config.CheckConfig;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.platform.Compat;
import com.mcserver.mcguard.util.Text;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Per-check configuration, categories, flood limits and the applies-to targets. */
final class CheckCommands {

    private CheckCommands() { }

    /** Parameters of the check typed in the first argument. */
    static final Arg PARAM = Arg.contextual("param", (p, s, typed) -> {
        CheckType t = typed.length > 0 ? CheckType.byId(typed[0]) : null;
        if (t == null) return new ArrayList<>();
        List<String> out = new ArrayList<>(Arrays.asList("enabled", "weight", "sensitivity", "alert", "cancel", "punish", "punish-vl"));
        out.addAll(p.settings().check(t).params().keySet());
        return out;
    });

    static final Arg CHECK_ACTION = Arg.of("action", "enable", "disable", "toggle", "weight", "sensitivity", "alert",
            "cancel", "punish", "punishvl", "set", "get", "params", "reset", "stats");

    static void register(McGuardCommand cmd, McGuardPlugin plugin) {
        registerChecks(cmd, plugin);
        registerApplies(cmd, plugin);
        registerFlood(cmd, plugin);
    }

    // ================================================================== checks

    private static void registerChecks(McGuardCommand cmd, McGuardPlugin plugin) {
        String cat = "checks";

        cmd.add(cat, "checks", "[category]", Sub.Level.VIEW, "Lists every check with its state", c -> {
            CheckCategory only = c.has(0) ? c.category(0) : null;
            Settings s = plugin.settings();
            c.header(only == null ? "Checks (" + CheckType.values().length + ")" : only.display + " checks");
            for (CheckType t : CheckType.values()) {
                if (only != null && t.category != only) continue;
                CheckConfig cc = s.check(t);
                String line = Text.color(" " + t.category.color + Text.fit(t.display, 13) + " " + (cc.enabled ? "&aon " : "&coff")
                        + " &7w&f" + Text.f1(cc.weight) + " &7punish &f" + cc.punish
                        + (cc.punishVl > 0 ? " &7@&f" + Text.f1(cc.punishVl) : ""));
                Compat.clickable(c.sender, line, Text.color("&7" + t.description + "\n&8Click for details"), "/mcguard check " + t.id);
            }
        }, Arg.CATEGORY);

        cmd.add(cat, "check", "<check> [action ...]", Sub.Level.VIEW, "Details of one check (or: check <check> <action> ...)", c -> {
            CheckType t = c.check(0);
            if (c.has(1)) {
                String action = c.lower(1);
                Sub target = cmd.match(new String[]{"check", action});
                if (target == null || target.tokens.length != 2) {
                    throw Ctx.error("Unknown action '" + c.arg(1) + "'. Actions: enable, disable, toggle, weight, sensitivity, "
                            + "alert, cancel, punish, punishvl, set, get, params, reset, stats");
                }
                if (!McGuardCommand.allowed(c.sender, target)) throw Ctx.error("You do not have permission (" + target.permission + ").");
                List<String> rest = new ArrayList<>();
                rest.add(t.id);
                for (int i = 2; i < c.size(); i++) rest.add(c.arg(i) == null ? "" : c.arg(i));
                target.handler.run(new Ctx(plugin, c.sender, target, rest.toArray(new String[0])));
                return;
            }
            info(c, plugin, t);
        }, Arg.CHECK, CHECK_ACTION);

        cmd.add(cat, "check enable", "<check>", Sub.Level.ADMIN, "Turns a check on", c -> {
            CheckType t = c.check(0);
            plugin.configs().setValue("checks." + t.id + ".enabled", true);
            c.ok(t.display + " enabled.");
        }, Arg.CHECK);

        cmd.add(cat, "check disable", "<check>", Sub.Level.ADMIN, "Turns a check off", c -> {
            CheckType t = c.check(0);
            plugin.configs().setValue("checks." + t.id + ".enabled", false);
            c.ok(t.display + " disabled.");
        }, Arg.CHECK);

        cmd.add(cat, "check toggle", "<check>", Sub.Level.ADMIN, "Flips a check on/off", c -> {
            CheckType t = c.check(0);
            boolean now = !plugin.settings().check(t).enabled;
            plugin.configs().setValue("checks." + t.id + ".enabled", now);
            c.ok(t.display + (now ? " enabled." : " disabled."));
        }, Arg.CHECK);

        checkValue(cmd, plugin, "weight", "<check> [0-100]", "VL added per flag is multiplied by this", Arg.NUMBER);
        checkValue(cmd, plugin, "sensitivity", "<check> [0.1-10]", "Tolerance multiplier for one check (lower = stricter)", Arg.NUMBER);
        checkValue(cmd, plugin, "alert", "<check> [true|false]", "Whether this check alerts staff", Arg.BOOL);
        checkValue(cmd, plugin, "cancel", "<check> [true|false]", "Whether this check cancels/sets back cheating actions", Arg.BOOL);
        checkValue(cmd, plugin, "punish", "<check> [none|kick|ban|tempban:<time>|command:<cmd>]", "What happens at the punish VL", Arg.PUNISH);
        checkValue(cmd, plugin, "punishvl", "<check> [vl]", "VL at which the punishment runs (0 = never)", Arg.NUMBER);

        cmd.add(cat, "check set", "<check> <param> <value>", Sub.Level.ADMIN, "Sets any tuning parameter of a check", c -> {
            CheckType t = c.check(0);
            String param = c.req(1, "parameter").toLowerCase(Locale.ROOT);
            String path = "checks." + t.id + "." + param;
            if (!plugin.configs().exists(path)) {
                throw Ctx.error("Unknown parameter '" + param + "' for " + t.display + ". Parameters: " + paramNames(plugin, t));
            }
            String value = c.rest(2, null);
            if (value == null) throw c.usage("missing value");
            String stored = plugin.configs().set(path, value);
            plugin.violations().invalidateAll();
            c.ok(t.display + " " + param + " = " + stored);
        }, Arg.CHECK, PARAM, Arg.TEXT);

        cmd.add(cat, "check get", "<check> <param>", Sub.Level.VIEW, "Shows one tuning parameter of a check", c -> {
            CheckType t = c.check(0);
            String param = c.req(1, "parameter").toLowerCase(Locale.ROOT);
            String path = "checks." + t.id + "." + param;
            if (!plugin.configs().exists(path)) {
                throw Ctx.error("Unknown parameter '" + param + "' for " + t.display + ". Parameters: " + paramNames(plugin, t));
            }
            Common.showValue(c, path);
        }, Arg.CHECK, PARAM);

        cmd.add(cat, "check params", "<check>", Sub.Level.VIEW, "Lists every tuning parameter of a check", c -> {
            CheckType t = c.check(0);
            CheckConfig cc = plugin.settings().check(t);
            c.header(t.display + " parameters");
            if (cc.params().isEmpty()) c.line("This check has no extra parameters.");
            for (Map.Entry<String, Object> e : cc.params().entrySet()) {
                c.kv(e.getKey(), Common.show(e.getValue()));
            }
        }, Arg.CHECK);

        cmd.add(cat, "check reset", "<check>", Sub.Level.ADMIN, "Restores a check's defaults", c -> {
            CheckType t = c.check(0);
            if (!plugin.configs().reset("checks." + t.id)) throw Ctx.error("No defaults found for " + t.display + ".");
            plugin.violations().invalidateAll();
            c.ok(t.display + " reset to defaults.");
        }, Arg.CHECK);

        cmd.add(cat, "check stats", "<check>", Sub.Level.VIEW, "Flags for one check and who is flagging it now", c -> {
            CheckType t = c.check(0);
            c.header(t.display);
            c.kv("Flags since start", plugin.violations().flags(t));
            List<PlayerData> list = new ArrayList<>();
            for (PlayerData d : plugin.players().all()) {
                if (d.vl(t) > 0.0) list.add(d);
            }
            list.sort((a, b) -> Double.compare(b.vl(t), a.vl(t)));
            if (list.isEmpty()) c.line("Nobody online has " + t.display + " violations.");
            for (int i = 0; i < Math.min(10, list.size()); i++) {
                PlayerData d = list.get(i);
                c.line("&f" + d.name + " &7VL &c" + Text.f1(d.vl(t)) + " &7(" + d.flags(t) + " flags)");
            }
        }, Arg.CHECK);

        cmd.add(cat, "category list", "", Sub.Level.VIEW, "Lists check categories", c -> {
            c.header("Categories");
            for (CheckCategory cc : CheckCategory.values()) {
                int on = 0;
                int all = 0;
                for (CheckType t : CheckType.values()) {
                    if (t.category != cc) continue;
                    all++;
                    if (plugin.settings().check(t).enabled) on++;
                }
                c.line(cc.color + cc.id() + " &7" + cc.display + " &8(" + on + "/" + all + " on)");
            }
        });

        cmd.add(cat, "category enable", "<category>", Sub.Level.ADMIN, "Turns every check in a category on", c ->
                setCategory(c, plugin, c.category(0), true), Arg.CATEGORY);

        cmd.add(cat, "category disable", "<category>", Sub.Level.ADMIN, "Turns every check in a category off", c ->
                setCategory(c, plugin, c.category(0), false), Arg.CATEGORY);
    }

    private static void checkValue(McGuardCommand cmd, McGuardPlugin plugin, String key, String usage, String desc, Arg arg) {
        String configKey = key.equals("punishvl") ? "punish-vl" : key;
        cmd.add("checks", "check " + key, usage, Sub.Level.ADMIN, desc, c -> {
            CheckType t = c.check(0);
            String path = "checks." + t.id + "." + configKey;
            String value = c.rest(1, null);
            if (value == null) {
                Common.showValue(c, path);
                return;
            }
            String stored = plugin.configs().set(path, value);
            plugin.violations().invalidateAll();
            c.ok(t.display + " " + configKey + " = " + stored);
        }, Arg.CHECK, arg);
    }

    private static void setCategory(Ctx c, McGuardPlugin plugin, CheckCategory cat, boolean on) {
        int n = 0;
        for (CheckType t : CheckType.values()) {
            if (t.category != cat) continue;
            plugin.configs().setValue("checks." + t.id + ".enabled", on);
            n++;
        }
        c.ok((on ? "Enabled " : "Disabled ") + n + " " + cat.display + " checks.");
    }

    private static String paramNames(McGuardPlugin plugin, CheckType t) {
        List<String> names = new ArrayList<>(Arrays.asList("enabled", "weight", "sensitivity", "alert", "cancel", "punish", "punish-vl"));
        names.addAll(plugin.settings().check(t).params().keySet());
        return String.join(", ", names);
    }

    private static void info(Ctx c, McGuardPlugin plugin, CheckType t) {
        CheckConfig cc = plugin.settings().check(t);
        c.header(t.display + " (" + t.category.display + ")");
        c.raw("&7" + t.description);
        c.kv("Enabled", Text.yesNo(cc.enabled));
        c.kv("Weight", Text.f2(cc.weight));
        c.kv("Sensitivity", Text.f2(cc.sensitivity) + Text.color(" &8(effective " + Text.f2(plugin.settings().sens(t)) + ")"));
        c.kv("Alerts", Text.yesNo(cc.alert));
        c.kv("Cancels", Text.yesNo(cc.cancel));
        c.kv("Punishment", cc.punish + (cc.punishVl > 0 ? " at VL " + Text.f1(cc.punishVl) : " (never)"));
        if (!cc.appliesTo.isEmpty()) {
            List<String> parts = new ArrayList<>();
            for (Map.Entry<String, Boolean> e : cc.appliesTo.entrySet()) parts.add(e.getKey() + "=" + e.getValue());
            c.kv("Applies-to overrides", String.join(", ", parts));
        }
        c.kv("Parameters", cc.params().size() + Text.color(" &8(/mcguard check params " + t.id + ")"));
        c.kv("Flags since start", plugin.violations().flags(t));
    }

    // ================================================================== applies-to

    static String target(String raw) {
        if (raw == null) return null;
        switch (raw.toLowerCase(Locale.ROOT)) {
            case "op":
            case "ops":
            case "operator":
            case "operators":
            case "opped":
                return "ops";
            case "staff":
            case "mods":
            case "moderators":
            case "admins":
                return "staff";
            case "creative":
            case "gmc":
                return "creative";
            case "spectator":
            case "spectators":
            case "spec":
            case "gmsp":
                return "spectator";
            case "adventure":
            case "gma":
                return "adventure";
            case "survival":
            case "gms":
                return "survival";
            case "allow-flight":
            case "allowflight":
            case "flight":
            case "fly":
            case "flying":
            case "canfly":
                return "allow-flight";
            case "bedrock":
            case "geyser":
            case "floodgate":
            case "pe":
                return "bedrock";
            case "bypass-permission":
            case "bypass":
            case "bypassperm":
            case "bypass-perm":
                return "bypass-permission";
            default:
                return null;
        }
    }

    static String describe(String target) {
        switch (target) {
            case "ops":
                return "operators (OP)";
            case "staff":
                return "staff (mcguard.staff)";
            case "creative":
                return "players in creative mode";
            case "spectator":
                return "players in spectator mode";
            case "adventure":
                return "players in adventure mode";
            case "survival":
                return "players in survival mode";
            case "allow-flight":
                return "players allowed to fly";
            case "bedrock":
                return "Bedrock players (Geyser/Floodgate)";
            case "bypass-permission":
                return "players with mcguard.bypass";
            default:
                return target;
        }
    }

    private static final Arg APPLY_VALUE = Arg.of("true|false|default", "true", "false", "default");

    /** Completes "[to] <target> [value] [check]" where "to" is optional. */
    private static final Arg APPLIES_ARG = Arg.contextual("target", (p, s, typed) -> {
        int shift = typed.length > 0 && typed[0].equals("to") ? 1 : 0;
        List<String> out = new ArrayList<>();
        switch (typed.length - shift) {
            case 0:
                out.addAll(Settings.TARGETS);
                out.add("op");
                if (shift == 0) out.add("to");
                break;
            case 1:
                out.add("true");
                out.add("false");
                out.add("default");
                break;
            case 2:
                out.add("all");
                for (CheckType t : CheckType.values()) out.add(t.id);
                break;
            default:
                break;
        }
        return out;
    });

    private static void registerApplies(McGuardCommand cmd, McGuardPlugin plugin) {
        String cat = "applies";

        cmd.add(cat, "applies", "[to] <target> [true|false|default] [check|all]", Sub.Level.ADMIN,
                "Whether checks apply to ops, creative, fliers, Bedrock... e.g. /mcguard applies to op false", c -> {
                    int i = 0;
                    if ("to".equals(c.lower(0))) i++;
                    if (!c.has(i)) {
                        listApplies(c, plugin, null);
                        return;
                    }
                    String target = target(c.arg(i));
                    if (target == null) {
                        throw Ctx.error("Unknown target '" + c.arg(i) + "'. Targets: " + String.join(", ", Settings.TARGETS)
                                + " (or use /mcguard applies player <name> <true|false>)");
                    }
                    CheckType check = c.checkOrAll(i + 2);
                    if (!c.has(i + 1)) {
                        showTarget(c, plugin, target);
                        return;
                    }
                    String rawValue = c.lower(i + 1);
                    Boolean value = isDefault(rawValue) ? null : c.bool(i + 1);
                    String path = check == null ? "applies-to." + target : "checks." + check.id + ".applies-to." + target;
                    if (value == null) {
                        if (check == null) plugin.configs().reset(path);
                        else plugin.configs().setValue(path, null);
                    } else {
                        plugin.configs().setValue(path, value);
                    }
                    plugin.violations().invalidateAll();
                    String who = describe(target);
                    String what = check == null ? "McGuard checks" : check.display;
                    if (value == null) {
                        c.ok(what + " use the default for " + who + " again ("
                                + (effective(plugin, target, check) ? "applies" : "exempt") + ").");
                    } else if (value) {
                        c.ok(what + " now apply to " + who + ".");
                    } else {
                        c.ok(what + " no longer apply to " + who + " - they are exempt.");
                    }
                }, APPLIES_ARG, APPLIES_ARG, APPLIES_ARG, APPLIES_ARG);

        cmd.add(cat, "applies list", "[check]", Sub.Level.VIEW, "Shows which groups checks apply to", c ->
                listApplies(c, plugin, c.has(0) ? c.check(0) : null), Arg.CHECK);

        cmd.add(cat, "applies player", "<player> [true|false|default]", Sub.Level.ADMIN,
                "Forces checks on or off for one player regardless of groups", c -> {
                    String name = c.req(0, "player").toLowerCase(Locale.ROOT);
                    String path = "applies-to.players." + name;
                    if (!c.has(1)) {
                        Boolean v = plugin.settings().appliesPlayers.get(name);
                        c.kv(name, v == null ? "follows the groups" : v ? "always checked" : "never checked");
                        return;
                    }
                    if (isDefault(c.lower(1))) {
                        plugin.configs().setValue(path, null);
                        c.ok(name + " follows the group rules again.");
                    } else {
                        boolean v = c.bool(1);
                        plugin.configs().setValue(path, v);
                        c.ok(v ? "McGuard will always check " + name + "." : name + " is exempt from every check.");
                    }
                    plugin.violations().invalidateAll();
                }, Arg.OFFLINE, APPLY_VALUE);

        cmd.add(cat, "applies players", "", Sub.Level.VIEW, "Lists per-player applies-to overrides", c -> {
            Map<String, Boolean> map = plugin.settings().appliesPlayers;
            c.header("Per-player overrides (" + map.size() + ")");
            if (map.isEmpty()) c.line("None.");
            for (Map.Entry<String, Boolean> e : map.entrySet()) {
                c.line("&f" + e.getKey() + " &7" + (e.getValue() ? "&aalways checked" : "&cexempt"));
            }
        });

        cmd.add(cat, "applies reset", "[check]", Sub.Level.ADMIN, "Restores default applies-to rules (global or one check)", c -> {
            if (c.has(0)) {
                CheckType t = c.check(0);
                plugin.configs().setValue("checks." + t.id + ".applies-to", null);
                c.ok(t.display + " follows the global applies-to rules again.");
            } else {
                for (String target : Settings.TARGETS) plugin.configs().reset("applies-to." + target);
                c.ok("Global applies-to rules reset to defaults.");
            }
            plugin.violations().invalidateAll();
        }, Arg.CHECK);

        cmd.add(cat, "applies test", "<player> [check]", Sub.Level.VIEW, "Explains whether McGuard checks a player right now", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            plugin.violations().invalidate(d);
            List<String> groups = new ArrayList<>();
            if (p.isOp()) groups.add("ops");
            if (p.hasPermission("mcguard.staff")) groups.add("staff");
            GameMode gm = p.getGameMode();
            groups.add(gm.name().toLowerCase(Locale.ROOT));
            if (p.getAllowFlight()) groups.add("allow-flight");
            if (d.bedrock) groups.add("bedrock");
            if (p.hasPermission("mcguard.bypass")) groups.add("bypass-permission");
            c.header("Applies-to for " + p.getName());
            c.kv("Groups", String.join(", ", groups));
            Boolean forced = plugin.settings().appliesPlayers.get(p.getName().toLowerCase(Locale.ROOT));
            if (forced != null) c.kv("Player override", forced ? "always checked" : "never checked");
            if (c.has(1)) {
                CheckType t = c.check(1);
                c.kv(t.display, plugin.violations().applies(p, d, t) ? Text.color("&achecked") : Text.color("&cexempt"));
                return;
            }
            int on = 0;
            List<String> exempt = new ArrayList<>();
            for (CheckType t : CheckType.values()) {
                if (plugin.violations().applies(p, d, t)) on++;
                else exempt.add(t.id);
            }
            c.kv("Checked by", on + "/" + CheckType.values().length + " checks");
            if (!exempt.isEmpty()) c.kv("Exempt from", String.join(", ", exempt));
        }, Arg.PLAYER, Arg.CHECK);
    }

    private static boolean isDefault(String raw) {
        return raw != null && (raw.equals("default") || raw.equals("reset") || raw.equals("inherit") || raw.equals("unset"));
    }

    private static boolean effective(McGuardPlugin plugin, String target, CheckType check) {
        Settings s = plugin.settings();
        if (check != null) {
            Boolean local = s.check(check).appliesTo.get(target);
            if (local != null) return local;
        }
        return s.appliesTo.getOrDefault(target, Settings.defaultApplies(target));
    }

    private static void showTarget(Ctx c, McGuardPlugin plugin, String target) {
        Settings s = plugin.settings();
        boolean global = s.appliesTo.getOrDefault(target, Settings.defaultApplies(target));
        c.kv("Checks apply to " + describe(target), Text.yesNo(global));
        List<String> overrides = new ArrayList<>();
        for (CheckType t : CheckType.values()) {
            Boolean local = s.check(t).appliesTo.get(target);
            if (local != null) overrides.add(t.id + "=" + local);
        }
        if (!overrides.isEmpty()) c.kv("Per-check overrides", String.join(", ", overrides));
        c.raw("&7Change: &f/mcguard applies to " + target + " <true|false|default> [check]");
    }

    private static void listApplies(Ctx c, McGuardPlugin plugin, CheckType check) {
        Settings s = plugin.settings();
        c.header(check == null ? "Checks apply to..." : check.display + " applies to...");
        for (String target : Settings.TARGETS) {
            boolean global = s.appliesTo.getOrDefault(target, Settings.defaultApplies(target));
            String line = " &f" + Text.fit(target, 18) + (global ? "&ayes" : "&cno ");
            if (check != null) {
                Boolean local = s.check(check).appliesTo.get(target);
                if (local != null) line += " &8-> &f" + check.id + ": " + (local ? "&ayes" : "&cno");
            }
            c.raw(line + " &8" + describe(target));
        }
        c.raw("&7Example: &f/mcguard applies to op false &7(typos like 'flase' work)");
    }

    // ================================================================== flood limits

    private static void registerFlood(McGuardCommand cmd, McGuardPlugin plugin) {
        String cat = "checks";

        cmd.add(cat, "flood limits", "", Sub.Level.VIEW, "Per-second packet/event limits of the flood guard", c -> {
            c.header("Flood limits (per second)");
            StringBuilder b = new StringBuilder();
            for (FloodType f : FloodType.values()) {
                if (b.length() > 0) b.append("&8, ");
                int limit = plugin.flood().limit(f);
                b.append("&7").append(f.id()).append(" &f").append(limit <= 0 ? "off" : Integer.toString(limit));
            }
            c.raw(b.toString());
        });

        cmd.add(cat, "flood limit", "<type> [limit|0=off]", Sub.Level.ADMIN, "Sets one flood limit", c -> {
            String type = c.req(0, "type").toLowerCase(Locale.ROOT);
            FloodType f = null;
            for (FloodType ft : FloodType.values()) {
                if (ft.id().equals(type)) f = ft;
            }
            if (f == null) throw Ctx.error("Unknown type. Types: " + floodTypes());
            String path = "checks.flood.limits." + f.id();
            if (!c.has(1)) {
                c.kv(f.id(), plugin.flood().limit(f) + "/s");
                return;
            }
            int value = c.integer(1, 0, 100_000);
            plugin.configs().setValue(path, value);
            c.ok(f.id() + " limit set to " + (value == 0 ? "off" : value + "/s") + ".");
        }, Arg.FLOOD, Arg.NUMBER);

        cmd.add(cat, "flood rate", "<player>", Sub.Level.VIEW, "Live packet/event rates of a player", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            c.header("Event rates for " + p.getName());
            boolean any = false;
            for (FloodType f : FloodType.values()) {
                long rate = plugin.flood().rate(d, f);
                if (rate <= 0) continue;
                any = true;
                int limit = plugin.flood().limit(f);
                c.line(Text.fit(f.id(), 10) + " &f" + rate + "/s &8(limit " + (limit <= 0 ? "off" : limit) + ")");
            }
            if (!any) c.line("Idle.");
        }, Arg.PLAYER);
    }

    private static String floodTypes() {
        List<String> out = new ArrayList<>();
        for (FloodType f : FloodType.values()) out.add(f.id());
        return String.join(", ", out);
    }

}
