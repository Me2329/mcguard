package com.mcserver.mcguard.violation;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.config.Mode;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.FlagEntry;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.data.Trust;
import com.mcserver.mcguard.platform.Compat;
import com.mcserver.mcguard.util.Durations;
import com.mcserver.mcguard.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** Staff notifications for flags, punishments and attacks. */
public final class AlertService {

    public static final String PERM_ALERTS = "mcguard.alerts";
    public static final String PERM_ATTACK = "mcguard.notify.attack";

    private final McGuardPlugin plugin;

    public AlertService(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    public void flag(Player p, PlayerData d, CheckType t, double vl, FlagEntry e) {
        Settings s = plugin.settings();
        if (!s.alertsEnabled || !s.check(t).alert) return;
        long now = System.currentTimeMillis();
        boolean watched = plugin.staff().watching(d.uuid);
        boolean overMin = vl >= s.alertMinVl || s.mode == Mode.PARANOID;
        int suppressed = d.alertGate(t, now, watched ? 250L : s.alertCooldown);
        if (suppressed < 0) return;
        int trust = Trust.compute(d, plugin.records().cached(d.uuid), now);
        // Colour the configured format first, then insert values verbatim so client-supplied
        // text (brands, mod names, channel names) can never inject colour codes.
        String text = Text.color(s.alertFormat)
                .replace("{player}", d.name)
                .replace("{check}", t.display)
                .replace("{category}", t.category.display)
                .replace("{detail}", Text.sanitize(e.detail, 120))
                .replace("{vl}", Long.toString(Math.round(vl)))
                .replace("{ping}", Integer.toString(e.ping))
                .replace("{tps}", Text.f1(e.tps))
                .replace("{trust}", Text.color(Trust.color(trust)) + trust)
                .replace("{world}", e.world);
        if (suppressed > 0) text = text + Text.color(" &8(x" + (suppressed + 1) + ")");
        String line = s.prefix + text;
        String hover = Text.color("&b") + d.name + Text.color(" &8- &f") + t.display + "\n"
                + Text.color("&7") + t.description + "\n"
                + Text.color("&7Detail: &f") + Text.sanitize(e.detail, 200) + "\n"
                + Text.color("&7VL: &c") + Text.f1(vl) + Text.color(" &7| Flags: &f") + d.flags(t) + "\n"
                + Text.color("&7Ping: &f") + e.ping + Text.color("ms &7| TPS: &f") + Text.f1(e.tps) + "\n"
                + Text.color("&7At: &f") + e.world + " " + Math.round(e.x) + " " + Math.round(e.y) + " " + Math.round(e.z) + "\n"
                + Text.color("&7Brand: &f") + Text.sanitize(d.client.brandOr("unknown"), 40) + "\n"
                + Text.color("&eClick to teleport");
        String command = "/mcguard tp " + d.name;
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (!staff.hasPermission(PERM_ALERTS)) continue;
            StaffPrefs.Pref pref = plugin.staff().get(staff.getUniqueId());
            boolean focus = watched || d.uuid.equals(pref.monitor);
            if (!pref.alerts && !focus) continue;
            if (pref.muted.contains(t) && !focus) continue;
            double min = pref.minVl >= 0 ? pref.minVl : -1.0;
            boolean show = focus || pref.verbose || (min >= 0 ? vl >= min : overMin);
            if (!show) continue;
            if (s.alertClickable) {
                Compat.clickable(staff, line, hover, command);
            } else {
                staff.sendMessage(line);
            }
            if (s.alertSound && pref.sound) {
                try {
                    staff.playSound(staff.getLocation(), "minecraft:block.note_block.pling", 0.5f, 1.8f);
                } catch (Throwable ignored) {
                    // sound keys can differ on very old/new versions
                }
            }
        }
        if (s.alertConsole && overMin) {
            Bukkit.getConsoleSender().sendMessage(Text.strip(line));
        }
    }

    /** Message to every online player with {@code permission} plus the console. */
    public void staff(String message, String permission) {
        String line = plugin.settings().prefix + Text.color(message);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.hasPermission(permission)) p.sendMessage(line);
        }
        Bukkit.getConsoleSender().sendMessage(Text.strip(line));
    }

    public void attack(String message) {
        staff("&9[Attack] &f" + message, PERM_ATTACK);
        Settings s = plugin.settings();
        if (s.webhookEnabled && s.webhookAttacks) plugin.webhook().queue(":shield: " + Text.strip(Text.color(message)));
    }

    /** Join/quit notes for watched players. */
    public void watchEvent(PlayerData d, String what) {
        if (!plugin.staff().watching(d.uuid)) return;
        staff("&d[Watch] &f" + d.name + " &7" + what + " &8(" + Durations.stamp(System.currentTimeMillis()) + ")", PERM_ALERTS);
    }
}
