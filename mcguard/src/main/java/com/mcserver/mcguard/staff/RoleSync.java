package com.mcserver.mcguard.staff;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachment;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Applies each online player's staff role: the McGuard access it grants (as a
 * permission attachment) and the tab-list tag. Re-run on join, after every role
 * edit and every few seconds, so LuckPerms group changes show up without a relog.
 * Work for a player runs on that player's thread (Folia-safe).
 */
public final class RoleSync {

    private final McGuardPlugin plugin;
    private final Map<UUID, PermissionAttachment> attachments = new ConcurrentHashMap<>();
    private final Map<UUID, String> applied = new ConcurrentHashMap<>();
    private final Set<UUID> tabbed = ConcurrentHashMap.newKeySet();

    public RoleSync(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    /** Permission nodes granted by an access level. */
    public static List<String> nodes(String access) {
        switch (access == null ? "none" : access) {
            case "admin":
                return List.of("mcguard.admin");
            case "staff":
                return List.of("mcguard.staff");
            case "view":
                return List.of("mcguard.use", "mcguard.alerts");
            default:
                return Collections.emptyList();
        }
    }

    /** The access level McGuard currently grants this player ("none" if nothing). */
    public String granted(UUID id) {
        String sig = applied.get(id);
        if (sig == null) return "none";
        String[] parts = sig.split("\\|", -1);
        return parts.length > 1 ? parts[1] : "none";
    }

    /** Re-applies one player's role. Call on the player's own thread. */
    public void refresh(Player p) {
        if (p == null || !p.isOnline()) return;
        Settings s = plugin.settings();
        StaffRoles roles = plugin.roles();
        if (s == null || roles == null) return;
        StaffRoles.Role r = s.rolesEnabled ? roles.of(p) : null;
        String access = r == null || !s.roleGrantAccess ? "none" : r.access;
        String tab = r == null || !s.roleTabTags ? null : r.tag() + Text.color("&r ") + p.getName();
        UUID id = p.getUniqueId();
        String sig = (r == null ? "-" : r.id) + "|" + access + "|" + (tab == null ? "" : tab);
        if (sig.equals(applied.get(id))) return;
        applied.put(id, sig);

        PermissionAttachment old = attachments.remove(id);
        if (old != null) {
            try {
                p.removeAttachment(old);
            } catch (IllegalArgumentException ignored) {
                // already gone (player relogged)
            }
        }
        List<String> grant = nodes(access);
        if (!grant.isEmpty()) {
            PermissionAttachment a = p.addAttachment(plugin);
            for (String n : grant) a.setPermission(n, true);
            attachments.put(id, a);
        }
        if (tab != null) {
            setListName(p, tab);
            tabbed.add(id);
        } else if (tabbed.remove(id)) {
            setListName(p, null);
        }
    }

    @SuppressWarnings("deprecation") // String overload: works on Spigot and Paper alike
    private static void setListName(Player p, String name) {
        p.setPlayerListName(name);
    }

    /** Re-applies every online player's role on their own thread. */
    public void refreshAll() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            plugin.scheduler().entity(p, () -> refresh(p));
        }
    }

    /** Forgets a player who left (their attachments die with the session). */
    public void forget(UUID id) {
        attachments.remove(id);
        applied.remove(id);
        tabbed.remove(id);
    }

    /** Undoes everything on shutdown so a reload starts clean. */
    public void clearAll() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            PermissionAttachment a = attachments.remove(id);
            try {
                if (a != null) p.removeAttachment(a);
                if (tabbed.remove(id)) setListName(p, null);
            } catch (RuntimeException ignored) {
                // best effort on shutdown
            }
        }
        attachments.clear();
        applied.clear();
        tabbed.clear();
    }
}
