package com.mcserver.mcguard.util;

import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.potion.PotionEffectType;

import java.lang.reflect.Field;

/**
 * Registry lookups by key.
 *
 * Constant names changed across versions (FAST_DIGGING -> HASTE, DIG_SPEED ->
 * EFFICIENCY, GENERIC_MOVEMENT_SPEED -> MOVEMENT_SPEED) and even the registry
 * fields differ (Spigot 26.x has Registry.EFFECT only, Paper 1.20.1 has
 * POTION_EFFECT_TYPE only). Fields are therefore found reflectively and values
 * are looked up by their stable minecraft: key, trying every historical key.
 */
public final class Keys {

    private static final Registry<?> EFFECTS = registry("EFFECT", "MOB_EFFECT", "POTION_EFFECT_TYPE");
    private static final Registry<?> ENCHANTMENTS = registry("ENCHANTMENT");
    private static final Registry<?> ATTRIBUTES = registry("ATTRIBUTE");

    public static final PotionEffectType SPEED = effect("speed");
    public static final PotionEffectType SLOWNESS = effect("slowness");
    public static final PotionEffectType HASTE = effect("haste");
    public static final PotionEffectType JUMP_BOOST = effect("jump_boost");
    public static final PotionEffectType LEVITATION = effect("levitation");
    public static final PotionEffectType SLOW_FALLING = effect("slow_falling");
    public static final PotionEffectType DOLPHINS_GRACE = effect("dolphins_grace");
    public static final PotionEffectType BLINDNESS = effect("blindness");
    public static final PotionEffectType INVISIBILITY = effect("invisibility");
    public static final PotionEffectType GLOWING = effect("glowing");

    public static final Enchantment DEPTH_STRIDER = enchantment("depth_strider");
    public static final Enchantment SOUL_SPEED = enchantment("soul_speed");
    public static final Enchantment FEATHER_FALLING = enchantment("feather_falling");

    public static final Attribute MOVEMENT_SPEED = attribute("movement_speed", "generic.movement_speed");
    public static final Attribute JUMP_STRENGTH = attribute("jump_strength", "generic.jump_strength");
    public static final Attribute STEP_HEIGHT = attribute("step_height", "generic.step_height");
    public static final Attribute GRAVITY = attribute("gravity", "generic.gravity");
    public static final Attribute SAFE_FALL = attribute("safe_fall_distance", "generic.safe_fall_distance");
    public static final Attribute FALL_MULTIPLIER = attribute("fall_damage_multiplier", "generic.fall_damage_multiplier");
    public static final Attribute ENTITY_RANGE = attribute("entity_interaction_range", "player.entity_interaction_range");
    public static final Attribute BLOCK_RANGE = attribute("block_interaction_range", "player.block_interaction_range");
    public static final Attribute SCALE = attribute("scale", "generic.scale");

    private Keys() { }

    private static Registry<?> registry(String... fields) {
        for (String f : fields) {
            try {
                Field field = Registry.class.getField(f);
                Object v = field.get(null);
                if (v instanceof Registry) return (Registry<?>) v;
            } catch (Throwable ignored) {
                // try the next name
            }
        }
        return null;
    }

    private static Keyed lookup(Registry<?> registry, String... keys) {
        if (registry == null) return null;
        for (String k : keys) {
            try {
                Keyed v = registry.get(NamespacedKey.minecraft(k));
                if (v != null) return v;
            } catch (Throwable ignored) {
                // try the next key
            }
        }
        return null;
    }

    public static PotionEffectType effect(String... keys) {
        Keyed k = lookup(EFFECTS, keys);
        return k instanceof PotionEffectType ? (PotionEffectType) k : null;
    }

    public static Enchantment enchantment(String... keys) {
        Keyed k = lookup(ENCHANTMENTS, keys);
        return k instanceof Enchantment ? (Enchantment) k : null;
    }

    public static Attribute attribute(String... keys) {
        Keyed k = lookup(ATTRIBUTES, keys);
        return k instanceof Attribute ? (Attribute) k : null;
    }

    /** "minecraft:speed" style key of any registry value, without calling version-specific methods. */
    public static String key(Object value) {
        if (value instanceof Keyed) {
            try {
                return ((Keyed) value).getKey().toString();
            } catch (Throwable ignored) {
                // fall through
            }
        }
        return String.valueOf(value);
    }
}
