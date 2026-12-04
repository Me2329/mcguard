package com.mcserver.mcguard.platform;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;

/**
 * Thread model abstraction.
 *
 * On Bukkit/Spigot/Paper there is one main thread and every method here maps
 * to the BukkitScheduler. On Folia the world is split into regions ticked in
 * parallel: per-player work must run on that player's region (entity
 * scheduler), server-wide work on the global region, and IO on async threads.
 * Every task McGuard schedules goes through this interface so the same code is
 * correct on both.
 */
public interface Scheduler {

    /** Server-wide work (console commands, global state) on the main/global thread. */
    TaskHandle global(Runnable task);

    TaskHandle globalLater(Runnable task, long delayTicks);

    TaskHandle globalTimer(Runnable task, long delayTicks, long periodTicks);

    TaskHandle async(Runnable task);

    TaskHandle asyncTimer(Runnable task, long delayMs, long periodMs);

    /** Runs on the thread that owns the entity; silently dropped if the entity is gone. */
    TaskHandle entity(Entity entity, Runnable task);

    TaskHandle entityLater(Entity entity, Runnable task, long delayTicks);

    TaskHandle entityTimer(Entity entity, Runnable task, long delayTicks, long periodTicks);

    /** Runs on the thread that owns the location's chunk. */
    TaskHandle region(Location location, Runnable task);

    boolean isOwned(Entity entity);

    boolean isOwned(Location location);

    boolean isOwned(World world, int chunkX, int chunkZ);

    void cancelAll();

    /** "bukkit" or "folia". */
    String name();
}
