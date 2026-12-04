package com.mcserver.mcguard.data;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Persistent per-player record (data/players/<uuid>.yml). All access is synchronized on the record. */
public final class PlayerRecord {

    public static final class Note {
        public final long time;
        public final String author;
        public final String text;

        public Note(long time, String author, String text) {
            this.time = time;
            this.author = author;
            this.text = text;
        }
    }

    public static final class Punishment {
        public final long time;
        public final String type;
        public final String reason;
        public final String by;
        public final long duration;

        public Punishment(long time, String type, String reason, String by, long duration) {
            this.time = time;
            this.type = type;
            this.reason = reason;
            this.by = by;
            this.duration = duration;
        }
    }

    public final UUID uuid;
    public String name;
    public long firstSeen;
    public long lastSeen;
    public long playtimeMs;
    public int sessions;
    public final LinkedHashMap<String, Long> ips = new LinkedHashMap<>();
    public final List<Note> notes = new ArrayList<>();
    public final List<Punishment> punishments = new ArrayList<>();
    public final Map<String, Integer> flagTotals = new LinkedHashMap<>();
    public final Set<String> brands = new LinkedHashSet<>();
    public final Map<String, String> mods = new LinkedHashMap<>();
    public final Map<String, Integer> ores = new LinkedHashMap<>();
    public int stone;
    public boolean verified;
    public int lastTrust = -1;
    public int warnings;
    public long mutedUntil;
    public String muteReason = "";
    public transient volatile boolean dirty;
    /** When this record entered the cache (stale pre-login loads are evicted). */
    public transient volatile long loadedAt = System.currentTimeMillis();

    public PlayerRecord(UUID uuid, String name) {
        this.uuid = uuid;
        this.name = name;
        this.firstSeen = System.currentTimeMillis();
        this.lastSeen = firstSeen;
    }

    public synchronized int totalFlags() {
        int s = 0;
        for (int v : flagTotals.values()) s += v;
        return s;
    }

    public synchronized void addFlag(String check) {
        flagTotals.merge(check, 1, Integer::sum);
        dirty = true;
    }

    public synchronized void seenIp(String ip, long now) {
        if (ip == null || ip.isEmpty() || ip.equals("?")) return;
        ips.remove(ip);
        ips.put(ip, now);
        while (ips.size() > 20) {
            String first = ips.keySet().iterator().next();
            ips.remove(first);
        }
        dirty = true;
    }

    public synchronized String lastIp() {
        String last = null;
        for (String ip : ips.keySet()) last = ip;
        return last;
    }

    public synchronized YamlConfiguration toYaml() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("uuid", uuid.toString());
        y.set("name", name);
        y.set("first-seen", firstSeen);
        y.set("last-seen", lastSeen);
        y.set("playtime-ms", playtimeMs);
        y.set("sessions", sessions);
        y.set("verified", verified);
        y.set("last-trust", lastTrust);
        y.set("warnings", warnings);
        if (mutedUntil > System.currentTimeMillis()) {
            y.set("muted-until", mutedUntil);
            y.set("mute-reason", muteReason);
        }
        y.set("stone", stone);
        for (Map.Entry<String, Long> e : ips.entrySet()) y.set("ips." + e.getKey().replace('.', '_').replace(':', '-'), e.getKey() + "|" + e.getValue());
        List<String> n = new ArrayList<>();
        for (Note note : notes) n.add(note.time + "|" + note.author + "|" + note.text);
        y.set("notes", n);
        List<String> p = new ArrayList<>();
        for (Punishment pu : punishments) p.add(pu.time + "|" + pu.type + "|" + pu.duration + "|" + pu.by + "|" + pu.reason);
        y.set("punishments", p);
        for (Map.Entry<String, Integer> e : flagTotals.entrySet()) y.set("flags." + e.getKey(), e.getValue());
        y.set("brands", new ArrayList<>(brands));
        for (Map.Entry<String, String> e : mods.entrySet()) y.set("mods." + safeKey(e.getKey()), e.getKey() + "|" + e.getValue());
        for (Map.Entry<String, Integer> e : ores.entrySet()) y.set("ores." + e.getKey(), e.getValue());
        return y;
    }

    private static String safeKey(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) b.append(Character.isLetterOrDigit(c) ? c : '_');
        return b.toString();
    }

    public static PlayerRecord fromYaml(YamlConfiguration y, UUID fallback) {
        UUID uuid;
        try {
            uuid = UUID.fromString(y.getString("uuid", fallback.toString()));
        } catch (IllegalArgumentException e) {
            uuid = fallback;
        }
        PlayerRecord r = new PlayerRecord(uuid, y.getString("name", "?"));
        r.firstSeen = y.getLong("first-seen", System.currentTimeMillis());
        r.lastSeen = y.getLong("last-seen", r.firstSeen);
        r.playtimeMs = y.getLong("playtime-ms", 0L);
        r.sessions = y.getInt("sessions", 0);
        r.verified = y.getBoolean("verified", false);
        r.lastTrust = y.getInt("last-trust", -1);
        r.warnings = y.getInt("warnings", 0);
        r.mutedUntil = y.getLong("muted-until", 0L);
        r.muteReason = y.getString("mute-reason", "");
        r.stone = y.getInt("stone", 0);
        ConfigurationSection ips = y.getConfigurationSection("ips");
        if (ips != null) {
            for (String k : ips.getKeys(false)) {
                String v = ips.getString(k, "");
                int bar = v.lastIndexOf('|');
                if (bar > 0) {
                    try {
                        r.ips.put(v.substring(0, bar), Long.parseLong(v.substring(bar + 1)));
                    } catch (NumberFormatException ignored) {
                        r.ips.put(v.substring(0, bar), 0L);
                    }
                }
            }
        }
        for (String s : y.getStringList("notes")) {
            String[] parts = s.split("\\|", 3);
            if (parts.length == 3) {
                try {
                    r.notes.add(new Note(Long.parseLong(parts[0]), parts[1], parts[2]));
                } catch (NumberFormatException ignored) {
                    // skip corrupt line
                }
            }
        }
        for (String s : y.getStringList("punishments")) {
            String[] parts = s.split("\\|", 5);
            if (parts.length == 5) {
                try {
                    r.punishments.add(new Punishment(Long.parseLong(parts[0]), parts[1], parts[4], parts[3], Long.parseLong(parts[2])));
                } catch (NumberFormatException ignored) {
                    // skip corrupt line
                }
            }
        }
        ConfigurationSection flags = y.getConfigurationSection("flags");
        if (flags != null) {
            for (String k : flags.getKeys(false)) r.flagTotals.put(k, flags.getInt(k));
        }
        r.brands.addAll(y.getStringList("brands"));
        ConfigurationSection mods = y.getConfigurationSection("mods");
        if (mods != null) {
            for (String k : mods.getKeys(false)) {
                String v = mods.getString(k, "");
                int bar = v.indexOf('|');
                if (bar > 0) r.mods.put(v.substring(0, bar), v.substring(bar + 1));
            }
        }
        ConfigurationSection ores = y.getConfigurationSection("ores");
        if (ores != null) {
            for (String k : ores.getKeys(false)) r.ores.put(k, ores.getInt(k));
        }
        return r;
    }
}
