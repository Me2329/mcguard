package com.mcserver.mcguard.listener;

import com.mcserver.mcguard.McGuardPlugin;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageAbortEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;

/**
 * Block break/place/dig events. Each dispatch is bracketed by enter() at
 * LOWEST and exit() at MONITOR so breaks that other plugins fire from inside a
 * player's break (tree fellers, vein miners) are recognised as nested and not
 * checked. Plugin event subclasses (fake break events) are skipped as well.
 */
public final class WorldListener implements Listener {

    private final McGuardPlugin plugin;

    public WorldListener(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    private static boolean vanillaBreak(BlockBreakEvent e) {
        return e.getClass() == BlockBreakEvent.class;
    }

    private static boolean vanillaPlace(BlockPlaceEvent e) {
        return e.getClass() == BlockPlaceEvent.class || e.getClass() == BlockMultiPlaceEvent.class;
    }

    // ------------------------------------------------------------------ breaking

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreakEnter(BlockBreakEvent e) {
        plugin.world().enter();
        if (plugin.playerChecks().frozen(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (!vanillaBreak(e)) return;
        if (plugin.world().onBreak(e.getPlayer(), e.getBlock(), plugin.world().nested())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBreakExit(BlockBreakEvent e) {
        try {
            if (!e.isCancelled() && vanillaBreak(e)) plugin.world().onBreakDone(e.getPlayer(), e.getBlock());
        } finally {
            plugin.world().exit();
        }
    }

    // ------------------------------------------------------------------ placing

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlaceEnter(BlockPlaceEvent e) {
        plugin.world().enter();
        if (plugin.playerChecks().frozen(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!vanillaPlace(e)) return;
        Player p = e.getPlayer();
        plugin.combat().onPlace(p);
        if (plugin.world().onPlace(p, e.getBlockPlaced(), e.getBlockAgainst(), plugin.world().nested())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlaceExit(BlockPlaceEvent e) {
        plugin.world().exit();
    }

    // ------------------------------------------------------------------ digging

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDig(BlockDamageEvent e) {
        Player p = e.getPlayer();
        if (plugin.playerChecks().frozen(p)) {
            e.setCancelled(true);
            return;
        }
        Block b = e.getBlock();
        plugin.world().onDigStart(p, b, e.getInstaBreak());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDigAbort(BlockDamageAbortEvent e) {
        plugin.world().onDigAbort(e.getPlayer());
    }
}
