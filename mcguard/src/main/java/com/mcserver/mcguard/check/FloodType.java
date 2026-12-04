package com.mcserver.mcguard.check;

import java.util.Locale;

/** Event families counted by the packet-flood guard, with default per-second limits. */
public enum FloodType {
    INTERACT(45),
    ENTITY(40),
    ANIMATION(70),
    PLACE(30),
    BREAK(35),
    DIG(60),
    INVENTORY(60),
    HELD(80),
    DROP(30),
    SWAP(30),
    CHAT(6),
    COMMAND(10),
    TAB(25),
    BOOK(3),
    SIGN(8),
    CHANNEL(40),
    RESPAWN(5),
    MOVE(120);

    public final int defaultLimit;

    FloodType(int defaultLimit) {
        this.defaultLimit = defaultLimit;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }
}
