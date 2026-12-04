package com.mcserver.mcguard.listener;

import com.mcserver.mcguard.McGuardPlugin;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;

/** Feeds {@link com.mcserver.mcguard.check.HackChecks}: FastClimb, NoWeb, AirPlace, AutoTotem, CrystalAura. */
public final class HackListener implements Listener {

    private final McGuardPlugin plugin;

    public HackListener(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        plugin.hacks().onMove(e);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        // only the player's own placements: plugins fire subclasses or nested events
        if (e.getClass() != BlockPlaceEvent.class && e.getClass() != BlockMultiPlaceEvent.class) return;
        if (plugin.world().nested()) return;
        if (plugin.hacks().onPlace(e.getPlayer(), e.getBlockPlaced(), e.getBlockAgainst())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onResurrect(EntityResurrectEvent e) {
        if (e.getEntity() instanceof Player) plugin.hacks().onResurrect((Player) e.getEntity());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player) plugin.hacks().onInventoryAction((Player) e.getWhoClicked());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        plugin.hacks().onInventoryAction(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent e) {
        if (e.getEntity() instanceof EnderCrystal) plugin.hacks().onCrystalSeen(e.getEntity());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(EntitySpawnEvent e) {
        if (e.getEntity() instanceof EnderCrystal) plugin.hacks().onCrystalSeen(e.getEntity());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onCrystalHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof EnderCrystal) || !(e.getDamager() instanceof Player)) return;
        if (plugin.hacks().onCrystalAttack((Player) e.getDamager(), e.getEntity())) e.setCancelled(true);
    }
}
