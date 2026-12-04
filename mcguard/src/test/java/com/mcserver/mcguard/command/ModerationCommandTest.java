package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardTestBase;
import com.mcserver.mcguard.data.PlayerData;
import org.bukkit.Location;
import org.bukkit.event.player.PlayerMoveEvent;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModerationCommandTest extends McGuardTestBase {

    @Test
    void freezeBlocksMovementUntilUnfrozen() {
        PlayerMock p = join("Suspect");
        PlayerData d = plugin.players().get(p.getUniqueId());
        assertTrue(console("mcguard freeze Suspect screenshare"));
        ticks(2);
        assertTrue(d.frozen);
        Location start = p.getLocation().clone();
        PlayerMoveEvent move = p.simulatePlayerMove(start.clone().add(3, 0, 0));
        assertEquals(start.getX(), move.getTo().getX(), 1e-9, "frozen players are held in place");
        // a freeze holds even while the checks are switched off
        assertTrue(console("mcguard disable"));
        Location before = p.getLocation().clone();
        move = p.simulatePlayerMove(before.clone().add(0, 0, 3));
        assertEquals(before.getZ(), move.getTo().getZ(), 1e-9);
        assertTrue(console("mcguard enable"));
        assertTrue(console("mcguard unfreeze Suspect"));
        ticks(2);
        assertFalse(d.frozen);
        assertEquals(0, plugin.errors());
    }

    @Test
    void mutesBlockChatAndSurviveARelog() {
        PlayerMock p = join("Chatter");
        assertTrue(console("mcguard mute Chatter 10m spamming"));
        ticks(2);
        PlayerData d = plugin.players().get(p.getUniqueId());
        assertTrue(d.mutedUntil > System.currentTimeMillis());
        assertTrue(plugin.playerChecks().onChat(p, "hello"), "muted chat is blocked");
        assertTrue(plugin.playerChecks().onCommand(p, "/msg Someone hi"), "private messages are blocked too");
        assertFalse(plugin.playerChecks().onCommand(p, "/spawn"), "other commands still work");

        p.disconnect();
        ticks(2);
        assertTrue(p.reconnect());
        ticks(2);
        PlayerData d2 = plugin.players().get(p.getUniqueId());
        assertTrue(d2.mutedUntil > System.currentTimeMillis(), "the mute is restored from the player record");
        assertEquals("spamming", d2.muteReason);

        assertTrue(console("mcguard unmute Chatter"));
        ticks(2);
        assertEquals(0L, d2.mutedUntil);
        assertEquals(0, plugin.errors());
    }

    @Test
    void ipBanOfAProxyAddressIsRefused() {
        PlayerMock p = join("Proxied");
        p.setAddress(new java.net.InetSocketAddress("127.0.0.1", 40000));
        plugin.players().get(p.getUniqueId()).ip = "127.0.0.1";
        assertTrue(console("mcguard ipban Proxied"));
        ticks(2);
        assertTrue(plugin.bans().list().isEmpty(), "no ban may be created for a shared proxy address");
        assertTrue(p.isOnline());
    }
}
