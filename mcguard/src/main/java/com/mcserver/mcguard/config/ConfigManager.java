package com.mcserver.mcguard.config;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.util.Durations;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Owns config.yml: loading, 1.0 migration, typed get/set by path (used by
 * {@code /mcguard set|get|check set|applies ...}), backups and profiles.
 * Every mutation rebuilds the {@link Settings} snapshot and saves the file
 * asynchronously with comments preserved.
 */
public final class ConfigManager {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.-]{1,48}");

    private final McGuardPlugin plugin;
    private final File file;
    private YamlConfiguration config = new YamlConfiguration();
    private YamlConfiguration defaults = new YamlConfiguration();
    private volatile Settings settings;
    private final List<String> warnings = new ArrayList<>();

    public ConfigManager(McGuardPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "config.yml");
    }

    // ------------------------------------------------------------------ loading

    public synchronized void load() {
        warnings.clear();
        defaults = loadResource("config.yml");
        if (!file.exists()) {
            plugin.getDataFolder().mkdirs();
            plugin.saveResource("config.yml", false);
        }
        YamlConfiguration loaded = new YamlConfiguration();
        try {
            loaded.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            warnings.add("config.yml could not be parsed (" + e.getMessage() + "); a copy was saved as config-broken.yml and defaults are used.");
            try {
                Files.copy(file.toPath(), new File(plugin.getDataFolder(), "config-broken.yml").toPath(),
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
                // nothing else we can do
            }
            loaded = loadResource("config.yml");
        }
        boolean dirty = false;
        if (!loaded.contains("config-version") && loaded.isConfigurationSection("general")) {
            loaded = migrateFrom1(loaded);
            dirty = true;
        }
        dirty |= mergeDefaults(loaded);
        config = loaded;
        settings = new Settings(config);
        if (dirty) save();
    }

    private YamlConfiguration loadResource(String name) {
        YamlConfiguration y = new YamlConfiguration();
        try (InputStream in = plugin.getResource(name)) {
            if (in == null) return y;
            try (Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                y.load(r);
            }
        } catch (IOException | InvalidConfigurationException e) {
            warnings.add("Bundled " + name + " is unreadable: " + e.getMessage());
        }
        return y;
    }

    private boolean mergeDefaults(YamlConfiguration target) {
        boolean changed = false;
        for (String key : defaults.getKeys(true)) {
            if (target.contains(key, true)) continue;
            if (defaults.isConfigurationSection(key)) {
                target.createSection(key);
            } else {
                target.set(key, defaults.get(key));
            }
            changed = true;
        }
        return changed;
    }

    /** 1.0 used camelCase sections; 2.0 starts from the new defaults and carries the old values over. */
    private YamlConfiguration migrateFrom1(YamlConfiguration old) {
        try {
            Files.copy(file.toPath(), new File(plugin.getDataFolder(), "config-1.0.yml").toPath(),
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            warnings.add("Could not back up the 1.0 config: " + e.getMessage());
        }
        YamlConfiguration fresh = loadResource("config.yml");
        Map<String, String> map = new LinkedHashMap<>();
        map.put("general.enabled", "enabled");
        map.put("general.logToFile", "logging.file");
        map.put("general.notifyStaff", "alerts.enabled");
        map.put("general.joinGraceMs", "grace.join-ms");
        map.put("general.teleportGraceMs", "grace.teleport-ms");
        map.put("violations.decayPerSecond", "violations.decay-per-second");
        map.put("violations.warnThreshold", "alerts.min-vl");
        map.put("violations.kickThreshold", "punishments.total-vl-kick");
        map.put("violations.banThreshold", "punishments.total-vl-ban");
        map.put("violations.banEnabled", "punishments.autoban");
        map.put("movement.speedEnabled", "checks.speed.enabled");
        map.put("movement.minViolationStreak", "checks.speed.buffer");
        map.put("movement.flightEnabled", "checks.flight.enabled");
        map.put("movement.noFallEnabled", "checks.nofall.enabled");
        map.put("movement.invalidMoveEnabled", "checks.invalidmove.enabled");
        map.put("combat.reachEnabled", "checks.reach.enabled");
        map.put("combat.autoClickerEnabled", "checks.autoclicker.enabled");
        map.put("combat.maxCps", "checks.autoclicker.max-cps");
        map.put("combat.minDeviationMs", "checks.autoclicker.min-deviation-ms");
        map.put("combat.killAuraEnabled", "checks.killaura.enabled");
        map.put("combat.maxHitAngle", "checks.killaura.max-angle");
        map.put("combat.noSlowEnabled", "checks.noslow.enabled");
        map.put("placement.fastPlaceEnabled", "checks.fastplace.enabled");
        map.put("placement.maxPlacePerSecond", "checks.fastplace.max-per-second");
        map.put("latency.timerEnabled", "checks.timer.enabled");
        map.put("latency.lagCompensation", "lag-compensation.enabled");
        map.put("latency.pingThresholdMs", "lag-compensation.ping-threshold-ms");
        map.put("world.fastBreakEnabled", "checks.fastbreak.enabled");
        map.put("world.nukerEnabled", "checks.nuker.enabled");
        map.put("world.maxBlocksPerSecond", "checks.nuker.max-instant-per-second");
        map.put("world.xrayEnabled", "checks.xray.enabled");
        map.put("world.minOreSample", "checks.xray.min-ores");
        map.put("world.maxOreRatio", "checks.xray.max-ratio");
        map.put("world.sampleWindow", "checks.xray.window-blocks");
        int moved = 0;
        for (Map.Entry<String, String> e : map.entrySet()) {
            if (old.contains(e.getKey())) {
                fresh.set(e.getValue(), old.get(e.getKey()));
                moved++;
            }
        }
        // inverted meanings
        if (old.contains("general.exemptCreative")) {
            boolean exempt = old.getBoolean("general.exemptCreative");
            fresh.set("applies-to.creative", !exempt);
            fresh.set("applies-to.spectator", !exempt);
            moved++;
        }
        if (old.contains("general.exemptOps")) {
            fresh.set("applies-to.ops", !old.getBoolean("general.exemptOps"));
            moved++;
        }
        if (old.contains("movement.maxAirTicks")) {
            // hovering is re-checked every 10 ticks; the old limit was in ticks
            fresh.set("checks.flight.hover-checks", Math.max(2, Math.min(20, (old.getInt("movement.maxAirTicks") + 9) / 10)));
            moved++;
        }
        if (old.contains("movement.maxDeltaPerTick")) {
            fresh.set("checks.invalidmove.max-delta", Math.max(10.0, old.getDouble("movement.maxDeltaPerTick") * 5.0));
            moved++;
        }
        if (old.contains("combat.maxSurvivalReach")) {
            fresh.set("checks.reach.margin", Math.max(0.1, old.getDouble("combat.maxSurvivalReach") - 3.0 - 0.6));
            moved++;
        }
        if (old.contains("movement.tolerance")) {
            fresh.set("checks.speed.slack", Math.max(0.05, Math.min(0.6, old.getDouble("movement.tolerance") - 1.0)));
            moved++;
        }
        warnings.add("Migrated a McGuard 1.0 config.yml (" + moved + " values carried over, original saved as config-1.0.yml).");
        return fresh;
    }

    // ------------------------------------------------------------------ access

    public Settings settings() {
        return settings;
    }

    public synchronized List<String> warnings() {
        return new ArrayList<>(warnings);
    }

    public synchronized Object get(String path) {
        return config.get(path);
    }

    public synchronized Object getDefault(String path) {
        return defaults.get(path);
    }

    public synchronized boolean isSection(String path) {
        return config.isConfigurationSection(path);
    }

    public synchronized boolean exists(String path) {
        return config.contains(path) || defaults.contains(path);
    }

    /** Every leaf path, for tab completion and {@code /mcguard get}. */
    public synchronized List<String> leafPaths() {
        List<String> out = new ArrayList<>();
        for (String k : config.getKeys(true)) {
            if (!config.isConfigurationSection(k)) out.add(k);
        }
        Collections.sort(out);
        return out;
    }

    public synchronized List<String> children(String section) {
        ConfigurationSection s = config.getConfigurationSection(section);
        return s == null ? Collections.emptyList() : new ArrayList<>(s.getKeys(false));
    }

    /**
     * Parses {@code raw} using the type of the current or default value at
     * {@code path}, validates it, saves and rebuilds the settings.
     *
     * @return the stored value as text
     * @throws IllegalArgumentException with a user-facing message on bad input
     */
    public synchronized String set(String path, String raw) {
        if (path == null || path.isEmpty()) throw new IllegalArgumentException("Missing config path.");
        if (path.equals("config-version")) throw new IllegalArgumentException("config-version is managed by McGuard.");
        if (config.isConfigurationSection(path)) {
            throw new IllegalArgumentException(path + " is a section; set one of its keys instead: "
                    + String.join(", ", children(path)));
        }
        Object template = config.contains(path) ? config.get(path) : defaults.get(path);
        Object value = parseValue(template, raw);
        validate(path, value);
        config.set(path, value);
        settings = new Settings(config);
        save();
        return describe(value);
    }

    /** Stores an already-typed value (used by dedicated commands). */
    public synchronized void setValue(String path, Object value) {
        config.set(path, value);
        settings = new Settings(config);
        save();
    }

    /** Resets one path (or a whole section) to its default. @return false if there is no default. */
    public synchronized boolean reset(String path) {
        if (!defaults.contains(path)) {
            if (!config.contains(path)) return false;
            config.set(path, null);
        } else if (defaults.isConfigurationSection(path)) {
            config.set(path, null);
            ConfigurationSection d = defaults.getConfigurationSection(path);
            if (d != null) {
                for (String k : d.getKeys(true)) {
                    if (!d.isConfigurationSection(k)) config.set(path + "." + k, d.get(k));
                }
            }
        } else {
            config.set(path, defaults.get(path));
        }
        settings = new Settings(config);
        save();
        return true;
    }

    public synchronized void resetAll() {
        YamlConfiguration fresh = loadResource("config.yml");
        config = fresh;
        settings = new Settings(config);
        save();
    }

    public synchronized void save() {
        final String data = config.saveToString();
        final File target = file;
        plugin.io(() -> writeAtomic(target, data));
    }

    /** Synchronous save used on shutdown. */
    public synchronized void saveNow() {
        writeAtomic(file, config.saveToString());
    }

    private void writeAtomic(File target, String data) {
        try {
            File parent = target.getParentFile();
            if (parent != null) parent.mkdirs();
            File tmp = new File(parent, target.getName() + ".tmp");
            Files.write(tmp.toPath(), data.getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save " + target.getName() + ": " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ backups & profiles

    private File folder(String name) {
        File f = new File(plugin.getDataFolder(), name);
        f.mkdirs();
        return f;
    }

    private static String checkName(String name) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Names may only use letters, digits, '.', '_' and '-' (max 48).");
        }
        return name;
    }

    /** @return the backup file name */
    public synchronized String backup(String name) {
        String n = name == null || name.isEmpty()
                ? "config-" + Durations.stamp(System.currentTimeMillis()).replace(' ', '_').replace(':', '-')
                : checkName(name);
        File out = new File(folder("backups"), n.endsWith(".yml") ? n : n + ".yml");
        String data = config.saveToString();
        plugin.io(() -> writeAtomic(out, data));
        return out.getName();
    }

    public synchronized void restore(String name) throws IOException, InvalidConfigurationException {
        File in = new File(folder("backups"), checkName(name).endsWith(".yml") ? name : name + ".yml");
        if (!in.isFile()) throw new IOException("No backup named " + name);
        YamlConfiguration y = new YamlConfiguration();
        y.load(in);
        mergeDefaults(y);
        config = y;
        settings = new Settings(config);
        save();
    }

    public List<String> backups() {
        return list(folder("backups"));
    }

    public synchronized void saveProfile(String name) {
        File out = new File(folder("profiles"), checkName(name) + ".yml");
        String data = config.saveToString();
        plugin.io(() -> writeAtomic(out, data));
    }

    public synchronized void loadProfile(String name) throws IOException, InvalidConfigurationException {
        File in = new File(folder("profiles"), checkName(name) + ".yml");
        if (!in.isFile()) throw new IOException("No profile named " + name);
        backup("before-profile-" + name);
        YamlConfiguration y = new YamlConfiguration();
        y.load(in);
        mergeDefaults(y);
        config = y;
        settings = new Settings(config);
        save();
    }

    public boolean deleteProfile(String name) {
        File in = new File(folder("profiles"), checkName(name) + ".yml");
        return in.isFile() && in.delete();
    }

    public List<String> profiles() {
        return list(folder("profiles"));
    }

    private static List<String> list(File dir) {
        List<String> out = new ArrayList<>();
        File[] files = dir.listFiles((d, n) -> n.endsWith(".yml"));
        if (files != null) {
            for (File f : files) out.add(f.getName().substring(0, f.getName().length() - 4));
        }
        Collections.sort(out);
        return out;
    }

    // ------------------------------------------------------------------ parsing

    /** Lenient boolean: true/on/yes/enable/1 and false/off/no/disable/0, plus common typos ("flase"). */
    public static Boolean parseBool(String raw) {
        if (raw == null) return null;
        switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "true":
            case "on":
            case "yes":
            case "y":
            case "enable":
            case "enabled":
            case "1":
            case "allow":
            case "ture":
            case "treu":
            case "tru":
                return Boolean.TRUE;
            case "false":
            case "off":
            case "no":
            case "n":
            case "disable":
            case "disabled":
            case "0":
            case "deny":
            case "flase":
            case "fasle":
            case "fals":
            case "flse":
                return Boolean.FALSE;
            default:
                return null;
        }
    }

    public static Object parseValue(Object template, String raw) {
        if (raw == null) throw new IllegalArgumentException("Missing value.");
        String s = raw.trim();
        if (s.length() >= 2 && (s.startsWith("\"") && s.endsWith("\"") || s.startsWith("'") && s.endsWith("'"))) {
            s = s.substring(1, s.length() - 1);
        }
        if (template instanceof Boolean) {
            Boolean b = parseBool(s);
            if (b == null) throw new IllegalArgumentException("'" + raw + "' is not true/false.");
            return b;
        }
        if (template instanceof Integer || template instanceof Long) {
            try {
                long v = Long.parseLong(s.replace("_", ""));
                if (template instanceof Integer) {
                    if (v > Integer.MAX_VALUE || v < Integer.MIN_VALUE) throw new IllegalArgumentException("Number out of range.");
                    return (int) v;
                }
                return v;
            } catch (NumberFormatException e) {
                try {
                    double d = Double.parseDouble(s.replace(',', '.'));
                    if (!Double.isFinite(d)) throw new IllegalArgumentException("'" + raw + "' is not a number.");
                    if (template instanceof Integer) return (int) Math.round(d);
                    return Math.round(d);
                } catch (NumberFormatException e2) {
                    throw new IllegalArgumentException("'" + raw + "' is not a whole number.");
                }
            }
        }
        if (template instanceof Number) {
            try {
                double d = Double.parseDouble(s.replace(',', '.'));
                if (!Double.isFinite(d)) throw new IllegalArgumentException("'" + raw + "' is not a number.");
                return d;
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("'" + raw + "' is not a number.");
            }
        }
        if (template instanceof List) {
            List<String> out = new ArrayList<>();
            if (s.equals("[]") || s.equalsIgnoreCase("none") || s.isEmpty()) return out;
            for (String part : s.split(",")) {
                if (!part.trim().isEmpty()) out.add(part.trim());
            }
            return out;
        }
        if (template == null) {
            Boolean b = parseBool(s);
            if (b != null && !s.equals("1") && !s.equals("0")) return b;
            try {
                if (s.matches("-?\\d{1,9}")) return Integer.parseInt(s);
                if (s.matches("-?\\d*\\.\\d+")) return Double.parseDouble(s);
            } catch (NumberFormatException ignored) {
                // keep as text
            }
        }
        return s;
    }

    private static void validate(String path, Object value) {
        String v = String.valueOf(value).toLowerCase(Locale.ROOT);
        if (path.equals("mode") && Mode.parse(v, null) == null) {
            throw new IllegalArgumentException("mode must be observe, balanced, strict or paranoid.");
        }
        if (path.equals("sensitivity") && !Mode.validSensitivity(v)) {
            throw new IllegalArgumentException("sensitivity must be low, normal, high or extreme.");
        }
        if (path.equals("network.attack-mode") && !(v.equals("auto") || v.equals("on") || v.equals("off"))) {
            throw new IllegalArgumentException("network.attack-mode must be auto, on or off.");
        }
        if (path.endsWith(".punish") && path.startsWith("checks.") && !validPunish(String.valueOf(value))) {
            throw new IllegalArgumentException("punish must be none, kick, ban, tempban:<duration> or command:<command>.");
        }
        if (path.equals("webhook.url") && !v.isEmpty() && !v.startsWith("https://")) {
            throw new IllegalArgumentException("The webhook URL must start with https://");
        }
        if (value instanceof Number) {
            double d = ((Number) value).doubleValue();
            if (path.endsWith("weight") && (d < 0 || d > 100)) throw new IllegalArgumentException("weight must be 0-100.");
            if (path.endsWith("sensitivity") && (d < 0.1 || d > 10)) throw new IllegalArgumentException("sensitivity must be 0.1-10.");
        }
    }

    public static boolean validPunish(String s) {
        if (s == null) return false;
        String v = s.trim().toLowerCase(Locale.ROOT);
        if (v.equals("none") || v.equals("kick") || v.equals("ban")) return true;
        if (v.startsWith("tempban:")) return Durations.parse(v.substring(8)) != null;
        return v.startsWith("command:") && v.length() > 8;
    }

    private static String describe(Object value) {
        if (value instanceof List) {
            List<?> l = (List<?>) value;
            return l.isEmpty() ? "[]" : String.join(", ", l.stream().map(String::valueOf).toArray(String[]::new));
        }
        return String.valueOf(value);
    }
}
