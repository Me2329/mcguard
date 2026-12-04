package com.mcserver.mcguard.compat.paper;

import com.mcserver.mcguard.McGuardPlugin;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/**
 * Paper fires PrePlayerAttackEntityEvent for every attack packet, before any
 * damage logic and even when the hit would do no damage, which makes it the
 * exact point to check reach, aim and wall hits.
 */
public final class PaperCombatListener implements Listener {

    private final McGuardPlugin plugin;

    public PaperCombatListener(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPreAttack(PrePlayerAttackEntityEvent e) {
        if (!e.willAttack()) return;
        Player p = e.getPlayer();
        if (plugin.playerChecks().frozen(p) || plugin.combat().onAttack(p, e.getAttacked())) e.setCancelled(true);
    }
}
