package com.mcserver.mcguard.util;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.platform.Platform;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;

/** Server-side physics helpers. Never trusts the client's own "on ground" flag. */
public final class Physics {

    public static final double WALK_SPEED = 4.317;
    private static final double[] JUMP_HEIGHTS = new double[12];

    static {
        for (int i = 0; i < JUMP_HEIGHTS.length; i++) JUMP_HEIGHTS[i] = simulateJump(0.42 + 0.1 * i);
    }

    private Physics() { }

    /** Peak height of a jump with initial vertical velocity v0 (blocks/tick), vanilla gravity. */
    public static double simulateJump(double v0) {
        double y = 0.0;
        double v = v0;
        double max = 0.0;
        for (int i = 0; i < 80 && v > 0; i++) {
            y += v;
            max = Math.max(max, y);
            v = (v - 0.08) * 0.98;
        }
        return max;
    }

    /** Maximum jump height for the player's jump strength and jump boost level. */
    public static double jumpHeight(Player p) {
        int boost = amplifier(p, Keys.JUMP_BOOST) + 1;
        double strength = attribute(p, Keys.JUMP_STRENGTH, 0.42);
        if (Math.abs(strength - 0.42) < 1e-6 && boost >= 0 && boost < JUMP_HEIGHTS.length) return JUMP_HEIGHTS[boost];
        return simulateJump(strength + 0.1 * Math.max(0, boost));
    }

    public static double jumpVelocity(Player p) {
        return attribute(p, Keys.JUMP_STRENGTH, 0.42) + 0.1 * Math.max(0, amplifier(p, Keys.JUMP_BOOST) + 1);
    }

    /** -1 when the effect is absent, otherwise its amplifier (0 = level I). */
    public static int amplifier(Player p, PotionEffectType type) {
        if (type == null) return -1;
        try {
            PotionEffect e = p.getPotionEffect(type);
            return e == null ? -1 : e.getAmplifier();
        } catch (Throwable t) {
            return -1;
        }
    }

    public static double attribute(Player p, Attribute a, double def) {
        if (a == null) return def;
        try {
            AttributeInstance i = p.getAttribute(a);
            return i == null ? def : i.getValue();
        } catch (Throwable t) {
            return def;
        }
    }

    public static int bootsLevel(Player p, Enchantment e) {
        if (e == null) return 0;
        try {
            ItemStack boots = p.getInventory().getBoots();
            return boots == null ? 0 : boots.getEnchantmentLevel(e);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** True when gravity is vanilla (plugins/datapacks can change it via attribute in 1.20.5+). */
    public static boolean vanillaGravity(Player p) {
        return Math.abs(attribute(p, Keys.GRAVITY, 0.08) - 0.08) < 1e-4;
    }

    /** Block or null when the chunk is unloaded or (Folia) owned by another region. Never loads chunks. */
    public static Block block(World w, int x, int y, int z) {
        if (y < w.getMinHeight() || y >= w.getMaxHeight()) return null;
        int cx = x >> 4;
        int cz = z >> 4;
        if (!w.isChunkLoaded(cx, cz)) return null;
        if (Platform.FOLIA) {
            McGuardPlugin plugin = McGuardPlugin.instance();
            if (plugin != null && !plugin.scheduler().isOwned(w, cx, cz)) return null;
        }
        return w.getBlockAt(x, y, z);
    }

    public static Material type(World w, int x, int y, int z) {
        Block b = block(w, x, y, z);
        return b == null ? null : b.getType();
    }

    /** Does any block collision box intersect {@code box}? Unknown (unloaded) blocks count as solid. */
    public static boolean collides(World w, BoundingBox box, boolean unknownSolid) {
        int minX = floor(box.getMinX());
        int maxX = floor(box.getMaxX());
        int minY = floor(box.getMinY()) - 1;
        int maxY = floor(box.getMaxY());
        int minZ = floor(box.getMinZ());
        int maxZ = floor(box.getMaxZ());
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = minY; y <= maxY; y++) {
                    Block b = block(w, x, y, z);
                    if (b == null) {
                        if (unknownSolid) return true;
                        continue;
                    }
                    if (b.getType().isAir()) continue;
                    try {
                        for (BoundingBox bb : b.getCollisionShape().getBoundingBoxes()) {
                            if (bb.shift(x, y, z).overlaps(box)) return true;
                        }
                    } catch (Throwable t) {
                        if (!b.isPassable() && b.getBoundingBox().overlaps(box)) return true;
                    }
                }
            }
        }
        return false;
    }

    public static int floor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }

    public static BoundingBox box(double x, double y, double z, double width, double height) {
        double hw = width / 2.0;
        return new BoundingBox(x - hw, y, z - hw, x + hw, y + height, z + hw);
    }

    /** Is a boat, minecart or shulker close under the player (things you can stand on)? */
    public static boolean standingOnEntity(Player p, BoundingBox feet) {
        try {
            for (Entity e : p.getWorld().getNearbyEntities(feet.clone().expand(0.3, 0.6, 0.3))) {
                if (e == p) continue;
                String type = e.getType().name();
                if (type.contains("BOAT") || type.contains("RAFT") || type.contains("MINECART") || type.equals("SHULKER")
                        || type.contains("HAPPY_GHAST")) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
            // conservative
        }
        return false;
    }

    /** Snapshot of the blocks around a player at a position. */
    public static final class Env {
        public boolean ground;
        public boolean liquid;
        public boolean climb;
        public boolean web;
        public boolean ice;
        public boolean slime;
        public boolean honey;
        public boolean soulSand;
        public boolean powderSnow;
        public boolean bubble;
        public boolean bed;
        public boolean scaffolding;
        public boolean headBlocked;
        public boolean wall;
        public boolean liquidBelow;
        public boolean unknown;
    }

    public static Env sample(Player p, World w, double x, double y, double z) {
        Env env = new Env();
        double width = p.getWidth();
        double height = p.getHeight();
        double hw = width / 2.0;
        BoundingBox body = new BoundingBox(x - hw, y, z - hw, x + hw, y + height, z + hw);
        BoundingBox feet = new BoundingBox(x - hw, y - 0.08, z - hw, x + hw, y + 0.0001, z + hw);
        BoundingBox wallBox = new BoundingBox(x - hw - 0.08, y + 0.15, z - hw - 0.08, x + hw + 0.08, y + height - 0.1, z + hw + 0.08);
        BoundingBox head = new BoundingBox(x - hw, y + height, z - hw, x + hw, y + height + 0.45, z + hw);
        int minX = floor(x - hw - 0.1);
        int maxX = floor(x + hw + 0.1);
        int minZ = floor(z - hw - 0.1);
        int maxZ = floor(z + hw + 0.1);
        int minY = floor(y - 0.6) - 1;
        int maxY = floor(y + height + 0.45);
        for (int bx = minX; bx <= maxX; bx++) {
            for (int bz = minZ; bz <= maxZ; bz++) {
                for (int by = minY; by <= maxY; by++) {
                    Block b = block(w, bx, by, bz);
                    if (b == null) {
                        env.unknown = true;
                        continue;
                    }
                    Material t = b.getType();
                    if (t.isAir()) continue;
                    String n = t.name();
                    BoundingBox cell = new BoundingBox(bx, by, bz, bx + 1, by + 1, bz + 1);
                    boolean inBody = cell.overlaps(body);
                    boolean nearFeet = by >= floor(y - 0.6) && by <= floor(y + 0.1);
                    if (inBody || nearFeet) {
                        if (t == Material.WATER || t == Material.LAVA || n.equals("BUBBLE_COLUMN")
                                || n.equals("KELP") || n.equals("KELP_PLANT") || n.contains("SEAGRASS")) {
                            if (inBody) env.liquid = true;
                            if (n.equals("BUBBLE_COLUMN")) env.bubble = true;
                        }
                        if (inBody) {
                            BlockData data = b.getBlockData();
                            if (data instanceof Waterlogged && ((Waterlogged) data).isWaterlogged()) env.liquid = true;
                            if (Materials.CLIMBABLE.contains(t)) env.climb = true;
                            if (n.equals("COBWEB") || n.equals("SWEET_BERRY_BUSH")) env.web = true;
                            if (n.equals("POWDER_SNOW")) env.powderSnow = true;
                            if (n.equals("SCAFFOLDING")) env.scaffolding = true;
                        }
                        if (nearFeet) {
                            if (Materials.ICE.contains(t)) env.ice = true;
                            if (n.equals("SLIME_BLOCK")) env.slime = true;
                            if (n.equals("HONEY_BLOCK")) env.honey = true;
                            if (n.equals("SOUL_SAND") || n.equals("SOUL_SOIL")) env.soulSand = true;
                            if (n.endsWith("_BED")) env.bed = true;
                            if (n.equals("SCAFFOLDING")) env.scaffolding = true;
                            // collision of powder snow depends on boots/falling state: never trust "no ground" on it
                            if (n.equals("POWDER_SNOW")) env.powderSnow = true;
                        }
                    }
                    if (t == Material.WATER || t == Material.LAVA) {
                        if (by == floor(y - 0.1)) env.liquidBelow = true;
                        continue;
                    }
                    if (b.isPassable() && !n.equals("SCAFFOLDING")) continue;
                    try {
                        boolean honey = n.equals("HONEY_BLOCK");
                        for (BoundingBox bb : b.getCollisionShape().getBoundingBoxes()) {
                            BoundingBox s = bb.shift(bx, by, bz);
                            if (!env.ground && s.overlaps(feet)) env.ground = true;
                            if (s.overlaps(wallBox)) {
                                env.wall = true;
                                // sliding down the side of a honey block legitimately slows falling
                                if (honey) env.honey = true;
                            }
                            if (!env.headBlocked && s.overlaps(head)) env.headBlocked = true;
                        }
                    } catch (Throwable ignored) {
                        BoundingBox s = b.getBoundingBox();
                        if (s.overlaps(feet)) env.ground = true;
                        if (s.overlaps(wallBox)) env.wall = true;
                        if (s.overlaps(head)) env.headBlocked = true;
                    }
                }
            }
        }
        if (env.unknown) env.ground = true;
        if (!env.ground && standingOnEntity(p, feet)) env.ground = true;
        return env;
    }
}
