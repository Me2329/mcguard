package com.mcserver.mcguard.network;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.util.Durations;
import com.mcserver.mcguard.util.IpRange;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * IP/CIDR block list checked at pre-login. Temporary rules are added
 * automatically by the attack monitor; staff can add permanent ones.
 */
public final class Firewall {

    public static final class Rule {
        public final IpRange range;
        public final String reason;
        public final String by;
        public final long created;
        public final long expires;
        public final AtomicLong hits = new AtomicLong();

        public Rule(IpRange range, String reason, String by, long created, long expires) {
            this.range = range;
            this.reason = reason == null ? "" : reason;
            this.by = by == null ? "?" : by;
            this.created = created;
            this.expires = expires;
        }

        public boolean expired(long now) {
            return expires != Durations.PERMANENT && expires <= now;
        }
    }

    private final McGuardPlugin plugin;
    private final File file;
    private final List<Rule> rules = new CopyOnWriteArrayList<>();
    private final AtomicLong refused = new AtomicLong();

    public Firewall(McGuardPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "firewall.yml");
    }

    public void load() {
        rules.clear();
        if (!file.isFile()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection s = y.getConfigurationSection("rules");
        if (s == null) return;
        long now = System.currentTimeMillis();
        for (String k : s.getKeys(false)) {
            ConfigurationSection r = s.getConfigurationSection(k);
            if (r == null) continue;
            IpRange range = IpRange.parse(r.getString("range"));
            if (range == null) continue;
            Rule rule = new Rule(range, r.getString("reason", ""), r.getString("by", "?"),
                    r.getLong("created", now), r.getLong("expires", Durations.PERMANENT));
            if (!rule.expired(now)) rules.add(rule);
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        int i = 0;
        for (Rule r : rules) {
            String k = "rules." + (i++);
            y.set(k + ".range", r.range.text());
            y.set(k + ".reason", r.reason);
            y.set(k + ".by", r.by);
            y.set(k + ".created", r.created);
            y.set(k + ".expires", r.expires);
        }
        String data = y.saveToString();
        plugin.io(() -> {
            try {
                Files.write(file.toPath(), data.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                plugin.getLogger().warning("Could not save firewall.yml: " + e.getMessage());
            }
        });
    }

    public Rule match(InetAddress address) {
        long now = System.currentTimeMillis();
        for (Rule r : rules) {
            if (r.expired(now)) continue;
            if (r.range.contains(address)) {
                r.hits.incrementAndGet();
                refused.incrementAndGet();
                return r;
            }
        }
        return null;
    }

    /** @param duration ms, or {@link Durations#PERMANENT} */
    public Rule add(IpRange range, long duration, String reason, String by) {
        long now = System.currentTimeMillis();
        rules.removeIf(r -> r.range.equals(range));
        Rule rule = new Rule(range, reason, by, now, duration <= 0 ? Durations.PERMANENT : now + duration);
        rules.add(rule);
        save();
        return rule;
    }

    public boolean remove(String text) {
        IpRange range = IpRange.parse(text);
        boolean removed = rules.removeIf(r -> r.range.text().equalsIgnoreCase(text) || (range != null && r.range.equals(range)));
        if (removed) save();
        return removed;
    }

    /** @param temporaryOnly true keeps permanent staff rules */
    public int clear(boolean temporaryOnly) {
        int before = rules.size();
        rules.removeIf(r -> !temporaryOnly || r.expires != Durations.PERMANENT);
        int removed = before - rules.size();
        if (removed > 0) save();
        return removed;
    }

    public List<Rule> list() {
        long now = System.currentTimeMillis();
        List<Rule> out = new ArrayList<>();
        for (Rule r : rules) {
            if (!r.expired(now)) out.add(r);
        }
        return out;
    }

    public long refused() {
        return refused.get();
    }

    public void prune() {
        long now = System.currentTimeMillis();
        if (rules.removeIf(r -> r.expired(now))) save();
    }
}
