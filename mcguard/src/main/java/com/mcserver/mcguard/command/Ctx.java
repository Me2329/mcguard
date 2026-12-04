package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.CheckCategory;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.config.ConfigManager;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.platform.TaskHandle;
import com.mcserver.mcguard.util.Durations;
import com.mcserver.mcguard.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/** Arguments and helpers for one command invocation. Errors are thrown as {@link CommandError}. */
public final class Ctx {

    public final McGuardPlugin plugin;
    public final CommandSender sender;
    public final Sub sub;
    private final String[] args;

    Ctx(McGuardPlugin plugin, CommandSender sender, Sub sub, String[] args) {
        this.plugin = plugin;
        this.sender = sender;
        this.sub = sub;
        this.args = args;
    }

    // ------------------------------------------------------------------ raw access

    public int size() {
        return args.length;
    }

    public boolean has(int i) {
        return i < args.length && !args[i].isEmpty();
    }

    /** @return the argument, or null when it is missing */
    public String arg(int i) {
        return has(i) ? args[i] : null;
    }

    public String lower(int i) {
        return has(i) ? args[i].toLowerCase(Locale.ROOT) : null;
    }

    public String req(int i, String what) {
        if (!has(i)) throw usage("missing " + what);
        return args[i];
    }

    /** Everything from {@code from} on, joined by spaces; {@code def} when empty. */
    public String rest(int from, String def) {
        if (from >= args.length) return def;
        StringBuilder b = new StringBuilder();
        for (int i = from; i < args.length; i++) {
            if (b.length() > 0) b.append(' ');
            b.append(args[i]);
        }
        String s = b.toString().trim();
        return s.isEmpty() ? def : s;
    }

    public CommandError usage(String problem) {
        return new CommandError((problem == null ? "" : capital(problem) + ". ") + "Usage: " + sub.line());
    }

    public static CommandError error(String message) {
        return new CommandError(message);
    }

    private static String capital(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    // ------------------------------------------------------------------ typed access

    /** An online player by exact name, then by unique name prefix. */
    public Player player(int i) {
        String name = req(i, "player name");
        Player p = Bukkit.getPlayerExact(name);
        if (p != null) return p;
        Player match = null;
        String lower = name.toLowerCase(Locale.ROOT);
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.getName().toLowerCase(Locale.ROOT).startsWith(lower)) {
                if (match != null) throw error("'" + name + "' matches more than one player.");
                match = online;
            }
        }
        if (match == null) throw error(name + " is not online.");
        return match;
    }

    /** The sender when it is a player; otherwise the player named at {@code i}. */
    public Player selfOr(int i) {
        if (has(i)) return player(i);
        if (sender instanceof Player) return (Player) sender;
        throw usage("console must name a player");
    }

    public Player self() {
        if (sender instanceof Player) return (Player) sender;
        throw error("Only players can use this command.");
    }

    public PlayerData data(Player p) {
        PlayerData d = plugin.players().get(p.getUniqueId());
        if (d == null) throw error(p.getName() + " is not tracked yet - try again in a moment.");
        return d;
    }

    public CheckType check(int i) {
        String raw = req(i, "check");
        CheckType t = CheckType.byId(raw);
        if (t == null) throw error("Unknown check '" + raw + "'. Checks: " + checkList());
        return t;
    }

    /** @return the check, or null for "all"/"*"/missing */
    public CheckType checkOrAll(int i) {
        if (!has(i)) return null;
        String raw = args[i].toLowerCase(Locale.ROOT);
        if (raw.equals("all") || raw.equals("*") || raw.equals("global")) return null;
        return check(i);
    }

    public CheckCategory category(int i) {
        String raw = req(i, "category");
        CheckCategory c = CheckCategory.byId(raw);
        if (c == null) {
            List<String> ids = new ArrayList<>();
            for (CheckCategory cc : CheckCategory.values()) ids.add(cc.id());
            throw error("Unknown category '" + raw + "'. Categories: " + String.join(", ", ids));
        }
        return c;
    }

    static String checkList() {
        List<String> ids = new ArrayList<>();
        for (CheckType t : CheckType.values()) ids.add(t.id);
        return String.join(", ", ids);
    }

    /** Typo-tolerant boolean ("flase", "ture", "off", "no", "disable" ...). */
    public boolean bool(int i) {
        String raw = req(i, "true/false");
        Boolean b = ConfigManager.parseBool(raw);
        if (b == null) throw error("'" + raw + "' is not true or false.");
        return b;
    }

    /** @return null when the argument is missing */
    public Boolean optBool(int i) {
        return has(i) ? bool(i) : null;
    }

    public boolean isBool(int i) {
        return has(i) && ConfigManager.parseBool(args[i]) != null;
    }

    /** @return ms, or {@link Durations#PERMANENT} */
    public long duration(int i) {
        String raw = req(i, "duration");
        Long v = Durations.parse(raw);
        if (v == null) throw error("'" + raw + "' is not a duration. Examples: 30s, 10m, 2h, 7d, perm.");
        return v;
    }

    public boolean isDuration(int i) {
        return has(i) && Durations.parse(args[i]) != null;
    }

    public double number(int i, double min, double max) {
        String raw = req(i, "number");
        double v;
        try {
            v = Double.parseDouble(raw.replace(',', '.'));
        } catch (NumberFormatException e) {
            throw error("'" + raw + "' is not a number.");
        }
        if (!Double.isFinite(v) || v < min || v > max) {
            throw error("Value must be between " + trim(min) + " and " + trim(max) + ".");
        }
        return v;
    }

    public int integer(int i, int min, int max) {
        String raw = req(i, "whole number");
        long v;
        try {
            v = Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw error("'" + raw + "' is not a whole number.");
        }
        if (v < min || v > max) throw error("Value must be between " + min + " and " + max + ".");
        return (int) v;
    }

    public int page(int i) {
        if (!has(i)) return 1;
        try {
            return Math.max(1, Integer.parseInt(args[i].trim()));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private static String trim(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : Double.toString(v);
    }

    public String by() {
        return sender instanceof Player ? sender.getName() : "Console";
    }

    // ------------------------------------------------------------------ output

    public void ok(String message) {
        Msg.ok(sender, message);
    }

    public void send(String message) {
        Msg.send(sender, message);
    }

    public void raw(String message) {
        Msg.raw(sender, message);
    }

    public void fail(String message) {
        Msg.error(sender, message);
    }

    public void header(String title) {
        Msg.header(sender, title);
    }

    /** Key/value line; the value is printed verbatim (never colour-translated). */
    public void kv(String key, Object value) {
        Msg.kv(sender, key, value);
    }

    public void line(String text) {
        Msg.line(sender, text);
    }

    // ------------------------------------------------------------------ threads

    /** Runs on the thread that owns {@code target} (Folia) or the main thread. */
    public void onTarget(Player target, Runnable task) {
        handOff(r -> plugin.scheduler().entity(target, r), task);
    }

    /** Runs blocking work (disk lookups) off the server thread. */
    public void async(Runnable task) {
        handOff(plugin.scheduler()::async, task);
    }

    /**
     * Schedules {@code task} and reports errors back to the sender. The plugin
     * counts the task as pending until it has run, or at once if the scheduler
     * refused it (plugin disabled, entity already removed on Folia).
     */
    private void handOff(Function<Runnable, TaskHandle> schedule, Runnable task) {
        AtomicBoolean finished = new AtomicBoolean();
        Runnable done = () -> {
            if (finished.compareAndSet(false, true)) plugin.taskFinished();
        };
        plugin.taskStarted();
        TaskHandle handle;
        try {
            handle = schedule.apply(() -> {
                try {
                    task.run();
                } catch (CommandError e) {
                    fail(e.getMessage());
                } catch (Throwable t) {
                    fail("That failed: " + t.getClass().getSimpleName());
                    plugin.error("command " + sub.path, t);
                } finally {
                    done.run();
                }
            });
        } catch (RuntimeException e) {
            done.run();
            throw e;
        }
        if (handle == null || handle == TaskHandle.NONE) done.run();
    }
}
