package com.mcserver.mcguard.config;

import com.mcserver.mcguard.check.CheckType;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Snapshot of {@code checks.<id>} taken at (re)load. Common keys get fields,
 * check-specific tuning values live in {@link #params} and are read through
 * {@link #num}/{@link #flag}/... with the code default as fallback, so a
 * missing key can never break a check.
 */
public final class CheckConfig {

    private static final List<String> COMMON = List.of(
            "enabled", "weight", "sensitivity", "alert", "cancel", "punish", "punish-vl", "applies-to");

    public final CheckType type;
    public final boolean enabled;
    public final double weight;
    public final double sensitivity;
    public final boolean alert;
    public final boolean cancel;
    public final String punish;
    public final double punishVl;
    public final Map<String, Boolean> appliesTo;
    private final Map<String, Object> params;

    public CheckConfig(CheckType type, ConfigurationSection s) {
        this.type = type;
        if (s == null) {
            enabled = true;
            weight = type.defaultWeight;
            sensitivity = 1.0;
            alert = true;
            cancel = true;
            punish = "none";
            punishVl = 0.0;
            appliesTo = Collections.emptyMap();
            params = Collections.emptyMap();
            return;
        }
        enabled = s.getBoolean("enabled", true);
        weight = clamp(s.getDouble("weight", type.defaultWeight), 0.0, 100.0);
        sensitivity = clamp(s.getDouble("sensitivity", 1.0), 0.1, 10.0);
        alert = s.getBoolean("alert", true);
        cancel = s.getBoolean("cancel", true);
        punish = s.getString("punish", "none");
        punishVl = Math.max(0.0, s.getDouble("punish-vl", 0.0));
        Map<String, Boolean> applies = new HashMap<>();
        ConfigurationSection a = s.getConfigurationSection("applies-to");
        if (a != null) {
            for (String k : a.getKeys(false)) applies.put(k.toLowerCase(Locale.ROOT), a.getBoolean(k));
        }
        appliesTo = Collections.unmodifiableMap(applies);
        Map<String, Object> p = new LinkedHashMap<>();
        for (String k : s.getKeys(false)) {
            if (COMMON.contains(k)) continue;
            Object v = s.get(k);
            if (v instanceof ConfigurationSection) {
                ConfigurationSection sub = (ConfigurationSection) v;
                for (String sk : sub.getKeys(true)) {
                    Object sv = sub.get(sk);
                    if (!(sv instanceof ConfigurationSection)) p.put(k + "." + sk, sv);
                }
            } else {
                p.put(k, v);
            }
        }
        params = Collections.unmodifiableMap(p);
    }

    private static double clamp(double v, double min, double max) {
        if (Double.isNaN(v)) return min;
        return Math.max(min, Math.min(max, v));
    }

    public double num(String key, double def) {
        Object v = params.get(key);
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            return Double.isFinite(d) ? d : def;
        }
        if (v instanceof String) {
            try {
                return Double.parseDouble(((String) v).trim());
            } catch (NumberFormatException ignored) {
                return def;
            }
        }
        return def;
    }

    public int integer(String key, int def) {
        return (int) Math.round(num(key, def));
    }

    public long millis(String key, long def) {
        return Math.round(num(key, def));
    }

    public boolean flag(String key, boolean def) {
        Object v = params.get(key);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof String) {
            Boolean b = ConfigManager.parseBool((String) v);
            return b == null ? def : b;
        }
        return def;
    }

    public String str(String key, String def) {
        Object v = params.get(key);
        return v == null ? def : String.valueOf(v);
    }

    public List<String> list(String key) {
        Object v = params.get(key);
        List<String> out = new ArrayList<>();
        if (v instanceof List) {
            for (Object o : (List<?>) v) {
                if (o != null) out.add(String.valueOf(o));
            }
        } else if (v != null) {
            for (String part : String.valueOf(v).split(",")) {
                if (!part.trim().isEmpty()) out.add(part.trim());
            }
        }
        return out;
    }

    public Map<String, Object> params() {
        return params;
    }
}
