package com.mcserver.mcguard.check;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.config.CheckConfig;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.util.Keys;
import com.mcserver.mcguard.util.Materials;
import com.mcserver.mcguard.util.Physics;
import com.mcserver.mcguard.util.Text;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Detections for five popular hack modules that each leave one hard,
 * server-verifiable trace:
 * <ul>
 *   <li><b>FastClimb</b> - vanilla climbs at 0.2 x 0.98 = 0.1176 blocks per tick;</li>
 *   <li><b>NoWeb</b> - cobwebs scale movement by 0.25 horizontally and 0.05 vertically;</li>
 *   <li><b>AirPlace</b> - a Java or Bedrock client can only place by clicking an existing face;</li>
 *   <li><b>AutoTotem</b> - a human must see the pop (one round trip) and then react before the
 *       offhand can be refilled;</li>
 *   <li><b>CrystalAura</b> - a client cannot attack a crystal before it has received it, so a
 *       break faster than half the round trip means the entity id was predicted.</li>
 * </ul>
 */
public final class HackChecks {

    /** Blocks in the vanilla #climbable tag that climb at ladder speed (scaffolding is different). */
    private static final Set<Material> CLIMBABLE = EnumSet.of(Material.LADDER, Material.VINE,
            Material.TWISTING_VINES, Material.TWISTING_VINES_PLANT, Material.WEEPING_VINES,
            Material.WEEPING_VINES_PLANT, Material.CAVE_VINES, Material.CAVE_VINES_PLANT);

    /** Vanilla upward climbing speed in blocks per tick. */
    static final double CLIMB_SPEED = 0.2 * 0.98;

    private final McGuardPlugin plugin;
    /** When each end crystal first appeared (any region thread). */
    private final Map<UUID, Long> crystals = new ConcurrentHashMap<>();

    public HackChecks(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    private static boolean recent(long now, long stamp, long window) {
        return stamp > 0L && now - stamp < window;
    }

    private boolean active(Player p, PlayerData d, CheckType t) {
        return plugin.violations().active(p, d, t);
    }

    private boolean flag(Player p, PlayerData d, CheckType t, double severity, String detail) {
        return plugin.violations().flag(p, d, t, severity, detail);
    }

    // ================================================================== movement

    /** Anything that legitimately moves a player faster than climbing or web physics allow. */
    private boolean excused(Player p, PlayerData d, Settings s, long now) {
        PlayerData.Movement m = d.move;
        long lag = Math.min(500L, d.ping());
        return p.isFlying() || p.isGliding() || p.isInsideVehicle()
                || recent(now, d.lastTeleport, s.graceTeleport + lag)
                || recent(now, d.lastVelocity, s.graceVelocity + lag)
                || recent(now, d.lastExplosion, 2000L + lag)
                || recent(now, d.lastRiptide, 3000L + lag)
                || recent(now, d.lastVehicle, 1000L)
                || recent(now, m.lastLevitation, 1500L + lag)
                || recent(now, m.lastBubble, 2000L + lag)
                || recent(now, m.lastLiquid, 500L + lag);
    }

    /** PlayerMoveEvent (HIGHEST, after the main movement checks). */
    public void onMove(PlayerMoveEvent e) {
        Settings s = plugin.settings();
        if (!s.enabled) return;
        Location from = e.getFrom();
        Location to = e.getTo();
        if (to == null || from.getWorld() != to.getWorld()) return;
        Player p = e.getPlayer();
        PlayerData d = plugin.players().get(p);
        if (d.frozen || d.bedrock) return;
        long now = System.currentTimeMillis();
        PlayerData.Hacks h = d.hacks;
        if (excused(p, d, s, now)) {
            h.climbing = false;
            return;
        }
        Location back = fastClimb(p, d, s, from, to);
        if (back == null && noWeb(p, d, s, from, to)) back = from;
        if (back != null) {
            back = back.clone();
            back.setYaw(to.getYaw());
            back.setPitch(to.getPitch());
            e.setTo(back);
            d.move.selfTeleport = now;
            h.climbing = false;
        }
    }

    private static boolean climbable(Location l) {
        return CLIMBABLE.contains(l.getBlock().getType());
    }

    /** @return where to set the player back (the start of the climb), or null */
    private Location fastClimb(Player p, PlayerData d, Settings s, Location from, Location to) {
        PlayerData.Hacks h = d.hacks;
        if (!climbable(to) || !active(p, d, CheckType.FASTCLIMB)) {
            h.climbing = false;
            return null;
        }
        double dy = to.getY() - from.getY();
        if (!h.climbing || dy <= 0.0) {
            // a new climb, or the player stopped or went down: measure from here
            h.climbing = true;
            h.climbFrom = (dy > 0.0 ? from : to).clone();
            h.climbStartY = h.climbFrom.getY();
            h.climbEvents = dy > 0.0 ? 1 : 0;
            if (dy <= 0.0) return null;
        } else {
            h.climbEvents++;
        }
        CheckConfig cf = s.check(CheckType.FASTCLIMB);
        double rise = to.getY() - h.climbStartY;
        // a jump into the ladder plus vanilla climbing for every move since
        double allowed = Physics.jumpHeight(p) + h.climbEvents * CLIMB_SPEED
                + cf.num("margin", 0.4) * s.sens(CheckType.FASTCLIMB);
        if (h.climbEvents < cf.integer("min-moves", 5) || rise <= allowed) {
            h.climbBuffer = Math.max(0.0, h.climbBuffer - 0.02);
            return null;
        }
        h.climbBuffer += 1.0;
        double perMove = rise / h.climbEvents;
        Location start = h.climbFrom;
        h.climbing = false;
        if (h.climbBuffer <= cf.num("buffer", 0.0)) return null;
        boolean setBack = flag(p, d, CheckType.FASTCLIMB, 1.0 + (rise - allowed),
                "climbed " + Text.f2(rise) + " blocks at " + Text.f2(perMove) + " blocks/move on "
                        + Materials.pretty(to.getBlock().getType()) + " (max " + Text.f2(CLIMB_SPEED) + ")");
        return setBack ? (start != null && start.getWorld() == to.getWorld() ? start : from) : null;
    }

    private static boolean inWeb(Location l) {
        Block feet = l.getBlock();
        return feet.getType() == Material.COBWEB || feet.getRelative(BlockFace.UP).getType() == Material.COBWEB;
    }

    private boolean noWeb(Player p, PlayerData d, Settings s, Location from, Location to) {
        if (!inWeb(from) || !inWeb(to) || !active(p, d, CheckType.NOWEB)) return false;
        PlayerData.Hacks h = d.hacks;
        CheckConfig cf = s.check(CheckType.NOWEB);
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        double dy = to.getY() - from.getY();
        double sens = s.sens(CheckType.NOWEB);
        double speedScale = Math.max(1.0, Physics.attribute(p, Keys.MOVEMENT_SPEED, 0.1) / 0.1);
        double maxH = cf.num("max-speed", 0.1) * speedScale + cf.num("margin", 0.04) * sens;
        double maxV = cf.num("max-vertical", 0.12) * sens;
        boolean fast = horizontal > maxH;
        boolean vertical = Math.abs(dy) > maxV;
        if (!fast && !vertical) {
            h.webBuffer = Math.max(0.0, h.webBuffer - 0.2);
            return false;
        }
        h.webBuffer += 1.0;
        if (h.webBuffer <= cf.num("buffer", 3.0) * sens) return false;
        String detail = fast
                ? "moved " + Text.f2(horizontal) + " blocks/move inside a cobweb (max " + Text.f2(maxH) + ")"
                : "moved " + Text.f2(dy) + " blocks vertically inside a cobweb (max " + Text.f2(maxV) + ")";
        double severity = fast ? 1.0 + (horizontal - maxH) / maxH : 1.0 + (Math.abs(dy) - maxV) / maxV;
        return flag(p, d, CheckType.NOWEB, severity, detail);
    }

    // ================================================================== air place

    private static boolean support(Material m) {
        return !m.isAir() && m != Material.WATER && m != Material.LAVA && m != Material.BUBBLE_COLUMN;
    }

    /** Vanilla BlockPlaceEvent (not nested). @return true to cancel */
    public boolean onPlace(Player p, Block placed, Block against) {
        Settings s = plugin.settings();
        if (!s.enabled || against == null) return false;
        PlayerData d = plugin.players().get(p);
        if (!active(p, d, CheckType.AIRPLACE)) return false;
        Material type = placed.getType();
        if (type == Material.LILY_PAD || type == Material.FROGSPAWN) return false; // placed on water
        PlayerData.Hacks h = d.hacks;
        boolean airClick = !against.equals(placed) && against.getType().isAir();
        boolean supported = false;
        for (BlockFace f : new BlockFace[] {BlockFace.DOWN, BlockFace.UP, BlockFace.NORTH, BlockFace.SOUTH,
                BlockFace.EAST, BlockFace.WEST}) {
            if (support(placed.getRelative(f).getType())) {
                supported = true;
                break;
            }
        }
        if (!airClick && supported) {
            h.airPlaceBuffer = Math.max(0.0, h.airPlaceBuffer - 0.25);
            return false;
        }
        CheckConfig cf = s.check(CheckType.AIRPLACE);
        h.airPlaceBuffer += 1.0;
        if (h.airPlaceBuffer <= cf.num("buffer", 1.0) * s.sens(CheckType.AIRPLACE)) return false;
        return flag(p, d, CheckType.AIRPLACE, supported ? 1.0 : 1.5,
                "placed " + Materials.pretty(type) + (supported ? " by clicking air" : " with no block next to it"));
    }

    // ================================================================== auto totem

    private static boolean totem(ItemStack item) {
        return item != null && item.getType() == Material.TOTEM_OF_UNDYING;
    }

    /** EntityResurrectEvent (MONITOR, not cancelled): fired before the totem is used up. */
    public void onResurrect(Player p) {
        if (!plugin.settings().enabled) return;
        PlayerData d = plugin.players().get(p);
        if (!active(p, d, CheckType.AUTOTOTEM)) return;
        PlayerInventory inv = p.getInventory();
        // vanilla uses the main hand first: only an offhand pop leaves the offhand to refill
        if (totem(inv.getItemInMainHand()) || !totem(inv.getItemInOffHand())) return;
        d.hacks.totemPopAt = System.currentTimeMillis();
        d.hacks.totemWatch = true;
    }

    /** Any inventory click or hand swap: if it refilled the offhand after a pop, time it. */
    public void onInventoryAction(Player p) {
        PlayerData d = plugin.players().get(p);
        PlayerData.Hacks h = d.hacks;
        if (!h.totemWatch) return;
        long clickAt = System.currentTimeMillis();
        if (clickAt - h.totemPopAt > 3000L) {
            h.totemWatch = false;
            return;
        }
        // the click is applied after the event: look at the offhand on the next tick
        plugin.scheduler().entityLater(p, () -> {
            if (!h.totemWatch || !p.isOnline() || !totem(p.getInventory().getItemInOffHand())) return;
            h.totemWatch = false;
            Settings s = plugin.settings();
            CheckConfig cf = s.check(CheckType.AUTOTOTEM);
            long took = clickAt - h.totemPopAt;
            double min = cf.integer("min-refill-ms", 150) / s.sens(CheckType.AUTOTOTEM);
            if (took >= min) {
                h.totemBuffer = Math.max(0.0, h.totemBuffer - 0.5);
                return;
            }
            h.totemBuffer += 1.0;
            if (h.totemBuffer <= cf.num("buffer", 1.0)) return;
            flag(p, d, CheckType.AUTOTOTEM, 1.0 + (min - took) / min,
                    "refilled the offhand totem " + took + "ms after it popped (human minimum " + Math.round(min) + "ms)");
        }, 1L);
    }

    // ================================================================== crystal aura

    /** An end crystal appeared in the world (placed by anyone). */
    public void onCrystalSeen(Entity crystal) {
        long now = System.currentTimeMillis();
        crystals.putIfAbsent(crystal.getUniqueId(), now);
        if (crystals.size() > 4096) crystals.values().removeIf(t -> now - t > 10_000L);
    }

    /** A player attacked an end crystal. @return true to cancel the hit */
    public boolean onCrystalAttack(Player p, Entity crystal) {
        Settings s = plugin.settings();
        if (!s.enabled) return false;
        PlayerData d = plugin.players().get(p);
        Long born = crystals.remove(crystal.getUniqueId());
        if (!active(p, d, CheckType.CRYSTALAURA)) return false;
        PlayerData.Hacks h = d.hacks;
        CheckConfig cf = s.check(CheckType.CRYSTALAURA);
        double sens = s.sens(CheckType.CRYSTALAURA);
        long now = System.currentTimeMillis();
        boolean cancel = false;

        // ---- id prediction: hit before the spawn packet could have reached the client
        if (born != null) {
            long age = now - born;
            int ping = d.ping();
            double limit = ping * cf.num("ping-factor", 0.5) - cf.integer("margin-ms", 20) * sens;
            if (ping >= cf.integer("min-ping", 60) && age < limit) {
                h.crystalPredictBuffer += 1.0;
                if (h.crystalPredictBuffer > cf.num("predict-buffer", 1.0) * sens
                        && flag(p, d, CheckType.CRYSTALAURA, 1.0 + (limit - age) / Math.max(1.0, limit),
                        "broke a crystal " + age + "ms after it appeared, before it could reach a client with "
                                + ping + "ms ping")) {
                    cancel = true;
                }
            } else {
                h.crystalPredictBuffer = Math.max(0.0, h.crystalPredictBuffer - 0.1);
            }
        }

        // ---- rate: auto crystal modules place and break every tick
        long rate = h.crystalBreaks.add(now);
        double max = cf.num("max-per-second", 12.0);
        if (rate > max) {
            h.crystalRateBuffer += 1.0;
            if (h.crystalRateBuffer > cf.num("rate-buffer", 2.0) * sens
                    && flag(p, d, CheckType.CRYSTALAURA, 1.0 + (rate - max) / max, rate + " crystals broken in one second")) {
                cancel = true;
            }
        } else {
            h.crystalRateBuffer = Math.max(0.0, h.crystalRateBuffer - 0.1);
        }
        return cancel;
    }

    /** Crystals tracked right now (for /mcguard status style diagnostics and tests). */
    public int trackedCrystals() {
        return crystals.size();
    }
}
