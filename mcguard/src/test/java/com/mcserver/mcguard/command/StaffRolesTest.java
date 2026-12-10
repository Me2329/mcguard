package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardTestBase;
import com.mcserver.mcguard.compat.spigot.LegacyChatListener;
import com.mcserver.mcguard.staff.StaffRoles;
import org.bukkit.ChatColor;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StaffRolesTest extends McGuardTestBase {

    private static String plain(String s) {
        return ChatColor.stripColor(s);
    }

    @Test
    void defaultRolesExistAndOpsDoNotMatchThemByAccident() {
        StaffRoles roles = plugin.roles();
        assertEquals(5, roles.size());
        assertEquals("owner", roles.list().get(0).id);
        assertEquals("trial-helper", roles.list().get(4).id);
        PlayerMock op = join("JustAnOp");
        op.setOp(true);
        assertNull(roles.of(op), "being op is not a staff role");
        assertEquals("", plugin.chatTag(op));
    }

    @Test
    void groupPermissionAndAssignmentGiveRoles() {
        StaffRoles roles = plugin.roles();
        PlayerMock trial = join("Trialist");
        trial.addAttachment(plugin, "group.trial-helper", true);
        assertEquals("trial-helper", roles.of(trial).id, "LuckPerms-style group membership");
        assertEquals("[Trial Helper] ", plain(plugin.chatTag(trial)));

        PlayerMock mod = join("Moddy");
        mod.addAttachment(plugin, "mcguard.role.helper", true);
        mod.addAttachment(plugin, "group.mod", true);
        assertEquals("mod", roles.of(mod).id, "the highest priority role wins");

        PlayerMock nobody = join("Regular");
        assertTrue(console("mcguard role assign Regular admin"));
        settle();
        assertEquals("admin", roles.of(nobody).id);
        assertNotNull(roles.match(nobody).source);
        assertTrue(console("mcguard role unassign Regular"));
        settle();
        assertNull(roles.of(nobody));
        assertEquals(0, plugin.errors());
    }

    @Test
    void customRolesCanBeCreatedEditedAndDeleted() {
        StaffRoles roles = plugin.roles();
        assertTrue(console("mcguard role create builder 30 &d[Builder]"));
        settle();
        assertNotNull(roles.get("builder"));
        assertTrue(console("mcguard role display builder &5[Master Builder]"));
        assertTrue(console("mcguard role priority builder 45"));
        assertTrue(console("mcguard role group builder builders"));
        settle();
        StaffRoles.Role r = roles.get("builder");
        assertEquals("[Master Builder]", plain(r.tag()));
        assertEquals(45, r.priority);
        assertEquals("builders", r.group);

        PlayerMock b = join("Bob");
        b.addAttachment(plugin, "group.builders", true);
        assertEquals("builder", roles.of(b).id);

        assertTrue(console("mcguard role rename builder architect"));
        settle();
        assertEquals("architect", roles.of(b) == null ? null : roles.get("architect").id);
        assertTrue(console("mcguard role delete architect"));
        settle();
        assertNull(roles.get("architect"));
        assertTrue(console("mcguard role defaults"));
        settle();
        assertEquals(5, roles.size());
        assertEquals(0, plugin.errors());
    }

    @Test
    void chatTagsAreAddedToTheChatFormatAndCanBeTurnedOff() {
        PlayerMock helper = join("Helpy");
        helper.addAttachment(plugin, "group.helper", true);
        LegacyChatListener listener = new LegacyChatListener(plugin);
        AsyncPlayerChatEvent e = new AsyncPlayerChatEvent(false, helper, "hi 100%", Set.of(helper));
        listener.onChatTag(e);
        String line = String.format(e.getFormat(), helper.getDisplayName(), e.getMessage());
        assertEquals("[Helper] <Helpy> hi 100%", plain(line));

        assertTrue(console("mcguard roleconfig chat-tags false"));
        settle();
        AsyncPlayerChatEvent off = new AsyncPlayerChatEvent(false, helper, "hi", Set.of(helper));
        listener.onChatTag(off);
        assertEquals("<%1$s> %2$s", off.getFormat());

        assertTrue(console("mcguard roleconfig chat-tags true"));
        assertTrue(console("mcguard role assign Helpy owner"));
        settle();
        assertEquals("[Owner] ", plain(plugin.chatTag(helper)), "a higher assigned role wins over the group");
        assertEquals(0, plugin.errors());
    }

    @Test
    void rolesSurviveAReloadFromDisk() throws Exception {
        assertTrue(console("mcguard role create media 15 &b[Media]"));
        java.nio.file.Path file = new java.io.File(plugin.getDataFolder(), "roles.yml").toPath();
        long deadline = System.currentTimeMillis() + 10_000L;
        while (!java.nio.file.Files.isRegularFile(file)
                || !java.nio.file.Files.readString(file).contains("media")) {
            assertTrue(System.currentTimeMillis() < deadline, "roles.yml was not written");
            Thread.sleep(5L);
        }
        plugin.roles().load();
        assertNotNull(plugin.roles().get("media"));
        assertEquals("[Media]", plain(plugin.roles().get("media").tag()));
        assertEquals(5 + 1, plugin.roles().size());
    }

    @Test
    void rolesGrantMcGuardAccessAndTabTags() {
        PlayerMock helper = join("Accessy");
        assertTrue(!helper.hasPermission("mcguard.use"), "no access before a role");
        helper.addAttachment(plugin, "group.helper", true);
        plugin.roleSync().refresh(helper);
        assertTrue(helper.hasPermission("mcguard.use"), "helpers get view access");
        assertTrue(helper.hasPermission("mcguard.alerts"));
        assertTrue(!helper.hasPermission("mcguard.admin"));
        assertEquals("view", plugin.roleSync().granted(helper.getUniqueId()));
        assertEquals("[Helper] Accessy", plain(helper.getPlayerListName()));

        assertTrue(console("mcguard role access helper admin"));
        plugin.roleSync().refresh(helper);
        assertTrue(helper.hasPermission("mcguard.admin"));

        assertTrue(console("mcguard role access helper none"));
        assertTrue(console("mcguard roleconfig tab-tags false"));
        plugin.roleSync().refresh(helper);
        assertTrue(!helper.hasPermission("mcguard.admin"), "access is taken away again");
        assertTrue(!helper.hasPermission("mcguard.use"));
        assertEquals("Accessy", plain(helper.getPlayerListName()));
        assertEquals(0, plugin.errors());
    }

    @Test
    @SuppressWarnings("deprecation")
    void joinAndQuitMessagesShowTheRole() {
        PlayerMock mod = join("Modder");
        mod.addAttachment(plugin, "group.mod", true);
        LegacyChatListener listener = new LegacyChatListener(plugin);
        org.bukkit.event.player.PlayerJoinEvent e = new org.bukkit.event.player.PlayerJoinEvent(mod, "Modder joined the game");
        listener.onJoinTag(e);
        assertEquals("[Mod] Modder joined the game", plain(e.getJoinMessage()));
        assertTrue(console("mcguard roleconfig join-tags false"));
        org.bukkit.event.player.PlayerJoinEvent off = new org.bukkit.event.player.PlayerJoinEvent(mod, "Modder joined the game");
        listener.onJoinTag(off);
        assertEquals("Modder joined the game", off.getJoinMessage());
    }
}
