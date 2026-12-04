package com.mcserver.mcguard.listener;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.data.PlayerData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.vehicle.VehicleExitEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;

/** Movement events and everything that legitimately moves a player. */
public final class MovementListener implements Listener {

    private final McGuardPlugin plugin;

    public MovementListener(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        plugin.movement().onMove(e);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        plugin.movement().onTeleport(e.getPlayer(), e.getTo());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVelocity(PlayerVelocityEvent e) {
        plugin.movement().onVelocity(e.getPlayer(), e.getVelocity());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRiptide(PlayerRiptideEvent e) {
        plugin.movement().onRiptide(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player)) return;
        String cause = e.getCause().name();
        boolean fall = cause.equals("FALL");
        boolean explosion = cause.contains("EXPLOSION") || cause.equals("WIND_CHARGE");
        plugin.movement().onDamage((Player) e.getEntity(), fall, explosion);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFlight(PlayerToggleFlightEvent e) {
        plugin.movement().onFlightToggle(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent e) {
        if (e.getEntity() instanceof Player) plugin.movement().onGlideToggle((Player) e.getEntity(), e.isGliding());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVehicleEnter(VehicleEnterEvent e) {
        if (e.getEntered() instanceof Player) plugin.movement().onVehicleChange((Player) e.getEntered());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVehicleExit(VehicleExitEvent e) {
        if (e.getExited() instanceof Player) plugin.movement().onVehicleChange((Player) e.getExited());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVehicleMove(VehicleMoveEvent e) {
        for (Entity passenger : e.getVehicle().getPassengers()) {
            if (!(passenger instanceof Player)) continue;
            Player p = (Player) passenger;
            PlayerData d = plugin.players().get(p);
            plugin.movement().onVehicleMove(p, d, e.getVehicle(), e.getFrom(), e.getTo());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorld(PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        plugin.movement().onWorldChange(p);
        PlayerData d = plugin.players().get(p);
        plugin.xray().reset(d);
        plugin.esp().reset(d);
        d.xray.baits.clear();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent e) {
        plugin.movement().onRespawn(e.getPlayer(), e.getRespawnLocation());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGamemode(PlayerGameModeChangeEvent e) {
        plugin.movement().onGamemode(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        pushNear(e.getBlock().getLocation());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        pushNear(e.getBlock().getLocation());
    }

    /** Players next to a moving piston may be shoved by it. */
    private void pushNear(org.bukkit.Location at) {
        org.bukkit.World w = at.getWorld();
        if (w == null) return;
        for (Player p : w.getPlayers()) {
            if (!plugin.scheduler().isOwned(p)) continue;
            if (p.getLocation().distanceSquared(at) < 16.0) plugin.movement().onPush(p);
        }
    }
}
