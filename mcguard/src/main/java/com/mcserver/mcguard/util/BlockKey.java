package com.mcserver.mcguard.util;

import org.bukkit.block.Block;

/**
 * Packs block coordinates into one long (x/z: 26 bits, y: 12 bits), the same
 * layout vanilla uses for BlockPos#asLong. Supports y from -2048 to 2047.
 */
public final class BlockKey {

    private BlockKey() { }

    public static long of(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (long) (y & 0xFFF);
    }

    public static long of(Block b) {
        return of(b.getX(), b.getY(), b.getZ());
    }

    public static int x(long key) {
        return (int) (key >> 38);
    }

    public static int y(long key) {
        return (int) (key << 52 >> 52);
    }

    public static int z(long key) {
        return (int) (key << 26 >> 38);
    }

    public static long chunk(int blockX, int blockZ) {
        return ((long) (blockX >> 4) << 32) ^ ((blockZ >> 4) & 0xFFFFFFFFL);
    }

    public static double distSq(long a, int x, int y, int z) {
        double dx = x(a) - x;
        double dy = y(a) - y;
        double dz = z(a) - z;
        return dx * dx + dy * dy + dz * dz;
    }
}
