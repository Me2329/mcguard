package com.mcserver.mcguard.compat.paper;

import com.destroystokyo.paper.event.player.PlayerElytraBoostEvent;
import com.destroystokyo.paper.event.server.AsyncTabCompleteEvent;
import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import com.mcserver.mcguard.McGuardPlugin;
import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/** Paper-only events: Adventure chat, async tab-complete and elytra boosts. */
public final class PaperListener implements Listener {

    private final McGuardPlugin plugin;

    public PaperListener(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Player p = event.getPlayer();
        if (plugin.playerChecks().onChat(p, PaperFeatures.plain(event.message()))) {
            event.setCancelled(true);
        }
    }

    /**
     * Puts the staff role tag in front of the rendered chat line. Runs last so it
     * wraps whatever renderer other chat plugins installed.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChatTag(AsyncChatEvent event) {
        String tag = plugin.chatTag(event.getPlayer());
        if (tag.isEmpty()) return;
        Component prefix = LegacyComponentSerializer.legacySection().deserialize(tag);
        ChatRenderer previous = event.renderer();
        event.renderer((source, displayName, message, viewer) ->
                Component.empty().append(prefix).append(previous.render(source, displayName, message, viewer)));
    }

    /** "[Mod] Alex joined the game" */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoinTag(PlayerJoinEvent event) {
        String tag = plugin.joinTag(event.getPlayer());
        Component msg = event.joinMessage();
        if (tag.isEmpty() || msg == null) return;
        event.joinMessage(Component.empty().append(LegacyComponentSerializer.legacySection().deserialize(tag)).append(msg));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuitTag(PlayerQuitEvent event) {
        String tag = plugin.joinTag(event.getPlayer());
        Component msg = event.quitMessage();
        if (tag.isEmpty() || msg == null) return;
        event.quitMessage(Component.empty().append(LegacyComponentSerializer.legacySection().deserialize(tag)).append(msg));
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onTab(AsyncTabCompleteEvent event) {
        CommandSender sender = event.getSender();
        if (sender instanceof Player && plugin.playerChecks().onTabComplete((Player) sender)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBoost(PlayerElytraBoostEvent event) {
        plugin.movement().onElytraBoost(event.getPlayer());
    }

    /** Paper's ping event is cancellable: drop status pings from addresses that flood them. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onPing(PaperServerListPingEvent event) {
        if (plugin.attack().isPingFlooding(event.getAddress())) event.setCancelled(true);
    }
}
