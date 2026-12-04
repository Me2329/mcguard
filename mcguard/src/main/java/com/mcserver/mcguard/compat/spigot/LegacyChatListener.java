package com.mcserver.mcguard.compat.spigot;

import com.mcserver.mcguard.McGuardPlugin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.server.TabCompleteEvent;

/**
 * Chat and tab-complete hooks for servers without Paper's Adventure chat event.
 * Only registered when the Paper listener is not.
 */
public final class LegacyChatListener implements Listener {

    private final McGuardPlugin plugin;

    public LegacyChatListener(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent event) {
        if (plugin.playerChecks().onChat(event.getPlayer(), event.getMessage())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onTab(TabCompleteEvent event) {
        if (event.getSender() instanceof Player && plugin.playerChecks().onTabComplete((Player) event.getSender())) {
            event.setCancelled(true);
        }
    }
}
