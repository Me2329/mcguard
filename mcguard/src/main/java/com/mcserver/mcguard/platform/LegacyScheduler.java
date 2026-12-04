package com.mcserver.mcguard.platform;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/** BukkitScheduler implementation for every non-Folia server. */
public final class LegacyScheduler implements Scheduler {

    private final Plugin plugin;

    public LegacyScheduler(Plugin plugin) {
        this.plugin = plugin;
    }

    private static TaskHandle wrap(BukkitTask task) {
        if (task == null) return TaskHandle.NONE;
        return new TaskHandle() {
            @Override
            public void cancel() {
                task.cancel();
            }

            @Override
            public boolean isCancelled() {
                return task.isCancelled();
            }
        };
    }

    private static boolean alive(Entity e) {
        if (e instanceof Player) return ((Player) e).isOnline();
        return e.isValid();
    }

    private Runnable guard(Entity e, Runnable task) {
        return () -> {
            if (alive(e)) task.run();
        };
    }

    @Override
    public TaskHandle global(Runnable task) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        return wrap(Bukkit.getScheduler().runTask(plugin, task));
    }

    @Override
    public TaskHandle globalLater(Runnable task, long delayTicks) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        return wrap(Bukkit.getScheduler().runTaskLater(plugin, task, Math.max(1L, delayTicks)));
    }

    @Override
    public TaskHandle globalTimer(Runnable task, long delayTicks, long periodTicks) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        return wrap(Bukkit.getScheduler().runTaskTimer(plugin, task, Math.max(1L, delayTicks), Math.max(1L, periodTicks)));
    }

    @Override
    public TaskHandle async(Runnable task) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        return wrap(Bukkit.getScheduler().runTaskAsynchronously(plugin, task));
    }

    @Override
    public TaskHandle asyncTimer(Runnable task, long delayMs, long periodMs) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        long delay = Math.max(1L, delayMs / 50L);
        long period = Math.max(1L, periodMs / 50L);
        return wrap(Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, task, delay, period));
    }

    @Override
    public TaskHandle entity(Entity entity, Runnable task) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        return wrap(Bukkit.getScheduler().runTask(plugin, guard(entity, task)));
    }

    @Override
    public TaskHandle entityLater(Entity entity, Runnable task, long delayTicks) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        return wrap(Bukkit.getScheduler().runTaskLater(plugin, guard(entity, task), Math.max(1L, delayTicks)));
    }

    @Override
    public TaskHandle entityTimer(Entity entity, Runnable task, long delayTicks, long periodTicks) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        BukkitTask[] holder = new BukkitTask[1];
        holder[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!alive(entity)) {
                if (holder[0] != null) holder[0].cancel();
                return;
            }
            task.run();
        }, Math.max(1L, delayTicks), Math.max(1L, periodTicks));
        return wrap(holder[0]);
    }

    @Override
    public TaskHandle region(Location location, Runnable task) {
        return global(task);
    }

    @Override
    public boolean isOwned(Entity entity) {
        return Bukkit.isPrimaryThread();
    }

    @Override
    public boolean isOwned(Location location) {
        return Bukkit.isPrimaryThread();
    }

    @Override
    public boolean isOwned(World world, int chunkX, int chunkZ) {
        return Bukkit.isPrimaryThread();
    }

    @Override
    public void cancelAll() {
        Bukkit.getScheduler().cancelTasks(plugin);
    }

    @Override
    public String name() {
        return "bukkit";
    }
}
