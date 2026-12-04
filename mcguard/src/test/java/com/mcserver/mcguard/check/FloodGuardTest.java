package com.mcserver.mcguard.check;

import com.mcserver.mcguard.McGuardTestBase;
import com.mcserver.mcguard.data.PlayerData;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Packet floods used by crash/lag clients are caught live and the sender is kicked. */
class FloodGuardTest extends McGuardTestBase {

    private void swing(PlayerMock p, int times) {
        for (int i = 0; i < times; i++) {
            server.getPluginManager().callEvent(new PlayerAnimationEvent(p, PlayerAnimationType.ARM_SWING));
        }
    }

    @Test
    void animationFloodIsFlaggedAndKicked() {
        PlayerMock p = join("Spammer");
        PlayerData d = plugin.players().get(p.getUniqueId());
        swing(p, 400);
        ticks(2);
        assertTrue(d.vl(CheckType.FLOOD) > 0.0, "flood VL");
        assertFalse(p.isOnline(), "a client sending 400 swings per second is kicked");
        assertEquals(0, plugin.errors());
    }

    @Test
    void normalClickingIsNotAFlood() {
        PlayerMock p = join("Clicker");
        PlayerData d = plugin.players().get(p.getUniqueId());
        swing(p, 12);
        ticks(2);
        assertEquals(0.0, d.vl(CheckType.FLOOD), 1e-9);
        assertTrue(p.isOnline());
    }

    @Test
    void limitsAreConfigurable() {
        assertTrue(console("mcguard flood limit animation 500"));
        PlayerMock p = join("FastClicker");
        PlayerData d = plugin.players().get(p.getUniqueId());
        swing(p, 400);
        ticks(2);
        assertEquals(0.0, d.vl(CheckType.FLOOD), 1e-9);
        assertTrue(p.isOnline());
    }
}
