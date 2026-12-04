package com.mcserver.mcguard.compat.paper;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Direct calls into Paper-only API. Every method is guarded by a
 * {@link com.mcserver.mcguard.platform.Platform} flag at the call site, so this
 * class is never loaded on Spigot/CraftBukkit.
 */
public final class PaperFeatures {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();

    private PaperFeatures() { }

    public static String brand(Player p) {
        return p.getClientBrandName();
    }

    public static boolean riptiding(Player p) {
        return p.isRiptiding();
    }

    public static boolean climbing(Player p) {
        return p.isClimbing();
    }

    public static double tps() {
        return Bukkit.getTPS()[0];
    }

    public static double mspt() {
        return Bukkit.getAverageTickTime();
    }

    public static boolean critical(EntityDamageByEntityEvent e) {
        return e.isCritical();
    }

    public static void teleport(Player p, Location to) {
        p.teleportAsync(to);
    }

    public static int itemBytes(ItemStack item) {
        return item.serializeAsBytes().length;
    }

    public static void actionBar(Player p, String legacyText) {
        p.sendActionBar(LEGACY.deserialize(legacyText));
    }

    /** Chat line with a hover tooltip that runs {@code command} when clicked. */
    public static void clickable(CommandSender to, String legacyText, String legacyHover, String command) {
        Component c = LEGACY.deserialize(legacyText);
        if (legacyHover != null && !legacyHover.isEmpty()) {
            c = c.hoverEvent(HoverEvent.showText(LEGACY.deserialize(legacyHover)));
        }
        if (command != null && !command.isEmpty()) {
            c = c.clickEvent(ClickEvent.runCommand(command));
        }
        to.sendMessage(c);
    }

    public static void kick(Player p, String legacyReason) {
        p.kick(LEGACY.deserialize(legacyReason));
    }

    public static String plain(Component c) {
        return c == null ? "" : PlainTextComponentSerializer.plainText().serialize(c);
    }
}
