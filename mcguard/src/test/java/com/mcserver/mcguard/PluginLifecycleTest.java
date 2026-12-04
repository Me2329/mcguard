package com.mcserver.mcguard;

import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.io.File;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PluginLifecycleTest extends McGuardTestBase {

    @Test
    void enablesWithoutWarningsOrErrors() {
        assertTrue(plugin.isEnabled());
        assertEquals(0, plugin.errors());
        assertTrue(plugin.configs().warnings().isEmpty(), plugin.configs().warnings().toString());
        assertTrue(plugin.signatures().warnings().isEmpty(), plugin.signatures().warnings().toString());
        assertTrue(plugin.signatures().size() >= 25, "signatures: " + plugin.signatures().size());
        assertTrue(new File(plugin.getDataFolder(), "config.yml").isFile());
    }

    @Test
    void tracksPlayersThatJoinAndForgetsThemOnQuit() {
        PlayerMock p = join("Alice");
        assertNotNull(plugin.players().get(p.getUniqueId()));
        p.disconnect();
        ticks(2);
        assertEquals(null, plugin.players().get(p.getUniqueId()));
        assertEquals(0, plugin.errors());
    }

    @Test
    void reloadsAndDisablesCleanlyWithPlayersOnline() {
        join("Alice");
        join("Bob");
        assertTrue(console("mcguard reload"));
        ticks(40);
        server.getPluginManager().disablePlugin(plugin);
        assertFalse(plugin.isEnabled());
        assertEquals(0, plugin.errors());
    }

    @Test
    void runsTheTimersForAMinuteWithoutErrors() {
        join("Alice");
        join("Bob");
        ticks(20 * 60);
        assertEquals(0, plugin.errors());
    }
}
