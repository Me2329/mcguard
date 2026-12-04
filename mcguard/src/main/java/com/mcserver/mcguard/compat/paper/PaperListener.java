package com.mcserver.mcguard.compat.paper;

import com.destroystokyo.paper.event.player.PlayerElytraBoostEvent;
import com.destroystokyo.paper.event.server.AsyncTabCompleteEvent;
import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import com.mcserver.mcguard.McGuardPlugin;
import io.papermc.paper.event.player.AsyncChatEvent;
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
