package com.mcserver.mcguard.violation;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.CheckType;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Per-staff alert preferences and the global watchlist (staff.yml). */
public final class StaffPrefs {

    public static final class Pref {
        public volatile boolean alerts = true;
        public volatile double minVl = -1.0;
        public volatile boolean verbose;
        public volatile boolean sound = true;
        public volatile UUID monitor;
        public final Set<CheckType> muted = ConcurrentHashMap.newKeySet();
    }

    private final McGuardPlugin plugin;
    private final File file;
    private final Map<UUID, Pref> prefs = new ConcurrentHashMap<>();
    private final Set<UUID> watchlist = ConcurrentHashMap.newKeySet();
    private final Map<UUID, String> watchNames = new ConcurrentHashMap<>();

    public StaffPrefs(McGuardPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "staff.yml");
    }

    public void load() {
        prefs.clear();
        watchlist.clear();
        watchNames.clear();
        if (!file.isFile()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection s = y.getConfigurationSection("staff");
        if (s != null) {
            for (String k : s.getKeys(false)) {
                try {
                    UUID id = UUID.fromString(k);
                    Pref p = new Pref();
                    p.alerts = s.getBoolean(k + ".alerts", true);
                    p.minVl = s.getDouble(k + ".min-vl", -1.0);
                    p.verbose = s.getBoolean(k + ".verbose", false);
                    p.sound = s.getBoolean(k + ".sound", true);
                    for (String m : s.getStringList(k + ".muted")) {
                        CheckType t = CheckType.byId(m);
                        if (t != null) p.muted.add(t);
                    }
                    prefs.put(id, p);
                } catch (IllegalArgumentException ignored) {
                    // bad key
                }
            }
        }
        ConfigurationSection w = y.getConfigurationSection("watchlist");
        if (w != null) {
            for (String k : w.getKeys(false)) {
                try {
                    UUID id = UUID.fromString(k);
                    watchlist.add(id);
                    watchNames.put(id, w.getString(k, "?"));
                } catch (IllegalArgumentException ignored) {
                    // bad key
                }
            }
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Pref> e : prefs.entrySet()) {
            String k = "staff." + e.getKey();
            Pref p = e.getValue();
            y.set(k + ".alerts", p.alerts);
            y.set(k + ".min-vl", p.minVl);
            y.set(k + ".verbose", p.verbose);
            y.set(k + ".sound", p.sound);
            List<String> muted = new ArrayList<>();
            for (CheckType t : p.muted) muted.add(t.id);
            y.set(k + ".muted", muted);
        }
        for (UUID id : watchlist) y.set("watchlist." + id, watchNames.getOrDefault(id, "?"));
        String data = y.saveToString();
        plugin.io(() -> {
            try {
                java.nio.file.Files.write(file.toPath(), data.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (IOException e) {
                plugin.getLogger().warning("Could not save staff.yml: " + e.getMessage());
            }
        });
    }

    public Pref get(UUID staff) {
        return prefs.computeIfAbsent(staff, k -> new Pref());
    }

    public Pref peek(UUID staff) {
        return prefs.get(staff);
    }

    public boolean watching(UUID player) {
        return watchlist.contains(player);
    }

    public boolean watch(UUID player, String name) {
        watchNames.put(player, name);
        boolean added = watchlist.add(player);
        save();
        return added;
    }

    public boolean unwatch(UUID player) {
        watchNames.remove(player);
        boolean removed = watchlist.remove(player);
        save();
        return removed;
    }

    public Map<UUID, String> watchlist() {
        Map<UUID, String> out = new java.util.LinkedHashMap<>();
        for (UUID id : watchlist) out.put(id, watchNames.getOrDefault(id, "?"));
        return out;
    }

    public Map<UUID, Pref> all() {
        return prefs;
    }
}
