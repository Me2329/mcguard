package com.mcserver.mcguard.data;

import com.mcserver.mcguard.McGuardPlugin;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Persistent player records with a name and IP index (for offline lookups and
 * alt detection). Records of online players stay cached; files are written on
 * the IO thread.
 */
public final class RecordStore {

    private final McGuardPlugin plugin;
    private final File dir;
    private final Map<UUID, PlayerRecord> cache = new ConcurrentHashMap<>();
    /** Records of players who just quit, until their file write has finished (a quick relog must not read a stale file). */
    private final Map<UUID, PlayerRecord> unloading = new ConcurrentHashMap<>();
    private final Map<String, UUID> names = new ConcurrentHashMap<>();
    private final Map<String, Set<UUID>> ips = new ConcurrentHashMap<>();
    private volatile boolean indexed;

    public RecordStore(McGuardPlugin plugin) {
        this.plugin = plugin;
        this.dir = new File(plugin.getDataFolder(), "data" + File.separator + "players");
        dir.mkdirs();
    }

    public boolean isIndexed() {
        return indexed;
    }

    /** Builds the name/IP index from disk on the IO thread. */
    public void indexAsync() {
        plugin.io(() -> {
            File[] files = dir.listFiles((d, n) -> n.endsWith(".yml"));
            if (files != null) {
                for (File f : files) {
                    try {
                        UUID uuid = UUID.fromString(f.getName().substring(0, f.getName().length() - 4));
                        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
                        PlayerRecord r = PlayerRecord.fromYaml(y, uuid);
                        index(r);
                    } catch (IllegalArgumentException ignored) {
                        // not a record file
                    }
                }
            }
            indexed = true;
        });
    }

    private void index(PlayerRecord r) {
        synchronized (r) {
            if (r.name != null) names.put(r.name.toLowerCase(Locale.ROOT), r.uuid);
            for (String ip : r.ips.keySet()) ips.computeIfAbsent(ip, k -> ConcurrentHashMap.newKeySet()).add(r.uuid);
        }
    }

    private File file(UUID uuid) {
        return new File(dir, uuid + ".yml");
    }

    /** Loads (blocking) or creates the record. Safe to call from async pre-login. */
    public PlayerRecord loadOrCreate(UUID uuid, String name) {
        PlayerRecord r = cache.get(uuid);
        if (r == null) {
            r = unloading.get(uuid);
            if (r == null) {
                File f = file(uuid);
                r = f.isFile() ? PlayerRecord.fromYaml(YamlConfiguration.loadConfiguration(f), uuid) : new PlayerRecord(uuid, name);
            }
            PlayerRecord prev = cache.putIfAbsent(uuid, r);
            if (prev != null) r = prev;
        }
        synchronized (r) {
            if (name != null && !name.equals(r.name)) {
                if (r.name != null) names.remove(r.name.toLowerCase(Locale.ROOT), uuid);
                r.name = name;
                r.dirty = true;
            }
        }
        index(r);
        return r;
    }

    public PlayerRecord cached(UUID uuid) {
        return cache.get(uuid);
    }

    public boolean known(UUID uuid) {
        PlayerRecord r = cache.get(uuid);
        if (r == null) r = unloading.get(uuid);
        if (r != null) {
            synchronized (r) {
                return r.sessions > 0;
            }
        }
        return file(uuid).isFile();
    }

    /** Finds a record by name or UUID (cached, indexed or on disk). May block briefly on disk IO. */
    public PlayerRecord find(String query) {
        if (query == null || query.isEmpty()) return null;
        UUID uuid = null;
        try {
            uuid = UUID.fromString(query);
        } catch (IllegalArgumentException ignored) {
            uuid = names.get(query.toLowerCase(Locale.ROOT));
        }
        if (uuid == null) {
            for (PlayerRecord r : cache.values()) {
                synchronized (r) {
                    if (r.name != null && r.name.equalsIgnoreCase(query)) return r;
                }
            }
            return null;
        }
        PlayerRecord r = cache.get(uuid);
        if (r == null) r = unloading.get(uuid);
        if (r != null) return r;
        File f = file(uuid);
        if (!f.isFile()) return null;
        return PlayerRecord.fromYaml(YamlConfiguration.loadConfiguration(f), uuid);
    }

    public Set<UUID> byIp(String ip) {
        Set<UUID> s = ips.get(ip);
        return s == null ? Collections.emptySet() : new HashSet<>(s);
    }

    public void noteIp(PlayerRecord r, String ip, long now) {
        r.seenIp(ip, now);
        if (ip != null && !ip.equals("?")) ips.computeIfAbsent(ip, k -> ConcurrentHashMap.newKeySet()).add(r.uuid);
    }

    public Collection<String> knownNames() {
        return new ArrayList<>(names.keySet());
    }

    public int knownCount() {
        return names.size();
    }

    public void save(PlayerRecord r) {
        final String data;
        synchronized (r) {
            data = r.toYaml().saveToString();
            r.dirty = false;
        }
        final File f = file(r.uuid);
        plugin.io(() -> write(f, data));
    }

    /** Evicts records loaded at pre-login for players who never finished joining. */
    public void evictStale(Set<UUID> online, long olderThanMs) {
        long now = System.currentTimeMillis();
        for (PlayerRecord r : new ArrayList<>(cache.values())) {
            if (!online.contains(r.uuid) && now - r.loadedAt > olderThanMs) {
                cache.remove(r.uuid, r);
                if (r.dirty) save(r);
            }
        }
    }

    public void unload(UUID uuid) {
        PlayerRecord r = cache.remove(uuid);
        if (r == null) return;
        unloading.put(uuid, r);
        final String data;
        synchronized (r) {
            data = r.toYaml().saveToString();
            r.dirty = false;
        }
        final File f = file(uuid);
        plugin.io(() -> {
            try {
                write(f, data);
            } finally {
                unloading.remove(uuid, r);
            }
        });
    }

    /** Saves every cached record synchronously (shutdown). */
    public void saveAllNow() {
        for (PlayerRecord r : new ArrayList<>(cache.values())) {
            String data;
            synchronized (r) {
                data = r.toYaml().saveToString();
                r.dirty = false;
            }
            write(file(r.uuid), data);
        }
    }

    public void saveDirty() {
        for (PlayerRecord r : cache.values()) {
            if (r.dirty) save(r);
        }
    }

    private void write(File f, String data) {
        try {
            File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
            Files.write(tmp.toPath(), data.getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save " + f.getName() + ": " + e.getMessage());
        }
    }

    /** Deletes records not seen for {@code days} days (skips cached/online players). @return files removed */
    public int purge(int days) {
        long cutoff = System.currentTimeMillis() - days * 86_400_000L;
        int removed = 0;
        File[] files = dir.listFiles((d, n) -> n.endsWith(".yml"));
        if (files == null) return 0;
        List<File> victims = new ArrayList<>();
        for (File f : files) {
            try {
                UUID uuid = UUID.fromString(f.getName().substring(0, f.getName().length() - 4));
                if (cache.containsKey(uuid)) continue;
                YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
                // keep records that still carry an active mute
                if (y.getLong("last-seen", 0L) < cutoff && y.getLong("muted-until", 0L) <= System.currentTimeMillis()) victims.add(f);
            } catch (IllegalArgumentException ignored) {
                // not ours
            }
        }
        for (File f : victims) {
            if (f.delete()) removed++;
        }
        return removed;
    }

    public File directory() {
        return dir;
    }
}
