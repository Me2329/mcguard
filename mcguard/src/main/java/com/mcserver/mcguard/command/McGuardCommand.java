package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.platform.Compat;
import com.mcserver.mcguard.util.Msg;
import com.mcserver.mcguard.util.Text;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * /mcguard (aliases /mcg, /anticheat). Subcommands are registered by the
 * *Commands modules; this class dispatches them, checks permissions, prints
 * help and completes arguments.
 */
public final class McGuardCommand implements TabExecutor {

    static final int PER_PAGE = 9;

    private final McGuardPlugin plugin;
    private final List<Sub> subs = new ArrayList<>();
    private final Map<String, String> categories = new LinkedHashMap<>();
    private final Map<String, String> aliases = new HashMap<>();

    public McGuardCommand(McGuardPlugin plugin) {
        this.plugin = plugin;
        category("general", "General");
        category("checks", "Checks");
        category("applies", "Who checks apply to");
        category("players", "Players & violations");
        category("staff", "Staff alerts & watching");
        category("roles", "Staff roles & chat tags");
        category("punish", "Punishments");
        category("moderation", "Freeze & mute");
        category("client", "Client & hack-mod scanner");
        category("vision", "X-ray, baits & ESP");
        category("network", "Anti-bot, DDoS & firewall");
        category("tuning", "Server-wide tuning");
        category("config", "Config, profiles & presets");
        category("storage", "Webhook, logs & storage");

        alias("?", "help");
        alias("h", "help");
        alias("commands", "help");
        alias("ver", "version");
        alias("v", "version");
        alias("rl", "reload");
        alias("appliesto", "applies");
        alias("applies-to", "applies");
        alias("apply", "applies");
        alias("exemptions-for", "exemptions");
        alias("chk", "check");
        alias("c", "check");
        alias("info", "player");
        alias("p", "player");
        alias("profile-of", "player");
        alias("a", "alerts");
        alias("notify", "alerts");
        alias("fw", "firewall");
        alias("sig", "signatures");
        alias("sigs", "signatures");
        alias("signature", "signatures");
        alias("cfg", "config");
        alias("wh", "webhook");
        alias("tp", "teleport");
        alias("ddos", "attack");
        alias("antibot", "attack");
        alias("bots", "attack");
        alias("mods", "client");
        alias("hacks", "client");
        alias("ores", "xray");
        alias("baits", "bait");
        alias("tempmute", "mute");
        alias("ss", "freeze");
        alias("presets", "preset");

        GeneralCommands.register(this, plugin);
        CheckCommands.register(this, plugin);
        PlayerCommands.register(this, plugin);
        StaffCommands.register(this, plugin);
        RoleCommands.register(this, plugin);
        PunishCommands.register(this, plugin);
        ClientCommands.register(this, plugin);
        VisionCommands.register(this, plugin);
        NetworkCommands.register(this, plugin);
        ConfigCommands.register(this, plugin);
    }

    // ------------------------------------------------------------------ registry

    private void category(String id, String title) {
        categories.put(id, title);
    }

    private void alias(String alias, String target) {
        aliases.put(alias, target);
    }

    public Sub add(String category, String path, String usage, Sub.Level level, String description,
                   Sub.Handler handler, Arg... args) {
        if (!categories.containsKey(category)) throw new IllegalArgumentException("Unknown category " + category);
        for (Sub s : subs) {
            if (s.path.equals(path.toLowerCase(Locale.ROOT))) throw new IllegalArgumentException("Duplicate command " + path);
        }
        Sub s = new Sub(category, path, usage, level, description, handler, args);
        subs.add(s);
        return s;
    }

    public List<Sub> subs() {
        return Collections.unmodifiableList(subs);
    }

    Map<String, String> categories() {
        return categories;
    }

    public int count() {
        return subs.size();
    }

    // ------------------------------------------------------------------ permissions

    public static boolean allowed(CommandSender s, Sub sub) {
        if (s.isPermissionSet(sub.permission)) return s.hasPermission(sub.permission);
        if (s.hasPermission("mcguard.admin")) return true;
        return sub.level == Sub.Level.VIEW && s.hasPermission("mcguard.staff");
    }

    private static boolean anyAccess(CommandSender s) {
        return s.hasPermission("mcguard.use") || s.hasPermission("mcguard.staff") || s.hasPermission("mcguard.admin");
    }

    // ------------------------------------------------------------------ dispatch

    private String[] normalize(String[] args) {
        String[] out = new String[args.length];
        for (int i = 0; i < args.length; i++) out[i] = args[i].toLowerCase(Locale.ROOT);
        if (out.length > 0) {
            String a = aliases.get(out[0]);
            if (a != null && !hasRoot(out[0])) out[0] = a;
        }
        return out;
    }

    private boolean hasRoot(String token) {
        for (Sub s : subs) {
            if (s.tokens[0].equals(token)) return true;
        }
        return false;
    }

    /** Longest registered path that prefixes the arguments. */
    Sub match(String[] norm) {
        Sub best = null;
        for (Sub s : subs) {
            if (s.tokens.length > norm.length) continue;
            boolean ok = true;
            for (int i = 0; i < s.tokens.length; i++) {
                if (!s.tokens[i].equals(norm[i])) {
                    ok = false;
                    break;
                }
            }
            if (ok && (best == null || s.tokens.length > best.tokens.length)) best = s;
        }
        return best;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!anyAccess(sender)) {
            Msg.error(sender, "You do not have permission to use McGuard commands.");
            return true;
        }
        if (args.length == 0) {
            Sub status = match(new String[]{"status"});
            if (status != null && allowed(sender, status)) {
                run(sender, status, new String[0]);
            }
            Msg.raw(sender, "&7Type &f/" + label + " help &7for all &f" + subs.size() + " &7commands.");
            return true;
        }
        String[] norm = normalize(args);
        Sub sub = match(norm);
        // "/mcguard firewall" or "/mcguard network botpattern": a group without a leaf -> list the group
        int depth = sub == null ? 0 : sub.tokens.length;
        if (norm.length > depth && groupHelp(sender, Arrays.copyOfRange(norm, 0, depth + 1))) return true;
        if (sub == null) {
            String guess = closest(norm[0]);
            Msg.error(sender, "Unknown command '" + Text.sanitize(args[0], 32) + "'."
                    + (guess != null ? " Did you mean /" + label + " " + guess + "?" : "") + " Try /" + label + " help.");
            return true;
        }
        if (!allowed(sender, sub)) {
            Msg.error(sender, "You do not have permission for /" + label + " " + sub.path + " (" + sub.permission + ").");
            return true;
        }
        if (sub.playerOnly && !(sender instanceof Player)) {
            Msg.error(sender, "Only players can use /" + label + " " + sub.path + ".");
            return true;
        }
        run(sender, sub, Arrays.copyOfRange(args, sub.tokens.length, args.length));
        return true;
    }

    /** Lists the subcommands under a group prefix when no command sits exactly at it. */
    private boolean groupHelp(CommandSender sender, String[] prefix) {
        List<Sub> group = new ArrayList<>();
        for (Sub s : subs) {
            if (s.tokens.length <= prefix.length) continue;
            boolean ok = true;
            for (int i = 0; i < prefix.length; i++) {
                if (!s.tokens[i].equals(prefix[i])) {
                    ok = false;
                    break;
                }
            }
            if (ok && allowed(sender, s)) group.add(s);
        }
        if (group.isEmpty()) return false;
        // only when the typed words stop at the group (nothing after it that a leaf could take)
        for (Sub s : subs) {
            if (s.tokens.length == prefix.length && Arrays.equals(s.tokens, prefix)) return false;
        }
        Msg.header(sender, "/mcguard " + String.join(" ", prefix) + " ...");
        for (Sub s : group) {
            Compat.clickable(sender, Text.color("&b" + s.line() + " &8- &7" + s.description), Text.color("&7" + s.permission), null);
        }
        return true;
    }

    private void run(CommandSender sender, Sub sub, String[] rest) {
        Ctx c = new Ctx(plugin, sender, sub, rest);
        try {
            sub.handler.run(c);
        } catch (CommandError e) {
            Msg.error(sender, e.getMessage());
        } catch (IllegalArgumentException e) {
            Msg.error(sender, e.getMessage() == null ? "Invalid value." : e.getMessage());
        } catch (Throwable t) {
            Msg.error(sender, "That command failed (" + t.getClass().getSimpleName() + "). Details are in the console.");
            plugin.error("command " + sub.path, t);
        }
    }

    private String closest(String token) {
        String best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (Sub s : subs) {
            int dist = distance(token, s.tokens[0]);
            if (dist < bestDistance) {
                bestDistance = dist;
                best = s.tokens[0];
            }
        }
        return bestDistance <= Math.max(2, token.length() / 3) ? best : null;
    }

    private static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }

    // ------------------------------------------------------------------ completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 0 || !anyAccess(sender)) return Collections.emptyList();
        String[] norm = normalize(args);
        int last = args.length - 1;
        String prefix = norm[last];
        TreeSet<String> out = new TreeSet<>();
        Sub deepest = null;
        for (Sub s : subs) {
            if (!allowed(sender, s)) continue;
            boolean prefixOk = true;
            int fixed = Math.min(last, s.tokens.length);
            for (int i = 0; i < fixed; i++) {
                if (!s.tokens[i].equals(norm[i])) {
                    prefixOk = false;
                    break;
                }
            }
            if (!prefixOk) continue;
            if (s.tokens.length > last) {
                out.add(s.tokens[last]);
            } else if (deepest == null || s.tokens.length > deepest.tokens.length) {
                deepest = s;
            }
        }
        if (deepest != null) {
            int index = last - deepest.tokens.length;
            Arg arg = index < deepest.args.length ? deepest.args[index] : null;
            if (arg != null) {
                String[] typed = Arrays.copyOfRange(norm, deepest.tokens.length, last);
                out.addAll(arg.values(plugin, sender, typed));
            }
        }
        List<String> result = new ArrayList<>();
        for (String s : out) {
            if (s.toLowerCase(Locale.ROOT).startsWith(prefix)) result.add(s);
            if (result.size() >= 300) break;
        }
        return result;
    }

    // ------------------------------------------------------------------ help

    void help(Ctx c) {
        CommandSender s = c.sender;
        String first = c.lower(0);
        List<Sub> visible = new ArrayList<>();
        for (Sub sub : subs) {
            if (allowed(s, sub)) visible.add(sub);
        }
        if (first != null && categories.containsKey(first)) {
            List<Sub> list = new ArrayList<>();
            for (Sub sub : visible) {
                if (sub.category.equals(first)) list.add(sub);
            }
            page(c, categories.get(first), list, c.page(1), "/mcguard help " + first + " ");
            return;
        }
        if (first != null && !first.matches("\\d+")) {
            List<Sub> matches = new ArrayList<>();
            String query = c.rest(0, "").toLowerCase(Locale.ROOT);
            String[] q = normalize(query.split(" "));
            String normalized = String.join(" ", q);
            for (Sub sub : visible) {
                if (sub.path.startsWith(normalized) || sub.path.contains(query) || sub.description.toLowerCase(Locale.ROOT).contains(query)) {
                    matches.add(sub);
                }
            }
            if (matches.isEmpty()) throw Ctx.error("No command matches '" + Text.sanitize(query, 40) + "'.");
            page(c, "Commands matching '" + Text.sanitize(query, 24) + "'", matches, 1, null);
            return;
        }
        int page = c.page(0);
        if (page == 1) {
            c.header("McGuard " + plugin.getDescription().getVersion() + " - " + visible.size() + " commands");
            for (Map.Entry<String, String> e : categories.entrySet()) {
                int n = 0;
                for (Sub sub : visible) {
                    if (sub.category.equals(e.getKey())) n++;
                }
                if (n == 0) continue;
                Compat.clickable(s, Text.color(" &b" + e.getKey() + " &8(" + n + ") &7" + e.getValue()),
                        Text.color("&7Click to list " + e.getValue()), "/mcguard help " + e.getKey());
            }
            c.raw("&7Help for one command: &f/mcguard help <words>&7, e.g. &f/mcguard help applies");
            c.raw("&7Booleans accept typos: &ftrue/false/on/off/yes/no/flase/ture");
            return;
        }
        page(c, "All commands", visible, page - 1, "/mcguard help ");
    }

    private void page(Ctx c, String title, List<Sub> list, int page, String nextCommand) {
        int pages = Math.max(1, (list.size() + PER_PAGE - 1) / PER_PAGE);
        int p = Math.min(Math.max(1, page), pages);
        c.header(title + " (" + p + "/" + pages + ")");
        for (int i = (p - 1) * PER_PAGE; i < Math.min(list.size(), p * PER_PAGE); i++) {
            Sub sub = list.get(i);
            Compat.clickable(c.sender, Text.color("&b" + sub.line() + " &8- &7" + sub.description),
                    Text.color("&7Permission: &f" + sub.permission + (sub.level == Sub.Level.VIEW ? " &8(or mcguard.staff)" : "")),
                    null);
        }
        if (nextCommand != null && p < pages) {
            int next = nextCommand.equals("/mcguard help ") ? p + 2 : p + 1;
            Compat.clickable(c.sender, Text.color("&7Next page: &f" + nextCommand + next), Text.color("&7Click for the next page"),
                    nextCommand + next);
        }
    }

    /** Values for a completion source, filtered by what the sender typed (used by modules for dynamic hints). */
    static List<String> filter(Collection<String> values, String prefix) {
        List<String> out = new ArrayList<>();
        String p = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        for (String v : values) {
            if (v.toLowerCase(Locale.ROOT).startsWith(p)) out.add(v);
        }
        return out;
    }
}
