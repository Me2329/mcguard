package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.staff.RoleSync;
import com.mcserver.mcguard.staff.StaffRoles;
import com.mcserver.mcguard.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Staff roles (Owner, Admin, Mod, Helper, Trial Helper, ...) and their chat tags. */
final class RoleCommands {

    private RoleCommands() { }

    static final Arg ROLE = Arg.dynamic("role", (p, s) -> p.roles() == null ? List.of() : p.roles().ids());
    static final Arg ASSIGNED = Arg.dynamic("player", (p, s) -> {
        List<String> out = new ArrayList<>();
        if (p.roles() == null) return out;
        for (UUID id : p.roles().assignments().keySet()) out.add(p.roles().assignedName(id));
        return out;
    });

    static void register(McGuardCommand cmd, McGuardPlugin plugin) {
        String cat = "roles";

        cmd.add(cat, "role list", "", Sub.Level.VIEW, "Lists the staff roles, highest first", c -> {
            StaffRoles roles = plugin.roles();
            c.header("Staff roles (" + roles.size() + ")");
            if (roles.size() == 0) c.line("No roles. Add one with /mcguard role create <id> <priority> <display>.");
            for (StaffRoles.Role r : roles.list()) {
                c.line(r.tag() + Text.color(" &7" + r.id + " &8| &7priority &f" + r.priority
                        + " &8| &7group &f" + (r.group == null ? "none" : r.group) + " &8| &7access &f" + r.access));
            }
        });

        cmd.add(cat, "role info", "<role>", Sub.Level.VIEW, "Shows one role: tag, priority, group, permission and who has it", c -> {
            StaffRoles.Role r = role(c, 0);
            c.header("Role " + r.id);
            c.kv("Tag", r.tag());
            c.kv("Display text", r.display.replace('§', '&'));
            c.kv("Priority", r.priority);
            c.kv("Group", r.group == null ? "none" : r.group + " (permission group." + r.group + ")");
            c.kv("Permission", r.permission());
            c.kv("McGuard access", r.access + (r.access.equals("none") ? "" : " (" + String.join(", ", RoleSync.nodes(r.access)) + ")"));
            int online = 0;
            for (Player p : Bukkit.getOnlinePlayers()) {
                StaffRoles.Role pr = plugin.roles().of(p);
                if (pr != null && pr.id.equals(r.id)) online++;
            }
            int assigned = 0;
            for (String v : plugin.roles().assignments().values()) if (v.equals(r.id)) assigned++;
            c.kv("Online with this role", online);
            c.kv("Assigned by command", assigned);
        }, ROLE);

        cmd.add(cat, "role of", "[player]", Sub.Level.VIEW, "Shows a player's staff role and where it comes from", c -> {
            Player p = c.selfOr(0);
            StaffRoles.Match m = plugin.roles().match(p);
            if (m == null) {
                c.ok(p.getName() + " has no staff role.");
                return;
            }
            c.header(p.getName());
            c.kv("Role", m.role.tag() + Text.color(" &8(" + m.role.id + ")"));
            c.kv("From", m.source);
            c.kv("McGuard access granted", plugin.roleSync().granted(p.getUniqueId()));
            c.kv("Chat preview", plugin.chatTag(p).isEmpty() ? "chat tags are off" : plugin.chatTag(p) + "<" + p.getName() + "> hello");
        }, Arg.PLAYER);

        cmd.add(cat, "role online", "", Sub.Level.VIEW, "Online staff grouped by role", c -> {
            Map<String, List<String>> by = new LinkedHashMap<>();
            for (StaffRoles.Role r : plugin.roles().list()) by.put(r.id, new ArrayList<>());
            for (Player p : Bukkit.getOnlinePlayers()) {
                StaffRoles.Role r = plugin.roles().of(p);
                if (r != null) by.computeIfAbsent(r.id, k -> new ArrayList<>()).add(p.getName());
            }
            c.header("Online staff by role");
            int n = 0;
            for (Map.Entry<String, List<String>> e : by.entrySet()) {
                if (e.getValue().isEmpty()) continue;
                StaffRoles.Role r = plugin.roles().get(e.getKey());
                n += e.getValue().size();
                c.line((r == null ? e.getKey() : r.tag()) + Text.color(" &f" + String.join("&7, &f", e.getValue())));
            }
            if (n == 0) c.line("No staff with a role is online.");
        });

        cmd.add(cat, "role preview", "<role> [message]", Sub.Level.VIEW, "Shows how a role's tag looks in chat", c -> {
            StaffRoles.Role r = role(c, 0);
            String msg = Text.sanitize(c.rest(1, "Hello everyone!"), 128);
            String format = plugin.settings().roleChatFormat;
            c.raw(Text.color(format.replace("{tag}", r.display + "&r")) + "<" + c.by() + "> " + msg);
        }, ROLE, Arg.TEXT);

        cmd.add(cat, "role assigned", "", Sub.Level.VIEW, "Players given a role with /mcguard role assign", c -> {
            Map<UUID, String> a = plugin.roles().assignments();
            c.header("Assigned roles (" + a.size() + ")");
            if (a.isEmpty()) c.line("Nobody. Roles can also come from LuckPerms groups or mcguard.role.<id>.");
            for (Map.Entry<UUID, String> e : a.entrySet()) {
                StaffRoles.Role r = plugin.roles().get(e.getValue());
                c.line(Text.color("&f" + plugin.roles().assignedName(e.getKey()) + " &8- ")
                        + (r == null ? e.getValue() : r.tag()));
            }
        });

        cmd.add(cat, "role assign", "<player> <role>", Sub.Level.ADMIN, "Gives an online player a role (stored in roles.yml)", c -> {
            Player p = c.player(0);
            StaffRoles.Role r = role(c, 1);
            plugin.roles().assign(p.getUniqueId(), p.getName(), r.id);
            c.ok(p.getName() + " is now " + r.tag() + Text.color("&7."));
        }, Arg.PLAYER, ROLE);

        cmd.add(cat, "role unassign", "<player>", Sub.Level.ADMIN, "Removes a role given with /mcguard role assign", c -> {
            String name = c.req(0, "player name");
            UUID id = null;
            Player online = Bukkit.getPlayerExact(name);
            if (online != null) id = online.getUniqueId();
            if (id == null || !plugin.roles().assignments().containsKey(id)) {
                for (UUID u : plugin.roles().assignments().keySet()) {
                    if (plugin.roles().assignedName(u).equalsIgnoreCase(name)) id = u;
                }
            }
            if (id == null || !plugin.roles().unassign(id)) throw Ctx.error(name + " has no role assigned by command.");
            c.ok("Removed the assigned role from " + name + ".");
        }, ASSIGNED);

        cmd.add(cat, "role create", "<id> <priority> <display>", Sub.Level.ADMIN, "Creates a role, e.g. role create trial-mod 50 &d[Trial Mod]", c -> {
            String id = c.req(0, "role id");
            int priority = c.integer(1, 0, 1000);
            String display = c.rest(2, null);
            if (display == null) throw c.usage("missing display text, e.g. &d[Trial Mod]");
            StaffRoles.Role r = plugin.roles().create(id, priority, display);
            c.ok("Created " + r.tag() + Text.color("&7 (" + r.id + "). Members of group " + r.group
                    + " or players with " + r.permission() + " get it."));
        }, Arg.of("id", "trial-mod", "builder", "developer", "media"), Arg.of("priority", "10", "30", "50", "70", "90"), Arg.TEXT);

        cmd.add(cat, "role delete", "<role>", Sub.Level.ADMIN, "Deletes a role and its command assignments", c -> {
            StaffRoles.Role r = role(c, 0);
            plugin.roles().delete(r.id);
            c.ok("Deleted role " + r.id + ".");
        }, ROLE);

        cmd.add(cat, "role display", "<role> <display>", Sub.Level.ADMIN, "Changes a role's tag text (& colour codes)", c -> {
            StaffRoles.Role r = role(c, 0);
            String display = c.rest(1, null);
            if (display == null) throw c.usage("missing display text");
            r = plugin.roles().display(r.id, display);
            c.ok("Role " + r.id + " now shows as " + r.tag() + Text.color("&7."));
        }, ROLE, Arg.TEXT);

        cmd.add(cat, "role priority", "<role> <priority>", Sub.Level.ADMIN, "Sets which role wins when a player has several (higher wins)", c -> {
            StaffRoles.Role r = plugin.roles().priority(role(c, 0).id, c.integer(1, 0, 1000));
            c.ok("Role " + r.id + " priority is " + r.priority + ".");
        }, ROLE, Arg.of("priority", "10", "20", "40", "60", "80", "100"));

        cmd.add(cat, "role group", "<role> <group|none>", Sub.Level.ADMIN, "Links a role to a permission group (LuckPerms group name)", c -> {
            StaffRoles.Role r = plugin.roles().group(role(c, 0).id, c.req(1, "group name"));
            c.ok("Role " + r.id + (r.group == null ? " is no longer linked to a group." : " now matches group " + r.group + "."));
        }, ROLE, Arg.of("group", "none", "trial-helper", "helper", "mod", "admin", "owner"));

        cmd.add(cat, "role access", "<role> <none|view|staff|admin>", Sub.Level.ADMIN,
                "Sets the McGuard access a role grants (view = alerts + view commands)", c -> {
            StaffRoles.Role r = plugin.roles().access(role(c, 0).id, c.req(1, "access level"));
            c.ok("Role " + r.id + " now grants " + r.access + " access.");
        }, ROLE, Arg.of("access", "none", "view", "staff", "admin"));

        cmd.add(cat, "role refresh", "", Sub.Level.ADMIN, "Re-applies everyone's role now (after LuckPerms changes)", c -> {
            plugin.roleSync().clearAll();
            plugin.roleSync().refreshAll();
            c.ok("Re-applied roles for " + Bukkit.getOnlinePlayers().size() + " online player(s).");
        });

        cmd.add(cat, "role rename", "<role> <new-id>", Sub.Level.ADMIN, "Renames a role id (keeps assignments)", c -> {
            StaffRoles.Role r = plugin.roles().rename(role(c, 0).id, c.req(1, "new id"));
            c.ok("Role is now " + r.id + " (permission " + r.permission() + ").");
        }, ROLE, Arg.of("new-id", "trial-helper", "helper", "moderator"));

        cmd.add(cat, "role defaults", "", Sub.Level.ADMIN, "Restores the default roles (Owner, Admin, Mod, Helper, Trial Helper)", c -> {
            plugin.roles().resetDefaults();
            c.ok("Restored " + plugin.roles().size() + " default roles.");
        });

        cmd.add(cat, "role reload", "", Sub.Level.ADMIN, "Reloads roles.yml", c -> {
            plugin.roles().load();
            List<String> w = plugin.roles().warnings();
            if (w.isEmpty()) c.ok("Reloaded " + plugin.roles().size() + " roles.");
            else {
                c.send("&eReloaded with " + w.size() + " warning(s):");
                for (String s : w) c.line(s);
            }
        });

        Common.setting(cmd, plugin, cat, "roleconfig enabled", "staff-roles.enabled", Arg.BOOL, "Turns staff roles on or off");
        Common.setting(cmd, plugin, cat, "roleconfig chat-tags", "staff-roles.chat-tags", Arg.BOOL,
                "Shows the role tag in front of staff messages in public chat");
        Common.setting(cmd, plugin, cat, "roleconfig staff-chat-tags", "staff-roles.staff-chat-tags", Arg.BOOL,
                "Shows role tags in /mcguard staffchat and /mcguard staff");
        Common.setting(cmd, plugin, cat, "roleconfig grant-access", "staff-roles.grant-access", Arg.BOOL,
                "Gives each role the McGuard access set with /mcguard role access");
        Common.setting(cmd, plugin, cat, "roleconfig tab-tags", "staff-roles.tab-tags", Arg.BOOL,
                "Shows role tags in the tab list");
        Common.setting(cmd, plugin, cat, "roleconfig join-tags", "staff-roles.join-tags", Arg.BOOL,
                "Shows role tags in join and quit messages");
        Common.setting(cmd, plugin, cat, "roleconfig chat-format", "staff-roles.chat-format", Arg.of("format", "{tag}", "&8»&r {tag}"),
                "Where the tag goes in public chat; {tag} is the role's text");
    }

    private static StaffRoles.Role role(Ctx c, int i) {
        String id = c.req(i, "role").toLowerCase(Locale.ROOT);
        StaffRoles.Role r = c.plugin.roles().get(id);
        if (r == null) throw Ctx.error("Unknown role '" + id + "'. Roles: " + String.join(", ", c.plugin.roles().ids()));
        return r;
    }

    /** Role tag for McGuard's own staff messages, or "" when off or no role. */
    static String staffTag(McGuardPlugin plugin, Player p) {
        if (p == null || !plugin.settings().rolesEnabled || !plugin.settings().roleStaffChatTags) return "";
        StaffRoles.Role r = plugin.roles().of(p);
        return r == null ? "" : r.tag() + " ";
    }
}
