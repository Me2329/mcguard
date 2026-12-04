package com.mcserver.mcguard.listener;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.FloodType;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerEditBookEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.meta.BookMeta;

import java.util.Collections;
import java.util.List;

/** Inventories, books, signs and commands. */
public final class InventoryListener implements Listener {

    private final McGuardPlugin plugin;

    public InventoryListener(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    /** True when the top inventory is a real container rather than the player's own crafting grid. */
    private static boolean container(Inventory top) {
        if (top == null) return false;
        String type = top.getType().name();
        return !type.equals("CRAFTING") && !type.equals("CREATIVE") && !type.equals("PLAYER");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent e) {
        HumanEntity h = e.getPlayer();
        if (h instanceof Player && container(e.getInventory())) plugin.playerChecks().onContainerOpen((Player) h, e.getInventory());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent e) {
        if (e.getPlayer() instanceof Player) plugin.playerChecks().onContainerClose((Player) e.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player)) return;
        if (e instanceof InventoryCreativeEvent) return;
        Player p = (Player) e.getWhoClicked();
        if (plugin.playerChecks().onInventoryClick(p, container(e.getInventory()))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent e) {
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        if (plugin.playerChecks().frozen(p) || plugin.flood().hit(p, plugin.players().get(p), FloodType.INVENTORY)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onCreative(InventoryCreativeEvent e) {
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        if (plugin.flood().hit(p, plugin.players().get(p), FloodType.INVENTORY)
                || plugin.playerChecks().onCreativeItem(p, e.getCursor())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBook(PlayerEditBookEvent e) {
        BookMeta meta = e.getNewBookMeta();
        List<String> pages;
        try {
            pages = meta.getPages();
        } catch (Throwable t) {
            pages = Collections.emptyList();
        }
        String title = meta.hasTitle() ? meta.getTitle() : null;
        if (plugin.playerChecks().onBook(e.getPlayer(), pages, title)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSign(SignChangeEvent e) {
        if (plugin.playerChecks().onSign(e.getPlayer(), e.getLines())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (plugin.playerChecks().onCommand(e.getPlayer(), e.getMessage())) e.setCancelled(true);
    }
}
