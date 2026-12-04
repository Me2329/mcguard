package com.mcserver.mcguard.util;

import org.bukkit.Material;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * Material groups, built BY NAME.
 *
 * Referencing {@code Material.SOME_CONSTANT} directly compiles to a field
 * access that throws {@link NoSuchFieldError} at runtime if Mojang renames or
 * removes the block (GRASS became SHORT_GRASS in 1.20.3, for example). Looking
 * names up with {@link Material#getMaterial(String)} simply skips anything the
 * running version does not have, so one jar works from 1.20 to 26.x.
 */
public final class Materials {

    public static final Set<Material> STONE_LIKE = of(
            "STONE", "DEEPSLATE", "TUFF", "GRANITE", "DIORITE", "ANDESITE", "CALCITE",
            "NETHERRACK", "BASALT", "BLACKSTONE", "SMOOTH_BASALT", "DRIPSTONE_BLOCK");

    /** Blocks a bait ore may replace: opaque, natural, never falls, never flows. */
    public static final Set<Material> BAIT_HOSTS = of(
            "STONE", "DEEPSLATE", "TUFF", "GRANITE", "DIORITE", "ANDESITE",
            "NETHERRACK", "BLACKSTONE", "BASALT");

    public static final Set<Material> VALUABLE_ORES = of(
            "DIAMOND_ORE", "DEEPSLATE_DIAMOND_ORE", "EMERALD_ORE", "DEEPSLATE_EMERALD_ORE",
            "ANCIENT_DEBRIS", "GOLD_ORE", "DEEPSLATE_GOLD_ORE");

    public static final Set<Material> ALL_ORES = of(
            "DIAMOND_ORE", "DEEPSLATE_DIAMOND_ORE", "EMERALD_ORE", "DEEPSLATE_EMERALD_ORE",
            "ANCIENT_DEBRIS", "GOLD_ORE", "DEEPSLATE_GOLD_ORE", "NETHER_GOLD_ORE",
            "IRON_ORE", "DEEPSLATE_IRON_ORE", "COPPER_ORE", "DEEPSLATE_COPPER_ORE",
            "COAL_ORE", "DEEPSLATE_COAL_ORE", "LAPIS_ORE", "DEEPSLATE_LAPIS_ORE",
            "REDSTONE_ORE", "DEEPSLATE_REDSTONE_ORE", "NETHER_QUARTZ_ORE");

    public static final Set<Material> CLIMBABLE = of(
            "LADDER", "VINE", "WEEPING_VINES", "WEEPING_VINES_PLANT", "TWISTING_VINES",
            "TWISTING_VINES_PLANT", "CAVE_VINES", "CAVE_VINES_PLANT", "SCAFFOLDING");

    public static final Set<Material> LIQUID_LIKE = of(
            "WATER", "LAVA", "BUBBLE_COLUMN", "KELP", "KELP_PLANT", "SEAGRASS", "TALL_SEAGRASS");

    /** Landing on these legitimately cancels or resets fall damage. */
    public static final Set<Material> SOFT_LANDING = of(
            "WATER", "LAVA", "COBWEB", "SLIME_BLOCK", "HONEY_BLOCK", "POWDER_SNOW", "SCAFFOLDING",
            "LADDER", "VINE", "HAY_BLOCK", "SWEET_BERRY_BUSH", "BUBBLE_COLUMN", "TWISTING_VINES",
            "TWISTING_VINES_PLANT", "WEEPING_VINES", "WEEPING_VINES_PLANT", "CAVE_VINES",
            "CAVE_VINES_PLANT", "BIG_DRIPLEAF");

    /** Blocks that slow or hold a player (movement checks pause on them). */
    public static final Set<Material> STICKY = of(
            "COBWEB", "SWEET_BERRY_BUSH", "POWDER_SNOW", "HONEY_BLOCK", "SOUL_SAND");

    public static final Set<Material> ICE = of("ICE", "PACKED_ICE", "BLUE_ICE", "FROSTED_ICE");

    public static final Set<Material> BOUNCY = of("SLIME_BLOCK");

    /** Items whose "use" (right-click hold) slows the player to ~20% speed. */
    public static final Set<Material> SLOWING_USE = of(
            "BOW", "CROSSBOW", "SHIELD", "TRIDENT", "SPYGLASS", "GOAT_HORN", "BRUSH",
            "POTION", "MILK_BUCKET", "HONEY_BOTTLE", "OMINOUS_BOTTLE");

    public static final Set<Material> CONTAINERS = of(
            "CHEST", "TRAPPED_CHEST", "BARREL", "ENDER_CHEST", "FURNACE", "BLAST_FURNACE", "SMOKER",
            "HOPPER", "DROPPER", "DISPENSER", "BREWING_STAND", "CRAFTER");

    private Materials() { }

    public static Set<Material> of(String... names) {
        EnumSet<Material> set = EnumSet.noneOf(Material.class);
        for (String n : names) {
            Material m = Material.getMaterial(n);
            if (m != null) set.add(m);
        }
        return java.util.Collections.unmodifiableSet(set);
    }

    /** Builds a set from user config, ignoring unknown names. */
    public static Set<Material> fromNames(Collection<String> names) {
        EnumSet<Material> set = EnumSet.noneOf(Material.class);
        for (String n : names) {
            if (n == null) continue;
            Material m = Material.matchMaterial(n.trim().toUpperCase(Locale.ROOT));
            if (m != null) set.add(m);
        }
        return set;
    }

    public static Material byName(String name) {
        return name == null ? null : Material.getMaterial(name);
    }

    public static boolean isBed(Material m) {
        return m != null && m.name().endsWith("_BED");
    }

    public static boolean isShulker(Material m) {
        return m != null && m.name().endsWith("SHULKER_BOX");
    }

    public static boolean isContainer(Material m) {
        return m != null && (CONTAINERS.contains(m) || isShulker(m));
    }

    public static boolean isSoftLanding(Material m) {
        return m != null && (SOFT_LANDING.contains(m) || isBed(m));
    }

    public static boolean isBouncy(Material m) {
        return m != null && (BOUNCY.contains(m) || isBed(m));
    }

    /** True for items that slow the player while in use. */
    public static boolean slowsWhenUsed(Material m) {
        if (m == null) return false;
        if (SLOWING_USE.contains(m)) return true;
        try {
            return m.isEdible();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Pretty "Deepslate Diamond Ore" from DEEPSLATE_DIAMOND_ORE. */
    public static String pretty(Material m) {
        if (m == null) return "?";
        String[] parts = m.name().toLowerCase(Locale.ROOT).split("_");
        StringBuilder b = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (b.length() > 0) b.append(' ');
            b.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return b.toString();
    }
}
