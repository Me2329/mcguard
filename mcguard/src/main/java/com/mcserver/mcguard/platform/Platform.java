package com.mcserver.mcguard.platform;

import org.bukkit.Bukkit;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Runtime feature detection.
 *
 * McGuard ships ONE jar for every Bukkit-family server from 1.20 to 26.x
 * (CraftBukkit, Spigot, Paper, Purpur, Pufferfish, Leaf, Folia and hybrids such
 * as Arclight/Mohist). Instead of guessing from the server name, every optional
 * API is probed once here by reflection, and code paths that need it are only
 * taken when the probe succeeded. Paper-only code lives in
 * {@code compat.paper} and is never class-loaded unless the matching flag is
 * true, so a missing API can never throw NoClassDefFoundError.
 */
public final class Platform {

    public static final boolean FOLIA = classExists("io.papermc.paper.threadedregions.RegionizedServer");
    public static final boolean PURPUR = classExists("org.purpurmc.purpur.PurpurConfig");
    /** Paper (or a fork of it): has the Paper event API. */
    public static final boolean PAPER = classExists("io.papermc.paper.event.player.AsyncChatEvent");

    public static final boolean ADVENTURE = adventure();
    public static final boolean REGION_SCHEDULERS = hasMethod("org.bukkit.Server", "getGlobalRegionScheduler");
    public static final boolean BRAND_API = hasMethod("org.bukkit.entity.Player", "getClientBrandName");
    public static final boolean TPS_API = hasMethod("org.bukkit.Server", "getTPS");
    public static final boolean MSPT_API = hasMethod("org.bukkit.Server", "getAverageTickTime");
    public static final boolean CRITICAL_API = hasMethod("org.bukkit.event.entity.EntityDamageByEntityEvent", "isCritical");
    public static final boolean TELEPORT_ASYNC = hasMethod("org.bukkit.entity.Entity", "teleportAsync", "org.bukkit.Location");
    public static final boolean RIPTIDE_API = hasMethod("org.bukkit.entity.LivingEntity", "isRiptiding");
    public static final boolean CLIMBING_API = hasMethod("org.bukkit.entity.LivingEntity", "isClimbing");
    public static final boolean ITEM_BYTES = hasMethod("org.bukkit.inventory.ItemStack", "serializeAsBytes");
    public static final boolean CHAT_EVENT = PAPER && ADVENTURE;
    public static final boolean TAB_EVENT = classExists("com.destroystokyo.paper.event.server.AsyncTabCompleteEvent");
    public static final boolean ELYTRA_BOOST_EVENT = classExists("com.destroystokyo.paper.event.player.PlayerElytraBoostEvent");
    /** Paper's pre-attack event: fires only for real attack packets, before any damage logic. */
    public static final boolean PRE_ATTACK_EVENT = classExists("io.papermc.paper.event.player.PrePlayerAttackEntityEvent");
    public static final boolean VIRTUAL_SIGN = ADVENTURE
            && classExists("io.papermc.paper.event.packet.UncheckedSignChangeEvent")
            && hasMethod("org.bukkit.entity.Player", "openVirtualSign",
                    "io.papermc.paper.math.Position", "org.bukkit.block.sign.Side");
    public static final boolean FLOODGATE = classExists("org.geysermc.floodgate.api.FloodgateApi");

    private static final int[] VERSION = parseVersion();

    private Platform() { }

    public static boolean classExists(String name) {
        try {
            Class.forName(name, false, Platform.class.getClassLoader());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasMethod(String owner, String name, String... params) {
        try {
            Class<?> c = Class.forName(owner, false, Platform.class.getClassLoader());
            Class<?>[] types = new Class<?>[params.length];
            for (int i = 0; i < params.length; i++) {
                types[i] = Class.forName(params[i], false, Platform.class.getClassLoader());
            }
            c.getMethod(name, types);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean adventure() {
        try {
            Class<?> audience = Class.forName("net.kyori.adventure.audience.Audience", false, Platform.class.getClassLoader());
            return audience.isAssignableFrom(org.bukkit.command.CommandSender.class);
        } catch (Throwable t) {
            return false;
        }
    }

    private static int[] parseVersion() {
        String v;
        try {
            v = Bukkit.getBukkitVersion();
        } catch (Throwable t) {
            v = null;
        }
        int[] out = {0, 0, 0};
        if (v == null) return out;
        int dash = v.indexOf('-');
        String core = dash > 0 ? v.substring(0, dash) : v;
        String[] parts = core.split("\\.");
        for (int i = 0; i < Math.min(3, parts.length); i++) {
            StringBuilder digits = new StringBuilder();
            for (char c : parts[i].toCharArray()) {
                if (Character.isDigit(c)) digits.append(c); else break;
            }
            if (digits.length() == 0) break;
            try {
                out[i] = Integer.parseInt(digits.toString());
            } catch (NumberFormatException e) {
                break;
            }
        }
        return out;
    }

    /** True when the running Minecraft version is at least major.minor.patch (26.x > 1.21.x). */
    public static boolean atLeast(int major, int minor, int patch) {
        if (VERSION[0] != major) return VERSION[0] > major;
        if (VERSION[1] != minor) return VERSION[1] > minor;
        return VERSION[2] >= patch;
    }

    public static String minecraftVersion() {
        return VERSION[2] == 0 ? VERSION[0] + "." + VERSION[1] : VERSION[0] + "." + VERSION[1] + "." + VERSION[2];
    }

    /** "Paper", "Purpur", "Folia", "CraftBukkit", ... as the server reports itself. */
    public static String software() {
        try {
            String name = Bukkit.getName();
            if (FOLIA && !name.toLowerCase(Locale.ROOT).contains("folia")) return name + " (Folia)";
            return name;
        } catch (Throwable t) {
            return "unknown";
        }
    }

    public static String serverVersion() {
        try {
            return Bukkit.getVersion();
        } catch (Throwable t) {
            return "unknown";
        }
    }

    /** Hybrid Forge/NeoForge + Bukkit servers (Arclight, Mohist, Youer, Magma...). */
    public static boolean hybrid() {
        return classExists("net.minecraftforge.common.MinecraftForge")
                || classExists("net.neoforged.neoforge.common.NeoForge")
                || classExists("net.fabricmc.loader.api.FabricLoader");
    }

    public static List<String> features() {
        List<String> f = new ArrayList<>();
        add(f, "folia-regions", FOLIA);
        add(f, "paper-api", PAPER);
        add(f, "purpur", PURPUR);
        add(f, "adventure", ADVENTURE);
        add(f, "region-schedulers", REGION_SCHEDULERS);
        add(f, "client-brand", BRAND_API);
        add(f, "tps", TPS_API);
        add(f, "mspt", MSPT_API);
        add(f, "critical-hits", CRITICAL_API);
        add(f, "teleport-async", TELEPORT_ASYNC);
        add(f, "riptide", RIPTIDE_API);
        add(f, "climbing", CLIMBING_API);
        add(f, "item-bytes", ITEM_BYTES);
        add(f, "chat-event", CHAT_EVENT);
        add(f, "tab-event", TAB_EVENT);
        add(f, "elytra-boost", ELYTRA_BOOST_EVENT);
        add(f, "pre-attack", PRE_ATTACK_EVENT);
        add(f, "translation-probe", VIRTUAL_SIGN);
        add(f, "floodgate", FLOODGATE);
        return f;
    }

    private static void add(List<String> out, String name, boolean on) {
        out.add((on ? "+" : "-") + name);
    }

    /** Geyser/Floodgate (Bedrock) players. */
    public static boolean isBedrock(UUID uuid) {
        if (uuid == null) return false;
        if (FLOODGATE) {
            try {
                Class<?> api = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
                Object instance = api.getMethod("getInstance").invoke(null);
                Method m = api.getMethod("isFloodgatePlayer", UUID.class);
                Object r = m.invoke(instance, uuid);
                if (r instanceof Boolean) return (Boolean) r;
            } catch (Throwable ignored) {
                // fall through to the UUID heuristic
            }
        }
        // Floodgate UUIDs are 00000000-0000-0000-xxxx-xxxxxxxxxxxx
        return uuid.getMostSignificantBits() == 0L;
    }
}
