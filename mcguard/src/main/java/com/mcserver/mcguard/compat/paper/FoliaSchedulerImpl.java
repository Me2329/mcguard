package com.mcserver.mcguard.compat.paper;

import com.mcserver.mcguard.platform.Scheduler;
import com.mcserver.mcguard.platform.TaskHandle;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

import java.util.concurrent.TimeUnit;

/**
 * Folia scheduler: per-entity work runs on the entity's region, global work on
 * the global region, IO on the async scheduler. Only loaded on Folia.
 */
public final class FoliaSchedulerImpl implements Scheduler {

    private final Plugin plugin;

    public FoliaSchedulerImpl(Plugin plugin) {
        this.plugin = plugin;
    }

    private static TaskHandle wrap(ScheduledTask task) {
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

    @Override
    public TaskHandle global(Runnable task) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        return wrap(Bukkit.getGlobalRegionScheduler().run(plugin, t -> task.run()));
    }

    @Override
    public TaskHandle globalLater(Runnable task, long delayTicks) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        return wrap(Bukkit.getGlobalRegionScheduler().runDelayed(plugin, t -> task.run(), Math.max(1L, delayTicks)));
    }

    @Override
    public TaskHandle globalTimer(Runnable task, long delayTicks, long periodTicks) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        return wrap(Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, t -> task.run(),
                Math.max(1L, delayTicks), Math.max(1L, periodTicks)));
    }

    @Override
    public TaskHandle async(Runnable task) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        return wrap(Bukkit.getAsyncScheduler().runNow(plugin, t -> task.run()));
    }

    @Override
    public TaskHandle asyncTimer(Runnable task, long delayMs, long periodMs) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        return wrap(Bukkit.getAsyncScheduler().runAtFixedRate(plugin, t -> task.run(),
                Math.max(1L, delayMs), Math.max(1L, periodMs), TimeUnit.MILLISECONDS));
    }

    @Override
    public TaskHandle entity(Entity entity, Runnable task) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        return wrap(entity.getScheduler().run(plugin, t -> task.run(), null));
    }

    @Override
    public TaskHandle entityLater(Entity entity, Runnable task, long delayTicks) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        return wrap(entity.getScheduler().runDelayed(plugin, t -> task.run(), null, Math.max(1L, delayTicks)));
    }

    @Override
    public TaskHandle entityTimer(Entity entity, Runnable task, long delayTicks, long periodTicks) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        return wrap(entity.getScheduler().runAtFixedRate(plugin, t -> task.run(), null,
                Math.max(1L, delayTicks), Math.max(1L, periodTicks)));
    }

    @Override
    public TaskHandle region(Location location, Runnable task) {
        if (!plugin.isEnabled()) return TaskHandle.NONE;
        return wrap(Bukkit.getRegionScheduler().run(plugin, location, t -> task.run()));
    }

    @Override
    public boolean isOwned(Entity entity) {
        return Bukkit.isOwnedByCurrentRegion(entity);
    }

    @Override
    public boolean isOwned(Location location) {
        return Bukkit.isOwnedByCurrentRegion(location);
    }

    @Override
    public boolean isOwned(World world, int chunkX, int chunkZ) {
        return Bukkit.isOwnedByCurrentRegion(world, chunkX, chunkZ);
    }

    @Override
    public void cancelAll() {
        try {
            Bukkit.getGlobalRegionScheduler().cancelTasks(plugin);
        } catch (Throwable ignored) {
            // best effort on shutdown
        }
        try {
            Bukkit.getAsyncScheduler().cancelTasks(plugin);
        } catch (Throwable ignored) {
            // best effort on shutdown
        }
    }

    @Override
    public String name() {
        return "folia";
    }
}
