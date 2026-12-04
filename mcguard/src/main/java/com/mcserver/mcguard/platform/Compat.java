package com.mcserver.mcguard.platform;

import com.mcserver.mcguard.compat.paper.PaperFeatures;
import com.mcserver.mcguard.util.Materials;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Method;

/**
 * One entry point for every API that differs between server software. Callers
 * never touch Paper classes directly; each method picks the best available
 * implementation and degrades gracefully.
 */
public final class Compat {

    private static volatile Method spigotHandle;
    private static volatile Object actionBarType;
    private static volatile Method fromLegacy;
    private static volatile Method sendWithType;
    private static volatile boolean spigotActionBarFailed;

    private Compat() { }

    /** Folia requires teleportAsync; plain Bukkit only has teleport. */
    public static void teleport(Player p, Location to) {
        if (Platform.TELEPORT_ASYNC) {
            PaperFeatures.teleport(p, to);
        } else {
            p.teleport(to);
        }
    }

    /** Client brand when the server exposes it, otherwise {@code null}. */
    public static String brand(Player p) {
        if (!Platform.BRAND_API) return null;
        try {
            if (Platform.PAPER) return PaperFeatures.brand(p);
            Object v = Player.class.getMethod("getClientBrandName").invoke(p);
            return v == null ? null : v.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean riptiding(Player p, long lastRiptideMs) {
        if (Platform.RIPTIDE_API) {
            try {
                if (PaperFeatures.riptiding(p)) return true;
            } catch (Throwable ignored) {
                // fall back to the event timestamp
            }
        }
        return System.currentTimeMillis() - lastRiptideMs < 3000L;
    }

    public static boolean climbing(Player p) {
        if (Platform.CLIMBING_API) {
            try {
                return PaperFeatures.climbing(p);
            } catch (Throwable ignored) {
                // fall back to block lookup
            }
        }
        try {
            Location l = p.getLocation();
            return Materials.CLIMBABLE.contains(l.getBlock().getType());
        } catch (Throwable t) {
            return false;
        }
    }

    /** @return TRUE/FALSE when the server reports critical hits, {@code null} when it cannot. */
    public static Boolean critical(EntityDamageByEntityEvent e) {
        if (!Platform.CRITICAL_API) return null;
        try {
            return PaperFeatures.critical(e);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Serialized size of an item in bytes, or -1 when unsupported. */
    public static int itemBytes(ItemStack item) {
        if (!Platform.ITEM_BYTES || item == null) return -1;
        try {
            return PaperFeatures.itemBytes(item);
        } catch (Throwable t) {
            return -1;
        }
    }

    public static void kick(Player p, String legacyReason) {
        if (Platform.ADVENTURE) {
            try {
                PaperFeatures.kick(p, legacyReason);
                return;
            } catch (Throwable ignored) {
                // fall back to the String overload
            }
        }
        p.kickPlayer(legacyReason);
    }

    public static void clickable(CommandSender to, String text, String hover, String command) {
        if (Platform.ADVENTURE) {
            try {
                PaperFeatures.clickable(to, text, hover, command);
                return;
            } catch (Throwable ignored) {
                // fall back to plain text
            }
        }
        to.sendMessage(text);
    }

    /** Action bar on Paper (Adventure) or Spigot (BungeeCord chat via reflection). */
    public static void actionBar(Player p, String legacyText) {
        if (Platform.ADVENTURE) {
            try {
                PaperFeatures.actionBar(p, legacyText);
                return;
            } catch (Throwable ignored) {
                // try the Spigot path
            }
        }
        if (spigotActionBarFailed) return;
        try {
            if (spigotHandle == null) {
                spigotHandle = Player.class.getMethod("spigot");
                Class<?> typeClass = Class.forName("net.md_5.bungee.api.ChatMessageType");
                Class<?> textComponent = Class.forName("net.md_5.bungee.api.chat.TextComponent");
                Class<?> baseComponent = Class.forName("net.md_5.bungee.api.chat.BaseComponent");
                Class<?> baseArray = java.lang.reflect.Array.newInstance(baseComponent, 0).getClass();
                for (Object constant : typeClass.getEnumConstants()) {
                    if ("ACTION_BAR".equals(String.valueOf(constant))) actionBarType = constant;
                }
                fromLegacy = textComponent.getMethod("fromLegacyText", String.class);
                Class<?> spigotClass = Class.forName("org.bukkit.entity.Player$Spigot");
                sendWithType = spigotClass.getMethod("sendMessage", typeClass, baseArray);
            }
            Object spigot = spigotHandle.invoke(p);
            Object components = fromLegacy.invoke(null, legacyText);
            sendWithType.invoke(spigot, actionBarType, components);
        } catch (Throwable t) {
            spigotActionBarFailed = true;
        }
    }
}
