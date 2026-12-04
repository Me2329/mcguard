package com.mcserver.mcguard.client;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.FloodType;
import com.mcserver.mcguard.data.PlayerData;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.nio.charset.StandardCharsets;

/** Feeds {@link ClientIntel}: joins, channel registrations, the brand payload and resource pack answers. */
public final class ClientListener implements Listener, PluginMessageListener {

    public static final String BRAND_CHANNEL = "minecraft:brand";

    private final McGuardPlugin plugin;
    private final ClientIntel intel;

    public ClientListener(McGuardPlugin plugin, ClientIntel intel) {
        this.plugin = plugin;
        this.intel = intel;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        PlayerData d = plugin.players().get(p.getUniqueId());
        if (d != null) intel.onJoin(p, d);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRegister(PlayerRegisterChannelEvent e) {
        Player p = e.getPlayer();
        PlayerData d = plugin.players().get(p.getUniqueId());
        if (d == null) return;
        plugin.flood().hit(p, d, FloodType.CHANNEL);
        intel.onChannel(p, e.getChannel());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPack(PlayerResourcePackStatusEvent e) {
        intel.onPackStatus(e.getPlayer(), e.getStatus().name());
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!BRAND_CHANNEL.equals(channel) || player == null) return;
        String brand = readString(message);
        if (brand != null) intel.onBrand(player, brand, "channel");
    }

    /** Reads a VarInt-prefixed UTF-8 string, or null if the payload is malformed. */
    static String readString(byte[] data) {
        if (data == null || data.length == 0) return null;
        int value = 0;
        int pos = 0;
        int shift = 0;
        while (true) {
            if (pos >= data.length || shift > 28) return null;
            byte b = data[pos++];
            value |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) break;
            shift += 7;
        }
        if (value < 0 || value > 32_767 || pos + value > data.length) return null;
        return new String(data, pos, value, StandardCharsets.UTF_8);
    }
}
