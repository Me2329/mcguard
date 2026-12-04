package com.mcserver.mcguard.compat.paper;

import com.mcserver.mcguard.McGuardPlugin;
import io.papermc.paper.math.BlockPosition;
import io.papermc.paper.math.Position;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * Client translation probe ("sign probe").
 *
 * Mods ship language files. When a client renders a translatable component it
 * resolves the key against every loaded language file, so a key that only a
 * cheat client defines (for example Meteor's GUI keybind) resolves to real text
 * on that client and to the supplied fallback on everyone else.
 *
 * The probe sends a client-side fake sign containing translatable components
 * with fallbacks, opens the sign editor and closes it in the same tick. The
 * client answers with the resolved text of every line, which Paper reports as
 * an UncheckedSignChangeEvent that is cancelled here. The real world is never
 * touched; the fake block is reverted immediately.
 *
 * A vanilla control key (key.jump) is always included. If it does not resolve,
 * the client (or a protection mod, or a future vanilla change) blocks
 * resolution and the round is reported as BLOCKED instead of being trusted.
 *
 * Only available on Paper builds that have openVirtualSign + the unchecked
 * sign event (looked up reflectively because 1.20.1 Paper lacks them).
 */
public final class TranslationProbe {

    public static final String SEPARATOR = "|~|";
    public static final String FALLBACK = "∅";
    public static final String CONTROL_KEY = "key.jump";
    /** Probe entries with this prefix are keybind ids (see Signatures.KEYBIND_PREFIX). */
    public static final String KEYBIND_PREFIX = "kb:";

    private final McGuardPlugin plugin;
    private final Method openVirtualSign;
    private final Method editedPosition;
    private final Method lines;
    private final Class<? extends Event> eventClass;
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();

    private static final class Pending {
        final Location location;
        final List<List<String>> layout;
        final BiConsumer<Player, Map<String, String>> callback;
        final long sentAt = System.currentTimeMillis();

        Pending(Location location, List<List<String>> layout, BiConsumer<Player, Map<String, String>> callback) {
            this.location = location;
            this.layout = layout;
            this.callback = callback;
        }
    }

    private TranslationProbe(McGuardPlugin plugin, Method openVirtualSign, Method editedPosition, Method lines,
                             Class<? extends Event> eventClass) {
        this.plugin = plugin;
        this.openVirtualSign = openVirtualSign;
        this.editedPosition = editedPosition;
        this.lines = lines;
        this.eventClass = eventClass;
    }

    /** @return a registered probe, or {@code null} when this server cannot run it. */
    public static TranslationProbe create(McGuardPlugin plugin) {
        try {
            Class<? extends Event> event = Class.forName("io.papermc.paper.event.packet.UncheckedSignChangeEvent")
                    .asSubclass(Event.class);
            Method open = Player.class.getMethod("openVirtualSign", Position.class, Side.class);
            Method pos = event.getMethod("getEditedBlockPosition");
            Method lines = event.getMethod("lines");
            TranslationProbe probe = new TranslationProbe(plugin, open, pos, lines, event);
            Listener holder = new Listener() { };
            plugin.getServer().getPluginManager().registerEvent(event, holder, EventPriority.LOWEST,
                    (l, e) -> probe.handle(e), plugin, false);
            return probe;
        } catch (Throwable t) {
            return null;
        }
    }

    public boolean isPending(Player p) {
        return pending.containsKey(p.getUniqueId());
    }

    /**
     * Sends one probe round. Must be called on the player's own thread.
     *
     * @param keys         translation keys to test, or {@code kb:}-prefixed keybind ids
     *                     (the control key is added automatically). A translation key
     *                     the client echoes back verbatim is reported as its raw key.
     * @param keysPerLine  keys per sign line (keep small: lines are capped at 384 chars)
     * @param callback     receives key -> resolved text (null = not present on the client),
     *                     or an empty map on timeout
     * @return false when the round could not be sent right now
     */
    public boolean send(Player p, List<String> keys, int keysPerLine, BiConsumer<Player, Map<String, String>> callback) {
        // InventoryView became an interface in 1.21, so the caller (which tracks
        // open containers itself) guarantees no container screen is open.
        if (pending.containsKey(p.getUniqueId())) return false;
        Material signType = Material.getMaterial("OAK_SIGN");
        if (signType == null) return false;

        Location feet = p.getLocation();
        World world = feet.getWorld();
        if (world == null) return false;
        int y = Math.max(world.getMinHeight() + 1, feet.getBlockY() - 4);
        Location at = new Location(world, feet.getBlockX(), y, feet.getBlockZ());

        int perLine = Math.max(1, Math.min(4, keysPerLine));
        List<String> all = new ArrayList<>();
        all.add(CONTROL_KEY);
        all.addAll(keys);
        List<List<String>> layout = new ArrayList<>();
        List<Component> components = new ArrayList<>();
        int cursor = 0;
        for (int line = 0; line < 4; line++) {
            List<String> lineKeys = new ArrayList<>();
            TextComponent.Builder builder = Component.text();
            for (int i = 0; i < perLine && cursor < all.size(); i++, cursor++) {
                String key = all.get(cursor);
                if (i > 0) builder.append(Component.text(SEPARATOR));
                if (key.startsWith(KEYBIND_PREFIX)) {
                    // an unknown keybind renders as its raw id; a registered one as the bound key
                    builder.append(Component.keybind(key.substring(KEYBIND_PREFIX.length())));
                } else {
                    builder.append(Component.translatable().key(key).fallback(FALLBACK).build());
                }
                lineKeys.add(key);
            }
            layout.add(lineKeys);
            components.add(builder.build());
        }

        Pending entry = new Pending(at, layout, callback);
        pending.put(p.getUniqueId(), entry);
        try {
            p.sendBlockChange(at, signType.createBlockData());
            p.sendSignChange(at, components);
            openVirtualSign.invoke(p, Position.block(at.getBlockX(), at.getBlockY(), at.getBlockZ()), Side.FRONT);
            p.closeInventory();
        } catch (Throwable t) {
            pending.remove(p.getUniqueId());
            restore(p, at);
            return false;
        }
        plugin.scheduler().entityLater(p, () -> timeout(p, entry), 100L);
        return true;
    }

    private void timeout(Player p, Pending entry) {
        if (pending.remove(p.getUniqueId(), entry)) {
            restore(p, entry.location);
            entry.callback.accept(p, new LinkedHashMap<>());
        }
    }

    private void restore(Player p, Location at) {
        try {
            Block real = at.getBlock();
            p.sendBlockChange(at, real.getBlockData());
        } catch (Throwable ignored) {
            // the chunk re-sync on movement fixes it anyway
        }
    }

    private void handle(Event event) {
        if (!eventClass.isInstance(event)) return;
        Player p;
        try {
            p = (Player) event.getClass().getMethod("getPlayer").invoke(event);
        } catch (Throwable t) {
            return;
        }
        if (p == null) return;
        Pending entry = pending.get(p.getUniqueId());
        if (entry == null) return;
        try {
            BlockPosition pos = (BlockPosition) editedPosition.invoke(event);
            if (pos.blockX() != entry.location.getBlockX() || pos.blockY() != entry.location.getBlockY()
                    || pos.blockZ() != entry.location.getBlockZ()) {
                return;
            }
            if (event instanceof Cancellable) ((Cancellable) event).setCancelled(true);
            if (!pending.remove(p.getUniqueId(), entry)) return;
            @SuppressWarnings("unchecked")
            List<Component> got = (List<Component>) lines.invoke(event);
            Map<String, String> result = new LinkedHashMap<>();
            for (int line = 0; line < entry.layout.size(); line++) {
                List<String> keys = entry.layout.get(line);
                if (keys.isEmpty()) continue;
                String text = line < got.size() ? PaperFeatures.plain(got.get(line)) : "";
                String[] parts = text.split(java.util.regex.Pattern.quote(SEPARATOR), -1);
                for (int i = 0; i < keys.size(); i++) {
                    String key = keys.get(i);
                    String value = i < parts.length ? parts[i] : FALLBACK;
                    boolean missing = FALLBACK.equals(value)
                            || (key.startsWith(KEYBIND_PREFIX) && value.equals(key.substring(KEYBIND_PREFIX.length())));
                    result.put(key, missing ? null : value);
                }
            }
            result.put("#latency-ms", Long.toString(System.currentTimeMillis() - entry.sentAt));
            restore(p, entry.location);
            entry.callback.accept(p, result);
        } catch (Throwable t) {
            pending.remove(p.getUniqueId());
            restore(p, entry.location);
        }
    }

    public void clear(UUID uuid) {
        pending.remove(uuid);
    }
}
