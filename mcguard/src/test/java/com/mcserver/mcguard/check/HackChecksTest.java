package com.mcserver.mcguard.check;

import com.mcserver.mcguard.McGuardTestBase;
import com.mcserver.mcguard.data.PlayerData;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** FastClimb, NoWeb, AirPlace, AutoTotem and CrystalAura: each caught, and normal play left alone. */
class HackChecksTest extends McGuardTestBase {

    private World world;

    @BeforeEach
    void noGrace() {
        // the mock player "joins" and is placed instantly: skip the join and teleport grace windows
        assertTrue(console("mcguard config set grace.join-ms 0"));
        assertTrue(console("mcguard config set grace.teleport-ms 0"));
        // tests send many moves with no real time between them, which is exactly what Timer catches
        assertTrue(console("mcguard config set checks.timer.enabled false"));
        world = server.addSimpleWorld("hacks");
    }

    private PlayerMock player(String name, double x, double y, double z) {
        PlayerMock p = join(name);
        p.teleport(new Location(world, x, y, z));
        ticks(1);
        return p;
    }

    private void fill(Material type, int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) world.getBlockAt(x, y, z).setType(type);
            }
        }
    }

    /** @return how many moves were set back (MockBukkit ignores setTo, so read the event) */
    private int climb(PlayerMock p, double perMove, int moves) {
        int setBacks = 0;
        for (int i = 0; i < moves; i++) {
            Location target = p.getLocation().clone().add(0, perMove, 0);
            PlayerMoveEvent e = p.simulatePlayerMove(target);
            if (e.getTo().getY() < target.getY() - 1e-9) setBacks++;
        }
        return setBacks;
    }

    private PlayerData data(PlayerMock p) {
        return plugin.players().get(p.getUniqueId());
    }

    // ------------------------------------------------------------------ FastClimb

    @Test
    void fastLadderIsCaught() {
        fill(Material.STONE, 1, 60, 0, 1, 120, 0);
        fill(Material.LADDER, 0, 64, 0, 0, 120, 0);
        PlayerMock p = player("Climber", 0.5, 64.0, 0.5);
        int setBacks = climb(p, 0.45, 20);
        assertTrue(data(p).vl(CheckType.FASTCLIMB) > 0.0, "0.45 blocks per move on a ladder");
        assertTrue(setBacks > 0, "the climb is set back");
        assertEquals(0, plugin.errors());
    }

    @Test
    void vanillaClimbingIsFine() {
        fill(Material.STONE, 1, 60, 0, 1, 120, 0);
        fill(Material.VINE, 0, 64, 0, 0, 120, 0);
        PlayerMock p = player("Vines", 0.5, 64.0, 0.5);
        int setBacks = climb(p, HackChecks.CLIMB_SPEED, 40);
        StringBuilder vls = new StringBuilder();
        for (CheckType t : CheckType.values()) if (data(p).vl(t) > 0) vls.append(t).append('=').append(data(p).vl(t)).append(' ');
        data(p).history.forEach(f -> vls.append(" | ").append(f.check).append(": ").append(f.detail));
        assertEquals(0, setBacks, vls.toString());
        assertEquals(0.0, data(p).vl(CheckType.FASTCLIMB), 1e-9);
    }

    // ------------------------------------------------------------------ NoWeb

    private void walk(PlayerMock p, double perMove, int moves) {
        for (int i = 0; i < moves; i++) p.simulatePlayerMove(p.getLocation().clone().add(perMove, 0, 0));
    }

    @Test
    void walkingThroughCobwebsAtFullSpeedIsCaught() {
        fill(Material.STONE, 0, 63, 0, 30, 63, 0);
        fill(Material.COBWEB, 0, 64, 0, 30, 65, 0);
        PlayerMock p = player("Spider", 0.5, 64.0, 0.5);
        walk(p, 0.25, 12);
        assertTrue(data(p).vl(CheckType.NOWEB) > 0.0);
        assertEquals(0, plugin.errors());
    }

    @Test
    void slowWebMovementIsFine() {
        fill(Material.STONE, 0, 63, 0, 30, 63, 0);
        fill(Material.COBWEB, 0, 64, 0, 30, 65, 0);
        PlayerMock p = player("Stuck", 0.5, 64.0, 0.5);
        walk(p, 0.05, 40);
        assertEquals(0.0, data(p).vl(CheckType.NOWEB), 1e-9);
    }

    // ------------------------------------------------------------------ AirPlace

    private BlockPlaceEvent place(PlayerMock p, Block placed, Block against) {
        BlockState replaced = placed.getState();
        placed.setType(Material.STONE);
        BlockPlaceEvent e = new BlockPlaceEvent(placed, replaced, against, new ItemStack(Material.STONE), p, true,
                EquipmentSlot.HAND);
        server.getPluginManager().callEvent(e);
        return e;
    }

    @Test
    void placingInMidAirIsCaught() {
        PlayerMock p = player("Builder", 0.5, 100.0, 0.5);
        BlockPlaceEvent first = place(p, world.getBlockAt(2, 101, 0), world.getBlockAt(2, 102, 0));
        assertFalse(first.isCancelled(), "one mid-air placement is forgiven (break races)");
        BlockPlaceEvent second = place(p, world.getBlockAt(3, 101, 0), world.getBlockAt(3, 102, 0));
        assertTrue(data(p).vl(CheckType.AIRPLACE) > 0.0);
        assertTrue(second.isCancelled());
    }

    @Test
    void placingOnABlockIsFine() {
        fill(Material.STONE, 0, 63, 0, 10, 63, 0);
        PlayerMock p = player("Mason", 0.5, 64.0, 0.5);
        for (int x = 1; x < 8; x++) place(p, world.getBlockAt(x, 64, 0), world.getBlockAt(x, 63, 0));
        assertEquals(0.0, data(p).vl(CheckType.AIRPLACE), 1e-9);
    }

    // ------------------------------------------------------------------ AutoTotem

    private void popAndRefill(PlayerMock p, long reactionMs) throws InterruptedException {
        p.getInventory().setItemInOffHand(new ItemStack(Material.TOTEM_OF_UNDYING));
        server.getPluginManager().callEvent(new EntityResurrectEvent(p, EquipmentSlot.OFF_HAND));
        p.getInventory().setItemInOffHand(new ItemStack(Material.AIR)); // used up
        if (reactionMs > 0) Thread.sleep(reactionMs);
        ItemStack totem = new ItemStack(Material.TOTEM_OF_UNDYING);
        p.getInventory().setItemInOffHand(totem);
        server.getPluginManager().callEvent(new PlayerSwapHandItemsEvent(p, new ItemStack(Material.AIR), totem));
        ticks(2);
    }

    @Test
    void instantTotemRefillIsCaught() throws InterruptedException {
        PlayerMock p = player("Totem", 0.5, 64.0, 0.5);
        popAndRefill(p, 0);
        popAndRefill(p, 0);
        assertTrue(data(p).vl(CheckType.AUTOTOTEM) > 0.0);
        assertEquals(0, plugin.errors());
    }

    @Test
    void humanTotemRefillIsFine() throws InterruptedException {
        PlayerMock p = player("Careful", 0.5, 64.0, 0.5);
        popAndRefill(p, 320);
        popAndRefill(p, 320);
        assertEquals(0.0, data(p).vl(CheckType.AUTOTOTEM), 1e-9);
    }

    // ------------------------------------------------------------------ CrystalAura

    private int breakCrystals(PlayerMock p, int count) {
        int cancelled = 0;
        for (int i = 0; i < count; i++) {
            EnderCrystal crystal = world.spawn(new Location(world, 2.5, 64, 2.5), EnderCrystal.class);
            plugin.hacks().onCrystalSeen(crystal);
            if (plugin.hacks().onCrystalAttack(p, crystal)) cancelled++;
            crystal.remove();
        }
        return cancelled;
    }

    @Test
    void autoCrystalRateIsCaught() {
        PlayerMock p = player("Crystal", 0.5, 64.0, 0.5);
        int cancelled = breakCrystals(p, 20);
        assertTrue(data(p).vl(CheckType.CRYSTALAURA) > 0.0);
        assertTrue(cancelled > 0);
        assertEquals(0, plugin.hacks().trackedCrystals(), "broken crystals are forgotten");
    }

    @Test
    void normalCrystalPvpIsFine() {
        PlayerMock p = player("Pvper", 0.5, 64.0, 0.5);
        breakCrystals(p, 6);
        assertEquals(0.0, data(p).vl(CheckType.CRYSTALAURA), 1e-9);
    }

    @Test
    void moveEventTypeIsStillHandledWhenEverythingIsOff() {
        assertTrue(console("mcguard disable"));
        PlayerMock p = player("Idle", 0.5, 64.0, 0.5);
        PlayerMoveEvent e = p.simulatePlayerMove(p.getLocation().clone().add(0, 1, 0));
        assertFalse(e.isCancelled());
        assertEquals(0, plugin.errors());
    }
}
