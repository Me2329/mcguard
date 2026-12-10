package com.mcserver.mcguard.staff;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginManager;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Staff roles (Owner, Admin, Mod, Helper, Trial Helper, ...) stored in roles.yml.
 *
 * <p>A player has a role when it was assigned with {@code /mcguard role assign},
 * when they have the permission {@code mcguard.role.<id>}, or when they are in the
 * role's permission group (LuckPerms and most permission plugins grant
 * {@code group.<name>} to group members). The highest priority match wins.
 *
 * <p>Role permissions are registered with default FALSE so operators do not
 * silently match every role. Reads are lock-free (copy-on-write snapshots)
 * because chat events arrive on async threads.
 */
public final class StaffRoles {

    public static final String PERM_PREFIX = "mcguard.role.";
    private static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final Pattern GROUP = Pattern.compile("[A-Za-z0-9_.-]{1,48}");
    private static final int MAX_DISPLAY = 64;
    /** Access levels a role can grant, lowest first. */
    public static final List<String> ACCESS = List.of("none", "view", "staff", "admin");

    /** One role. Immutable; edits replace the instance. */
    public static final class Role {
        public final String id;
        public final String display;
        public final String group;
        public final int priority;
        /** McGuard access this role grants: none, view, staff or admin. */
        public final String access;

        Role(String id, String display, String group, int priority, String access) {
            this.id = id;
            this.display = display;
            this.group = group;
            this.priority = priority;
            this.access = access;
        }

        Role with(String display, String group, int priority, String access) {
            return new Role(id, display, group, priority, access);
        }

        /** The coloured tag, e.g. "§e[Trial Helper]". */
        public String tag() {
            return Text.color(display);
        }

        public String permission() {
            return PERM_PREFIX + id;
        }
    }

    /** A player's role and why they have it. */
    public static final class Match {
        public final Role role;
        public final String source;

        Match(Role role, String source) {
            this.role = role;
            this.source = source;
        }
    }

    private final McGuardPlugin plugin;
    private final File file;
    private volatile Map<String, Role> roles = Collections.emptyMap();
    private volatile Map<UUID, String> assigned = Collections.emptyMap();
    private volatile Map<UUID, String> assignedNames = Collections.emptyMap();
    private final List<String> warnings = new ArrayList<>();

    public StaffRoles(McGuardPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "roles.yml");
    }

    // ------------------------------------------------------------------ storage

    public synchronized void load() {
        warnings.clear();
        Map<String, Role> r = new LinkedHashMap<>();
        Map<UUID, String> a = new LinkedHashMap<>();
        Map<UUID, String> n = new LinkedHashMap<>();
        if (!file.isFile()) {
            for (Role role : defaults()) r.put(role.id, role);
            roles = Collections.unmodifiableMap(r);
            assigned = Collections.emptyMap();
            assignedNames = Collections.emptyMap();
            registerPermissions();
            save();
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection rs = y.getConfigurationSection("roles");
        if (rs != null) {
            for (String k : rs.getKeys(false)) {
                String id = k.toLowerCase(Locale.ROOT);
                if (!ID.matcher(id).matches()) {
                    warnings.add("role '" + k + "' skipped: ids use a-z, 0-9, - and _ only");
                    continue;
                }
                String display = clip(rs.getString(k + ".display", "&7[" + k + "]"));
                String group = rs.getString(k + ".group", id);
                if (group != null && (group.isEmpty() || group.equalsIgnoreCase("none"))) group = null;
                if (group != null && !GROUP.matcher(group).matches()) {
                    warnings.add("role '" + k + "': bad group name '" + group + "' ignored");
                    group = null;
                }
                int priority = Math.max(0, Math.min(1000, rs.getInt(k + ".priority", 0)));
                String fallback = "none";
                for (Role d : defaults()) if (d.id.equals(id)) fallback = d.access;
                String access = rs.getString(k + ".access", fallback).toLowerCase(Locale.ROOT);
                if (!ACCESS.contains(access)) {
                    warnings.add("role '" + k + "': access must be one of " + ACCESS + ", not '" + access + "'");
                    access = "none";
                }
                r.put(id, new Role(id, display, group == null ? null : group.toLowerCase(Locale.ROOT), priority, access));
            }
        }
        ConfigurationSection as = y.getConfigurationSection("assigned");
        if (as != null) {
            for (String k : as.getKeys(false)) {
                try {
                    UUID id = UUID.fromString(k);
                    String role = as.getString(k + ".role");
                    if (role == null) continue;
                    a.put(id, role.toLowerCase(Locale.ROOT));
                    n.put(id, as.getString(k + ".name", "?"));
                } catch (IllegalArgumentException e) {
                    warnings.add("assigned entry '" + k + "' is not a UUID");
                }
            }
        }
        roles = Collections.unmodifiableMap(r);
        assigned = Collections.unmodifiableMap(a);
        assignedNames = Collections.unmodifiableMap(n);
        registerPermissions();
    }

    public synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().header("McGuard staff roles. Edit in-game with /mcguard role ...\n"
                + "A player gets a role from /mcguard role assign, the permission mcguard.role.<id>,\n"
                + "or membership of the role's group (LuckPerms: group.<name>). Highest priority wins.");
        for (Role r : roles.values()) {
            y.set("roles." + r.id + ".display", r.display);
            y.set("roles." + r.id + ".group", r.group == null ? "none" : r.group);
            y.set("roles." + r.id + ".priority", r.priority);
            y.set("roles." + r.id + ".access", r.access);
        }
        for (Map.Entry<UUID, String> e : assigned.entrySet()) {
            y.set("assigned." + e.getKey() + ".role", e.getValue());
            y.set("assigned." + e.getKey() + ".name", assignedNames.getOrDefault(e.getKey(), "?"));
        }
        final String data = y.saveToString();
        final File target = file;
        plugin.io(() -> write(target, data));
        RoleSync sync = plugin.roleSync();
        if (sync != null) sync.refreshAll();
    }

    private static void write(File target, String data) {
        try {
            File parent = target.getParentFile();
            if (parent != null) parent.mkdirs();
            File tmp = new File(target.getPath() + ".tmp");
            java.nio.file.Files.write(tmp.toPath(), data.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            java.nio.file.Files.move(tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Bukkit.getLogger().warning("[McGuard] could not save roles.yml: " + e.getMessage());
        }
    }

    public synchronized List<String> warnings() {
        return new ArrayList<>(warnings);
    }

    private static List<Role> defaults() {
        List<Role> l = new ArrayList<>();
        l.add(new Role("owner", "&4&l[Owner]", "owner", 100, "admin"));
        l.add(new Role("admin", "&c[Admin]", "admin", 80, "admin"));
        l.add(new Role("mod", "&9[Mod]", "mod", 60, "staff"));
        l.add(new Role("helper", "&a[Helper]", "helper", 40, "view"));
        l.add(new Role("trial-helper", "&e[Trial Helper]", "trial-helper", 20, "view"));
        return l;
    }

    private void registerPermissions() {
        PluginManager pm;
        try {
            pm = Bukkit.getPluginManager();
        } catch (RuntimeException e) {
            return;
        }
        if (pm == null) return;
        for (Role r : roles.values()) {
            register(pm, r.permission());
            if (r.group != null) register(pm, "group." + r.group);
        }
    }

    private static void register(PluginManager pm, String node) {
        try {
            if (pm.getPermission(node) == null) pm.addPermission(new Permission(node, PermissionDefault.FALSE));
        } catch (IllegalArgumentException ignored) {
            // registered concurrently by another plugin
        }
    }

    // ------------------------------------------------------------------ queries

    public List<Role> list() {
        List<Role> l = new ArrayList<>(roles.values());
        l.sort(Comparator.comparingInt((Role r) -> r.priority).reversed().thenComparing(r -> r.id));
        return l;
    }

    public List<String> ids() {
        List<String> l = new ArrayList<>();
        for (Role r : list()) l.add(r.id);
        return l;
    }

    public Role get(String id) {
        return id == null ? null : roles.get(id.toLowerCase(Locale.ROOT));
    }

    public int size() {
        return roles.size();
    }

    /** Manual assignments: player UUID to role id. */
    public Map<UUID, String> assignments() {
        return assigned;
    }

    public String assignedName(UUID id) {
        return assignedNames.getOrDefault(id, "?");
    }

    /** The player's highest role, or null. */
    public Role of(Player p) {
        Match m = match(p);
        return m == null ? null : m.role;
    }

    public Match match(Player p) {
        if (p == null) return null;
        String manual = assigned.get(p.getUniqueId());
        Role best = manual == null ? null : roles.get(manual);
        String source = best == null ? null : "assigned with /mcguard role assign";
        for (Role r : roles.values()) {
            if (best != null && r.priority <= best.priority) continue;
            if (p.hasPermission(r.permission())) {
                best = r;
                source = "permission " + r.permission();
            } else if (r.group != null && p.hasPermission("group." + r.group)) {
                best = r;
                source = "group " + r.group;
            }
        }
        return best == null ? null : new Match(best, source);
    }

    /** The coloured chat tag for a player, or "" when they have no role. */
    public String tag(Player p) {
        Role r = of(p);
        return r == null ? "" : r.tag();
    }

    // ------------------------------------------------------------------ edits

    public static String validId(String raw) {
        String id = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        if (!ID.matcher(id).matches()) {
            throw new IllegalArgumentException("Role ids use a-z, 0-9, - and _ (max 32), e.g. trial-helper.");
        }
        return id;
    }

    private static String clip(String display) {
        String d = display == null ? "" : display.replace('\n', ' ').replace('\r', ' ');
        return d.length() > MAX_DISPLAY ? d.substring(0, MAX_DISPLAY) : d;
    }

    private Role require(String id) {
        Role r = get(id);
        if (r == null) throw new IllegalArgumentException("Unknown role '" + id + "'. Roles: " + String.join(", ", ids()));
        return r;
    }

    private void put(Role r) {
        Map<String, Role> m = new LinkedHashMap<>(roles);
        m.put(r.id, r);
        roles = Collections.unmodifiableMap(m);
        registerPermissions();
        save();
    }

    public synchronized Role create(String rawId, int priority, String display) {
        String id = validId(rawId);
        if (roles.containsKey(id)) throw new IllegalArgumentException("Role '" + id + "' already exists.");
        if (roles.size() >= 64) throw new IllegalArgumentException("At most 64 roles.");
        Role r = new Role(id, clip(display), id, Math.max(0, Math.min(1000, priority)), "none");
        put(r);
        return r;
    }

    public synchronized void delete(String id) {
        Role r = require(id);
        Map<String, Role> m = new LinkedHashMap<>(roles);
        m.remove(r.id);
        roles = Collections.unmodifiableMap(m);
        Map<UUID, String> a = new LinkedHashMap<>(assigned);
        Map<UUID, String> n = new LinkedHashMap<>(assignedNames);
        a.entrySet().removeIf(e -> {
            boolean gone = e.getValue().equals(r.id);
            if (gone) n.remove(e.getKey());
            return gone;
        });
        assigned = Collections.unmodifiableMap(a);
        assignedNames = Collections.unmodifiableMap(n);
        save();
    }

    public synchronized Role display(String id, String display) {
        Role r = require(id);
        Role nr = r.with(clip(display), r.group, r.priority, r.access);
        put(nr);
        return nr;
    }

    public synchronized Role priority(String id, int priority) {
        Role r = require(id);
        Role nr = r.with(r.display, r.group, Math.max(0, Math.min(1000, priority)), r.access);
        put(nr);
        return nr;
    }

    public synchronized Role group(String id, String group) {
        Role r = require(id);
        String g = group == null || group.equalsIgnoreCase("none") ? null : group;
        if (g != null && !GROUP.matcher(g).matches()) throw new IllegalArgumentException("Bad group name: " + group);
        Role nr = r.with(r.display, g == null ? null : g.toLowerCase(Locale.ROOT), r.priority, r.access);
        put(nr);
        return nr;
    }

    public synchronized Role access(String id, String access) {
        Role r = require(id);
        String a = access == null ? "" : access.toLowerCase(Locale.ROOT);
        if (!ACCESS.contains(a)) throw new IllegalArgumentException("Access must be one of " + String.join(", ", ACCESS) + ".");
        Role nr = r.with(r.display, r.group, r.priority, a);
        put(nr);
        return nr;
    }

    /** "name" or "[Tag] name" when that player is online and has a role. */
    public String tagged(String name) {
        if (name == null) return "McGuard";
        Player p = Bukkit.getPlayerExact(name);
        Role r = p == null ? null : of(p);
        return r == null ? name : r.tag() + Text.color("&r ") + name;
    }

    public synchronized Role rename(String id, String newId) {
        Role r = require(id);
        String nid = validId(newId);
        if (roles.containsKey(nid)) throw new IllegalArgumentException("Role '" + nid + "' already exists.");
        Map<String, Role> m = new LinkedHashMap<>();
        Role nr = new Role(nid, r.display, r.group, r.priority, r.access);
        for (Role x : roles.values()) m.put(x.id.equals(r.id) ? nid : x.id, x.id.equals(r.id) ? nr : x);
        roles = Collections.unmodifiableMap(m);
        Map<UUID, String> a = new LinkedHashMap<>(assigned);
        a.replaceAll((k, v) -> v.equals(r.id) ? nid : v);
        assigned = Collections.unmodifiableMap(a);
        registerPermissions();
        save();
        return nr;
    }

    public synchronized void assign(UUID player, String name, String id) {
        Role r = require(id);
        Map<UUID, String> a = new LinkedHashMap<>(assigned);
        Map<UUID, String> n = new LinkedHashMap<>(assignedNames);
        a.put(player, r.id);
        n.put(player, name);
        assigned = Collections.unmodifiableMap(a);
        assignedNames = Collections.unmodifiableMap(n);
        save();
    }

    public synchronized boolean unassign(UUID player) {
        if (!assigned.containsKey(player)) return false;
        Map<UUID, String> a = new LinkedHashMap<>(assigned);
        Map<UUID, String> n = new LinkedHashMap<>(assignedNames);
        a.remove(player);
        n.remove(player);
        assigned = Collections.unmodifiableMap(a);
        assignedNames = Collections.unmodifiableMap(n);
        save();
        return true;
    }

    public synchronized void resetDefaults() {
        Map<String, Role> r = new LinkedHashMap<>();
        for (Role role : defaults()) r.put(role.id, role);
        roles = Collections.unmodifiableMap(r);
        Map<UUID, String> a = new LinkedHashMap<>(assigned);
        Map<UUID, String> n = new LinkedHashMap<>(assignedNames);
        a.entrySet().removeIf(e -> {
            boolean gone = !r.containsKey(e.getValue());
            if (gone) n.remove(e.getKey());
            return gone;
        });
        assigned = Collections.unmodifiableMap(a);
        assignedNames = Collections.unmodifiableMap(n);
        registerPermissions();
        save();
    }
}
