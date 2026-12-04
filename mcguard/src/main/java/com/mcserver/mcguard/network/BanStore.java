package com.mcserver.mcguard.network;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.util.Durations;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/** McGuard's own ban list (bans.yml), enforced at AsyncPlayerPreLoginEvent. */
public final class BanStore {

    public static final class Ban {
        public final UUID uuid;
        public final String name;
        public final String ip;
        public final String reason;
        public final String by;
        public final long created;
        public final long expires;

        public Ban(UUID uuid, String name, String ip, String reason, String by, long created, long expires) {
            this.uuid = uuid;
            this.name = name;
            this.ip = ip;
            this.reason = reason == null ? "" : reason;
            this.by = by == null ? "?" : by;
            this.created = created;
            this.expires = expires;
        }

        public boolean expired(long now) {
            return expires != Durations.PERMANENT && expires <= now;
        }

        public String target() {
            if (name != null) return name;
            if (uuid != null) return uuid.toString();
            return ip == null ? "?" : ip;
        }
    }

    private final McGuardPlugin plugin;
    private final File file;
    private final List<Ban> bans = new CopyOnWriteArrayList<>();

    public BanStore(McGuardPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "bans.yml");
    }

    public void load() {
        bans.clear();
        if (!file.isFile()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection s = y.getConfigurationSection("bans");
        if (s == null) return;
        long now = System.currentTimeMillis();
        for (String k : s.getKeys(false)) {
            ConfigurationSection b = s.getConfigurationSection(k);
            if (b == null) continue;
            UUID uuid = null;
            String u = b.getString("uuid");
            if (u != null && !u.isEmpty()) {
                try {
                    uuid = UUID.fromString(u);
                } catch (IllegalArgumentException ignored) {
                    // keep name/ip ban
                }
            }
            Ban ban = new Ban(uuid, b.getString("name"), b.getString("ip"), b.getString("reason", ""),
                    b.getString("by", "?"), b.getLong("created", now), b.getLong("expires", Durations.PERMANENT));
            if (!ban.expired(now)) bans.add(ban);
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        int i = 0;
        for (Ban b : bans) {
            String k = "bans." + (i++);
            y.set(k + ".uuid", b.uuid == null ? "" : b.uuid.toString());
            y.set(k + ".name", b.name);
            y.set(k + ".ip", b.ip);
            y.set(k + ".reason", b.reason);
            y.set(k + ".by", b.by);
            y.set(k + ".created", b.created);
            y.set(k + ".expires", b.expires);
        }
        String data = y.saveToString();
        plugin.io(() -> {
            try {
                Files.write(file.toPath(), data.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                plugin.getLogger().warning("Could not save bans.yml: " + e.getMessage());
            }
        });
    }

    public void add(Ban ban) {
        bans.removeIf(b -> same(b, ban));
        bans.add(ban);
        save();
    }

    private static boolean same(Ban a, Ban b) {
        if (a.uuid != null && a.uuid.equals(b.uuid)) return true;
        if (a.uuid == null && b.uuid == null && a.name != null && a.name.equalsIgnoreCase(b.name)) return true;
        return a.uuid == null && a.name == null && a.ip != null && a.ip.equals(b.ip);
    }

    /** First active ban matching the UUID, name or IP. */
    public Ban find(UUID uuid, String name, String ip) {
        long now = System.currentTimeMillis();
        for (Ban b : bans) {
            if (b.expired(now)) continue;
            if (uuid != null && uuid.equals(b.uuid)) return b;
            if (b.uuid == null && name != null && b.name != null && name.equalsIgnoreCase(b.name)) return b;
            if (ip != null && ip.equals(b.ip)) return b;
        }
        return null;
    }

    /** Removes bans whose name, UUID or IP equals {@code target}. @return number removed */
    public int remove(String target) {
        List<Ban> victims = new ArrayList<>();
        for (Ban b : bans) {
            if (target.equalsIgnoreCase(b.name) || (b.uuid != null && b.uuid.toString().equalsIgnoreCase(target))
                    || target.equals(b.ip)) {
                victims.add(b);
            }
        }
        bans.removeAll(victims);
        if (!victims.isEmpty()) save();
        return victims.size();
    }

    public List<Ban> list() {
        long now = System.currentTimeMillis();
        List<Ban> out = new ArrayList<>();
        for (Ban b : bans) {
            if (!b.expired(now)) out.add(b);
        }
        return out;
    }

    public int purgeExpired() {
        long now = System.currentTimeMillis();
        int before = bans.size();
        bans.removeIf(b -> b.expired(now));
        int removed = before - bans.size();
        if (removed > 0) save();
        return removed;
    }
}
