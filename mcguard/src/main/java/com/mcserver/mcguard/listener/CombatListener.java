package com.mcserver.mcguard.listener;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.FloodType;
import com.mcserver.mcguard.data.PlayerData;
import org.bukkit.block.Block;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;

/**
 * Attacks, swings, clicks and item use. On Paper the attack itself comes
 * from PrePlayerAttackEntityEvent (see compat.paper.PaperCombatListener);
 * elsewhere it is taken from the damage event.
 */
public final class CombatListener implements Listener {

    private final McGuardPlugin plugin;
    private final boolean preAttack;

    public CombatListener(McGuardPlugin plugin, boolean preAttack) {
        this.plugin = plugin;
        this.preAttack = preAttack;
    }

    private boolean frozen(Player p) {
        return plugin.playerChecks().frozen(p);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.getEntity() instanceof Player && frozen((Player) e.getEntity())) {
            e.setCancelled(true);
            return;
        }
        if (!(e.getDamager() instanceof Player)) return;
        Player p = (Player) e.getDamager();
        if (frozen(p)) {
            e.setCancelled(true);
            return;
        }
        if (!e.getCause().name().equals("ENTITY_ATTACK")) return;
        if (!preAttack && plugin.combat().onAttack(p, e.getEntity())) {
            e.setCancelled(true);
            return;
        }
        plugin.combat().onDamageDealt(p, e.getEntity(), e);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e instanceof EntityDamageByEntityEvent) return;
        if (e.getEntity() instanceof Player && frozen((Player) e.getEntity())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSwing(PlayerAnimationEvent e) {
        Player p = e.getPlayer();
        PlayerData d = plugin.players().get(p);
        if (plugin.flood().hit(p, d, FloodType.ANIMATION)) {
            e.setCancelled(true);
            return;
        }
        if (e.getAnimationType().name().equals("ARM_SWING")) plugin.combat().onSwing(p);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (frozen(p)) {
            e.setCancelled(true);
            return;
        }
        String action = e.getAction().name();
        PlayerData d = plugin.players().get(p);
        switch (action) {
            case "RIGHT_CLICK_BLOCK": {
                plugin.combat().onInteract(p);
                if (plugin.flood().hit(p, d, FloodType.INTERACT)) {
                    e.setCancelled(true);
                    return;
                }
                Block b = e.getClickedBlock();
                if (b != null && plugin.world().onUseBlock(p, b)) e.setCancelled(true);
                break;
            }
            case "RIGHT_CLICK_AIR":
                plugin.combat().onInteract(p);
                break;
            case "PHYSICAL":
                if (plugin.flood().hit(p, d, FloodType.INTERACT)) e.setCancelled(true);
                break;
            default:
                break;
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        Player p = e.getPlayer();
        if (frozen(p) || plugin.flood().hit(p, plugin.players().get(p), FloodType.ENTITY)) {
            e.setCancelled(true);
            return;
        }
        plugin.combat().onInteract(p);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        Player p = e.getPlayer();
        if (frozen(p) || plugin.flood().hit(p, plugin.players().get(p), FloodType.DROP)) {
            e.setCancelled(true);
            return;
        }
        plugin.combat().onDrop(p);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player && frozen((Player) e.getEntity())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHeld(PlayerItemHeldEvent e) {
        Player p = e.getPlayer();
        if (plugin.flood().hit(p, plugin.players().get(p), FloodType.HELD)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        if (frozen(p) || plugin.flood().hit(p, plugin.players().get(p), FloodType.SWAP)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBow(EntityShootBowEvent e) {
        if (!(e.getEntity() instanceof Player)) return;
        Player p = (Player) e.getEntity();
        if (frozen(p) || plugin.combat().onProjectile(p, true)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent e) {
        Projectile proj = e.getEntity();
        if (proj instanceof AbstractArrow || !(proj.getShooter() instanceof Player)) return;
        Player p = (Player) proj.getShooter();
        if (frozen(p) || plugin.combat().onProjectile(p, false)) e.setCancelled(true);
    }
}
