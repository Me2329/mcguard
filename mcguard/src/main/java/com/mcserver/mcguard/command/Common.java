package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.data.PlayerRecord;
import com.mcserver.mcguard.util.Text;
import org.bukkit.entity.Player;

import java.util.List;

/** Shared helpers for the command modules. */
final class Common {

    private Common() { }

    /**
     * Registers a command that shows a config value without arguments and
     * sets it (validated, typo-tolerant, saved) with one.
     */
    static Sub setting(McGuardCommand cmd, McGuardPlugin plugin, String category, String path, String configPath,
                       Arg arg, String description) {
        return cmd.add(category, path, "[" + arg.name + "]", Sub.Level.ADMIN, description, c -> {
            String raw = c.rest(0, null);
            if (raw == null) {
                showValue(c, configPath);
                return;
            }
            String stored = plugin.configs().set(configPath, raw);
            plugin.violations().invalidateAll();
            c.ok(configPath + " set to " + stored + ".");
        }, arg);
    }

    static void showValue(Ctx c, String configPath) {
        Object v = c.plugin.configs().get(configPath);
        Object def = c.plugin.configs().getDefault(configPath);
        c.kv(configPath, show(v) + (def != null && !show(def).equals(show(v)) ? Text.color(" &8(default " + show(def) + ")") : ""));
    }

    static String show(Object v) {
        if (v == null) return "unset";
        if (v instanceof List) {
            List<?> l = (List<?>) v;
            if (l.isEmpty()) return "[]";
            StringBuilder b = new StringBuilder();
            for (Object o : l) {
                if (b.length() > 0) b.append(", ");
                b.append(o);
            }
            return b.toString();
        }
        return String.valueOf(v);
    }

    static PlayerRecord record(McGuardPlugin plugin, Player p) {
        PlayerRecord r = plugin.records().cached(p.getUniqueId());
        if (r == null) r = plugin.records().loadOrCreate(p.getUniqueId(), p.getName());
        return r;
    }

    static String vl(double v) {
        return Text.f1(v);
    }

    /** Coloured VL with a meter, scaled to the check's punish VL (or 50). */
    static String meter(double vl, double max) {
        return Text.bar(vl, max <= 0 ? 50.0 : max, 10) + Text.color(" &f" + Text.f1(vl));
    }

    static String state(PlayerData d) {
        StringBuilder b = new StringBuilder();
        if (d.frozen) b.append("&b[frozen] ");
        if (d.mutedUntil > System.currentTimeMillis()) b.append("&6[muted] ");
        if (d.verified) b.append("&a[verified] ");
        if (d.bedrock) b.append("&9[bedrock] ");
        if (d.client.cheatSignals > 0) b.append("&c[hack client] ");
        return Text.color(b.toString().trim());
    }
}
