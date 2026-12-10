package com.mcserver.mcguard.compat.spigot;

import com.mcserver.mcguard.McGuardPlugin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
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

    /** Puts the staff role tag in front of the chat format; runs after other chat plugins. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChatTag(AsyncPlayerChatEvent event) {
        String tag = plugin.chatTag(event.getPlayer());
        if (tag.isEmpty()) return;
        try {
            event.setFormat(tag.replace("%", "%%") + event.getFormat());
        } catch (RuntimeException ignored) {
            // another plugin left an invalid format; keep theirs
        }
    }

    @SuppressWarnings("deprecation") // the String join message is the only API on Spigot
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoinTag(PlayerJoinEvent event) {
        String tag = plugin.joinTag(event.getPlayer());
        String msg = event.getJoinMessage();
        if (!tag.isEmpty() && msg != null && !msg.isEmpty()) event.setJoinMessage(tag + msg);
    }

    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuitTag(PlayerQuitEvent event) {
        String tag = plugin.joinTag(event.getPlayer());
        String msg = event.getQuitMessage();
        if (!tag.isEmpty() && msg != null && !msg.isEmpty()) event.setQuitMessage(tag + msg);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onTab(TabCompleteEvent event) {
        if (event.getSender() instanceof Player && plugin.playerChecks().onTabComplete((Player) event.getSender())) {
            event.setCancelled(true);
        }
    }
}
