package com.mcserver.mcguard.check;

import java.util.Locale;

public enum CheckCategory {
    MOVEMENT("Movement", "&b"),
    COMBAT("Combat", "&c"),
    WORLD("World", "&a"),
    VISION("X-Ray & ESP", "&d"),
    PLAYER("Player & Packets", "&e"),
    CLIENT("Client", "&6"),
    NETWORK("Network", "&9");

    public final String display;
    public final String color;

    CheckCategory(String display, String color) {
        this.display = display;
        this.color = color;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static CheckCategory byId(String s) {
        if (s == null) return null;
        String n = s.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        if (n.equals("XRAY") || n.equals("ESP")) return VISION;
        if (n.equals("PACKETS") || n.equals("PACKET")) return PLAYER;
        for (CheckCategory c : values()) {
            if (c.name().equals(n)) return c;
        }
        return null;
    }
}
