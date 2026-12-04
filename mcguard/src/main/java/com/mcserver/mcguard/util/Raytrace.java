package com.mcserver.mcguard.util;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * Line-of-sight helpers built on a voxel DDA walk. Only fully occluding blocks
 * (stone, dirt, planks...) block sight, so glass, leaves, slabs, fences and
 * doors never cause a false "through the wall" detection.
 */
public final class Raytrace {

    private Raytrace() { }

    /**
     * @return true when an occluding block lies strictly between {@code from}
     *         and {@code to}. Unknown (unloaded / other region) blocks are treated
     *         as transparent, so missing data can only lead to "visible".
     */
    public static boolean occluded(World w, Vector from, Vector to, long ignoreKey) {
        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-6) return false;
        dx /= len;
        dy /= len;
        dz /= len;
        int x = Physics.floor(from.getX());
        int y = Physics.floor(from.getY());
        int z = Physics.floor(from.getZ());
        int endX = Physics.floor(to.getX());
        int endY = Physics.floor(to.getY());
        int endZ = Physics.floor(to.getZ());
        int stepX = dx > 0 ? 1 : -1;
        int stepY = dy > 0 ? 1 : -1;
        int stepZ = dz > 0 ? 1 : -1;
        double tDeltaX = dx == 0 ? Double.MAX_VALUE : Math.abs(1.0 / dx);
        double tDeltaY = dy == 0 ? Double.MAX_VALUE : Math.abs(1.0 / dy);
        double tDeltaZ = dz == 0 ? Double.MAX_VALUE : Math.abs(1.0 / dz);
        double tMaxX = dx == 0 ? Double.MAX_VALUE : (dx > 0 ? (x + 1 - from.getX()) : (from.getX() - x)) * tDeltaX;
        double tMaxY = dy == 0 ? Double.MAX_VALUE : (dy > 0 ? (y + 1 - from.getY()) : (from.getY() - y)) * tDeltaY;
        double tMaxZ = dz == 0 ? Double.MAX_VALUE : (dz > 0 ? (z + 1 - from.getZ()) : (from.getZ() - z)) * tDeltaZ;
        int guard = 0;
        while (guard++ < 512) {
            if (x == endX && y == endY && z == endZ) return false;
            double t;
            if (tMaxX < tMaxY && tMaxX < tMaxZ) {
                t = tMaxX;
                x += stepX;
                tMaxX += tDeltaX;
            } else if (tMaxY < tMaxZ) {
                t = tMaxY;
                y += stepY;
                tMaxY += tDeltaY;
            } else {
                t = tMaxZ;
                z += stepZ;
                tMaxZ += tDeltaZ;
            }
            if (t > len) return false;
            if (x == endX && y == endY && z == endZ) return false;
            if (BlockKey.of(x, y, z) == ignoreKey) continue;
            Block b = Physics.block(w, x, y, z);
            if (b == null) continue;
            Material m = b.getType();
            if (m.isOccluding()) return true;
        }
        return false;
    }

    /** Visible if ANY of the sample points of the box can be seen from the eye. */
    public static boolean canSee(World w, Vector eye, BoundingBox box) {
        Vector c = box.getCenter();
        double hx = box.getWidthX() * 0.35;
        double hz = box.getWidthZ() * 0.35;
        double top = box.getMaxY() - 0.1;
        double bottom = box.getMinY() + 0.1;
        Vector[] points = {
                c,
                new Vector(c.getX(), top, c.getZ()),
                new Vector(c.getX(), bottom, c.getZ()),
                new Vector(c.getX() + hx, c.getY(), c.getZ() + hz),
                new Vector(c.getX() - hx, c.getY(), c.getZ() - hz),
                new Vector(c.getX() + hx, top, c.getZ() - hz),
                new Vector(c.getX() - hx, top, c.getZ() + hz),
        };
        for (Vector v : points) {
            if (!occluded(w, eye, v, Long.MIN_VALUE)) return true;
        }
        return false;
    }

    /** Angle in degrees between the look direction and the direction to {@code target}. */
    public static double angle(Vector eye, Vector look, Vector target) {
        Vector to = target.clone().subtract(eye);
        double len = to.length();
        if (len < 1e-6) return 0.0;
        double dot = look.dot(to) / (look.length() * len);
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, dot))));
    }

    /** Closest distance from a point to a box (0 when inside). */
    public static double distance(Vector p, BoundingBox b) {
        double dx = Math.max(Math.max(b.getMinX() - p.getX(), 0.0), p.getX() - b.getMaxX());
        double dy = Math.max(Math.max(b.getMinY() - p.getY(), 0.0), p.getY() - b.getMaxY());
        double dz = Math.max(Math.max(b.getMinZ() - p.getZ(), 0.0), p.getZ() - b.getMaxZ());
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Does the look ray from the eye hit the (expanded) box within maxDistance? */
    public static boolean lookHits(Vector eye, Vector look, BoundingBox box, double expand, double maxDistance) {
        BoundingBox b = box.clone().expand(expand);
        if (b.contains(eye)) return true;
        return b.rayTrace(eye, look.clone().normalize(), maxDistance) != null;
    }
}
