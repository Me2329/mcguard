package com.mcserver.mcguard.data;

import com.mcserver.mcguard.platform.Platform;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Online players' runtime data. */
public final class PlayerDataManager {

    private final Map<UUID, PlayerData> data = new ConcurrentHashMap<>();

    public PlayerData create(Player p) {
        PlayerData d = new PlayerData(p.getUniqueId(), p.getName(), Platform.isBedrock(p.getUniqueId()));
        d.player = p;
        try {
            if (p.getAddress() != null && p.getAddress().getAddress() != null) {
                d.ip = p.getAddress().getAddress().getHostAddress();
            }
        } catch (Throwable ignored) {
            // some mocks / hybrids have no address
        }
        PlayerData old = data.put(p.getUniqueId(), d);
        if (old != null) old.player = null;
        return d;
    }

    /** Returns the player's data, creating it if a listener fires before join (or after a reload). */
    public PlayerData get(Player p) {
        PlayerData d = data.get(p.getUniqueId());
        if (d == null) d = create(p);
        return d;
    }

    public PlayerData get(UUID uuid) {
        return data.get(uuid);
    }

    public PlayerData remove(UUID uuid) {
        PlayerData d = data.remove(uuid);
        if (d != null) d.player = null;
        return d;
    }

    public Collection<PlayerData> all() {
        return data.values();
    }

    public List<PlayerData> snapshot() {
        return new ArrayList<>(data.values());
    }

    public void clear() {
        for (PlayerData d : data.values()) d.player = null;
        data.clear();
    }
}
