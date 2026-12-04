package com.mcserver.mcguard.config;

import com.mcserver.mcguard.McGuardTestBase;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.check.FloodType;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigManagerTest extends McGuardTestBase {

    @Test
    void booleansForgiveTypos() {
        for (String t : List.of("true", "on", "yes", "enable", "allow", "ture", "treu", "TRUE")) {
            assertEquals(Boolean.TRUE, ConfigManager.parseBool(t), t);
        }
        for (String f : List.of("false", "off", "no", "disable", "deny", "flase", "fasle", "fals", "FLASE")) {
            assertEquals(Boolean.FALSE, ConfigManager.parseBool(f), f);
        }
        assertNull(ConfigManager.parseBool("maybe"));
    }

    @Test
    void setKeepsTypesAndRejectsBadValues() {
        ConfigManager c = plugin.configs();
        assertEquals("8.0", c.set("alerts.min-vl", "8"));
        assertEquals(8.0, plugin.settings().alertMinVl, 1e-9);
        c.set("checks.speed.enabled", "flase");
        assertFalse(plugin.settings().check(CheckType.SPEED).enabled);
        c.set("checks.reach.margin", "0,35");
        assertEquals(0.35, plugin.settings().check(CheckType.REACH).num("margin", 0), 1e-9);
        assertThrows(IllegalArgumentException.class, () -> c.set("mode", "chaos"));
        assertThrows(IllegalArgumentException.class, () -> c.set("checks.reach.weight", "500"));
        assertThrows(IllegalArgumentException.class, () -> c.set("alerts.cooldown-ms", "soon"));
        assertThrows(IllegalArgumentException.class, () -> c.set("checks.killaura.punish", "explode"));
        assertThrows(IllegalArgumentException.class, () -> c.set("webhook.url", "http://insecure.example"));
        assertTrue(c.reset("alerts.min-vl"));
        assertEquals(5.0, plugin.settings().alertMinVl, 1e-9);
    }

    @Test
    void bundledConfigCoversEveryCheckWithTypedDefaults() throws Exception {
        YamlConfiguration y = new YamlConfiguration();
        try (InputStream in = plugin.getResource("config.yml")) {
            assertNotNull(in);
            try (Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                y.load(r);
            }
        }
        assertEquals(2, y.getInt("config-version"));
        for (CheckType t : CheckType.values()) {
            String base = "checks." + t.id;
            assertTrue(y.isConfigurationSection(base), base);
            // decimals must stay decimals so /mcguard check set keeps fractions
            assertInstanceOf(Double.class, y.get(base + ".weight"), base);
            assertEquals(t.defaultWeight, y.getDouble(base + ".weight"), 1e-9, base);
            assertInstanceOf(Double.class, y.get(base + ".sensitivity"), base);
            assertTrue(ConfigManager.validPunish(y.getString(base + ".punish")), base);
        }
        for (FloodType f : FloodType.values()) {
            assertEquals(f.defaultLimit, y.getInt("checks.flood.limits." + f.id()), f.id());
        }
        for (String target : Settings.TARGETS) {
            assertEquals(Settings.defaultApplies(target), y.getBoolean("applies-to." + target), target);
        }
    }

    @Test
    void migratesAVersion1Config() throws Exception {
        File file = new File(plugin.getDataFolder(), "config.yml");
        String old = "general:\n  enabled: true\n  exemptOps: true\n  joinGraceMs: 7000\n"
                + "combat:\n  maxCps: 25\n  maxSurvivalReach: 3.4\n"
                + "movement:\n  maxAirTicks: 40\n"
                + "world:\n  maxOreRatio: 0.3\n";
        Files.write(file.toPath(), old.getBytes(StandardCharsets.UTF_8));
        plugin.configs().load();
        Settings s = plugin.settings();
        assertEquals(Boolean.FALSE, s.appliesTo.get("ops"));
        assertEquals(7000L, s.graceJoin);
        assertEquals(25.0, s.check(CheckType.AUTOCLICKER).num("max-cps", 0), 1e-9);
        assertEquals(4, s.check(CheckType.FLIGHT).integer("hover-checks", 0));
        assertEquals(0.3, s.check(CheckType.XRAY).num("max-ratio", 0), 1e-9);
        assertTrue(new File(plugin.getDataFolder(), "config-1.0.yml").isFile());
        assertTrue(plugin.configs().warnings().stream().anyMatch(w -> w.contains("Migrated")));
        assertEquals(2, ((Number) plugin.configs().get("config-version")).intValue());
    }

    @Test
    void presetsAndProfilesRoundTrip() {
        assertTrue(console("mcguard preset strict"));
        assertEquals(Mode.STRICT, plugin.settings().mode);
        assertTrue(console("mcguard profile save tournament"));
        assertTrue(console("mcguard preset default"));
        assertEquals(Mode.BALANCED, plugin.settings().mode);
        assertTrue(console("mcguard profile load tournament"));
        assertEquals(Mode.STRICT, plugin.settings().mode);
        assertEquals(0, plugin.errors());
    }
}
