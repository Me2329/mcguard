package com.mcserver.mcguard.check;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Every detection McGuard can raise. The id doubles as the config key under {@code checks.}. */
public enum CheckType {
    // --- movement -----------------------------------------------------------------
    SPEED("speed", "Speed", CheckCategory.MOVEMENT, 1.0, "Horizontal speed above what the player's state allows (effects, attributes, ice, knockback)"),
    FLIGHT("flight", "Flight", CheckCategory.MOVEMENT, 1.2, "Hovering or rising higher than a jump allows without a legitimate source"),
    GLIDE("glide", "Glide", CheckCategory.MOVEMENT, 1.0, "Elytra flight that ignores physics: hovering, climbing or over-speed without rockets"),
    NOFALL("nofall", "NoFall", CheckCategory.MOVEMENT, 1.0, "Landing from a damaging height without taking fall damage, or spoofing ground"),
    INVALIDMOVE("invalidmove", "InvalidMove", CheckCategory.MOVEMENT, 2.0, "NaN/infinite coordinates or impossible single-move distances"),
    STEP("step", "Step", CheckCategory.MOVEMENT, 1.0, "Stepping up more than the step height in a single move"),
    JESUS("jesus", "Jesus", CheckCategory.MOVEMENT, 1.0, "Walking on top of water or lava"),
    SPIDER("spider", "Spider", CheckCategory.MOVEMENT, 1.0, "Climbing walls without ladders, vines or scaffolding"),
    TIMER("timer", "Timer", CheckCategory.MOVEMENT, 1.0, "Sending movement faster than 20 ticks per second"),
    NOSLOW("noslow", "NoSlow", CheckCategory.MOVEMENT, 0.8, "Full speed while eating, drinking, blocking or drawing a bow"),
    VEHICLE("vehicle", "Vehicle", CheckCategory.MOVEMENT, 1.0, "Boat/horse flight and impossible vehicle movement"),
    PHASE("phase", "Phase", CheckCategory.MOVEMENT, 1.5, "Moving into or through solid blocks"),
    FASTCLIMB("fastclimb", "FastClimb", CheckCategory.MOVEMENT, 1.0, "Climbing ladders, vines and weeping/twisting vines faster than 0.12 blocks per tick"),
    NOWEB("noweb", "NoWeb", CheckCategory.MOVEMENT, 1.0, "Moving at normal speed inside cobwebs"),
    // --- combat -------------------------------------------------------------------
    REACH("reach", "Reach", CheckCategory.COMBAT, 1.3, "Hitting from further than the interaction range (lag compensated)"),
    KILLAURA("killaura", "KillAura", CheckCategory.COMBAT, 1.4, "Hitting entities the player is not looking at"),
    MULTIAURA("multiaura", "MultiAura", CheckCategory.COMBAT, 1.4, "Hitting several targets in directions no human can switch between"),
    WALLHIT("wallhit", "WallHit", CheckCategory.COMBAT, 1.2, "Hitting entities through solid blocks"),
    AIM("aim", "Aim", CheckCategory.COMBAT, 0.8, "Rotation patterns of aimbots/aim-assist: GCD breaks, snaps, robotic smoothness"),
    AUTOCLICKER("autoclicker", "AutoClicker", CheckCategory.COMBAT, 1.0, "Click rates and rhythms beyond human ability"),
    CRITICALS("criticals", "Criticals", CheckCategory.COMBAT, 1.0, "Critical hits without a real jump"),
    VELOCITY("velocity", "Velocity", CheckCategory.COMBAT, 1.2, "Ignoring or reducing knockback (anti-KB)"),
    FASTUSE("fastuse", "FastUse", CheckCategory.COMBAT, 1.0, "Eating, drinking or drawing bows faster than possible"),
    AUTOTOTEM("autototem", "AutoTotem", CheckCategory.COMBAT, 1.5, "Refilling the offhand totem faster than a human can react after a pop"),
    CRYSTALAURA("crystalaura", "CrystalAura", CheckCategory.COMBAT, 1.5, "Breaking end crystals before the client could see them (ID prediction) or at inhuman rates"),
    // --- world --------------------------------------------------------------------
    FASTBREAK("fastbreak", "FastBreak", CheckCategory.WORLD, 1.0, "Breaking blocks faster than the tool/effects allow"),
    NUKER("nuker", "Nuker", CheckCategory.WORLD, 1.3, "Breaking many blocks at once, behind the player or out of reach"),
    FASTPLACE("fastplace", "FastPlace", CheckCategory.WORLD, 1.0, "Placing blocks faster than the client allows"),
    SCAFFOLD("scaffold", "Scaffold", CheckCategory.WORLD, 1.2, "Placing blocks against faces the player cannot see or is not looking at"),
    GHOSTHAND("ghosthand", "GhostHand", CheckCategory.WORLD, 1.2, "Opening, using or breaking blocks through walls"),
    AIRPLACE("airplace", "AirPlace", CheckCategory.WORLD, 1.2, "Placing blocks against air, with nothing to click on"),
    // --- x-ray / esp --------------------------------------------------------------
    XRAY("xray", "X-Ray", CheckCategory.VISION, 1.2, "Ore ratios and tunnels that turn straight to hidden ores"),
    BAIT("bait", "X-Ray Bait", CheckCategory.VISION, 2.0, "Mining toward fake ores/chests only an X-ray client or X-ray resource pack can see"),
    ESP("esp", "ESP", CheckCategory.VISION, 1.5, "Tracking and pre-aiming players hidden behind walls"),
    // --- player / packets ---------------------------------------------------------
    BADPACKETS("badpackets", "BadPackets", CheckCategory.PLAYER, 1.0, "Impossible client states: omni-sprint, sprinting while starving, invalid rotations"),
    INVENTORYMOVE("inventorymove", "InventoryMove", CheckCategory.PLAYER, 1.0, "Moving or rotating with a container open"),
    CHESTSTEAL("cheststeal", "ChestStealer", CheckCategory.PLAYER, 1.0, "Inventory clicks faster or more regular than a human"),
    SPAM("spam", "Spam", CheckCategory.PLAYER, 0.5, "Chat and command spam"),
    FLOOD("flood", "PacketFlood", CheckCategory.PLAYER, 1.5, "Packet/event floods used by crash and lag clients"),
    EXPLOIT("exploit", "Exploit", CheckCategory.PLAYER, 2.0, "Oversized books, signs, items, brands and channel floods"),
    // --- client -------------------------------------------------------------------
    CLIENTBRAND("clientbrand", "ClientBrand", CheckCategory.CLIENT, 1.0, "Blacklisted, missing or spoofed client brand"),
    CLIENTMODS("clientmods", "ClientMods", CheckCategory.CLIENT, 1.5, "Cheat mods found via channels, translation probe or signatures"),
    // --- network ------------------------------------------------------------------
    BOT("bot", "Bot", CheckCategory.NETWORK, 1.0, "Bot accounts joined during an attack (no input, no brand, name patterns)");

    public final String id;
    public final String display;
    public final CheckCategory category;
    public final double defaultWeight;
    public final String description;

    CheckType(String id, String display, CheckCategory category, double defaultWeight, String description) {
        this.id = id;
        this.display = display;
        this.category = category;
        this.defaultWeight = defaultWeight;
        this.description = description;
    }

    public boolean isMovement() {
        return category == CheckCategory.MOVEMENT;
    }

    /** Accepts the id, enum name or display name in any case, with or without '-'/'_'. */
    public static CheckType byId(String s) {
        if (s == null) return null;
        String n = s.trim().toLowerCase(Locale.ROOT).replace("-", "").replace("_", "").replace(" ", "");
        for (CheckType t : values()) {
            if (t.id.equals(n) || t.display.toLowerCase(Locale.ROOT).replace("-", "").replace(" ", "").equals(n)) {
                return t;
            }
        }
        switch (n) {
            case "fly":
                return FLIGHT;
            case "elytra":
            case "elytrafly":
                return GLIDE;
            case "aura":
            case "ka":
                return KILLAURA;
            case "ac":
            case "cps":
                return AUTOCLICKER;
            case "kb":
            case "antikb":
            case "antiknockback":
                return VELOCITY;
            case "xraybait":
            case "honeypot":
                return BAIT;
            case "packets":
            case "packetflood":
                return FLOOD;
            case "brand":
                return CLIENTBRAND;
            case "mods":
                return CLIENTMODS;
            default:
                return null;
        }
    }

    public static List<String> ids() {
        List<String> out = new ArrayList<>();
        for (CheckType t : values()) out.add(t.id);
        return out;
    }

    public static List<CheckType> in(CheckCategory c) {
        List<CheckType> out = new ArrayList<>();
        for (CheckType t : values()) {
            if (t.category == c) out.add(t);
        }
        return out;
    }
}
