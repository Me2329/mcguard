package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardTestBase;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.data.PlayerData;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppliesToCommandTest extends McGuardTestBase {

    @Test
    void appliesToOpFlaseExemptsOperators() {
        PlayerMock op = join("Operator");
        op.setOp(true);
        PlayerMock normal = join("Normal");

        assertTrue(console("mcguard applies to OP flase"));

        assertEquals(Boolean.FALSE, plugin.settings().appliesTo.get("ops"));
        assertEquals(Boolean.FALSE, plugin.configs().get("applies-to.ops"));
        PlayerData od = plugin.players().get(op.getUniqueId());
        PlayerData nd = plugin.players().get(normal.getUniqueId());
        assertFalse(plugin.violations().applies(op, od, CheckType.SPEED));
        assertTrue(plugin.violations().applies(normal, nd, CheckType.SPEED));

        assertTrue(console("mcguard applies to ops ture"));
        assertEquals(Boolean.TRUE, plugin.settings().appliesTo.get("ops"));
        assertTrue(plugin.violations().applies(op, od, CheckType.SPEED));
    }

    @Test
    void perCheckOverrideLeavesTheGlobalTargetAlone() {
        assertTrue(console("mcguard applies to ops false reach"));
        assertEquals(Boolean.FALSE, plugin.settings().check(CheckType.REACH).appliesTo.get("ops"));
        assertEquals(Boolean.TRUE, plugin.settings().appliesTo.get("ops"));
        assertNull(plugin.settings().check(CheckType.SPEED).appliesTo.get("ops"));

        assertTrue(console("mcguard applies to ops default reach"));
        assertNull(plugin.settings().check(CheckType.REACH).appliesTo.get("ops"));
    }

    @Test
    void acceptsTargetAliasesAndOptionalTo() {
        assertTrue(console("mcguard applies creative on"));
        assertEquals(Boolean.TRUE, plugin.settings().appliesTo.get("creative"));
        assertTrue(console("mcguard applies to fly no"));
        assertEquals(Boolean.FALSE, plugin.settings().appliesTo.get("allow-flight"));
        assertTrue(console("mcguard applies to geyser disable"));
        assertEquals(Boolean.FALSE, plugin.settings().appliesTo.get("bedrock"));
    }

    @Test
    void perPlayerOverrideWins() {
        PlayerMock p = join("Builder");
        assertTrue(console("mcguard applies player Builder false"));
        PlayerData d = plugin.players().get(p.getUniqueId());
        assertFalse(plugin.violations().applies(p, d, CheckType.FLIGHT));
        assertEquals(0, plugin.errors());
    }
}
