package com.mcserver.mcguard.check;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.config.CheckConfig;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.util.BlockKey;
import com.mcserver.mcguard.util.Keys;
import com.mcserver.mcguard.util.Materials;
import com.mcserver.mcguard.util.Physics;
import com.mcserver.mcguard.util.Raytrace;
import com.mcserver.mcguard.util.Text;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * Block interaction checks: breaking (FastBreak, Nuker), placing (FastPlace,
 * Scaffold) and using blocks through walls (GhostHand). Breaks also feed the
 * X-ray statistics and the bait ores.
 *
 * Plugins such as tree fellers and vein miners break blocks for the player by
 * firing nested BlockBreakEvents from inside the player's own break. Those are
 * recognised by event nesting (see {@link #enter()}) and never checked.
 */
public final class WorldChecks {

    private final McGuardPlugin plugin;
    private final ThreadLocal<int[]> depth = ThreadLocal.withInitial(() -> new int[1]);

    public WorldChecks(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    // ================================================================== helpers

    private static boolean recent(long now, long stamp, long window) {
        return stamp > 0L && now - stamp < window;
    }

    private boolean active(Player p, PlayerData d, CheckType t) {
        return plugin.violations().active(p, d, t);
    }

    private boolean flag(Player p, PlayerData d, CheckType t, double severity, String detail) {
        return plugin.violations().flag(p, d, t, severity, detail);
    }

    private static double sens(Settings s, CheckType t, PlayerData d) {
        double v = s.sens(t);
        return d.bedrock && s.bedrockLenient ? v * 1.6 : v;
    }

    /** Marks the start of a block event dispatch (LOWEST); returns true when nested inside another. */
    public boolean enter() {
        return ++depth.get()[0] > 1;
    }

    /** True while handling a block event fired from inside another one. */
    public boolean nested() {
        return depth.get()[0] > 1;
    }

    /** Marks the end of a block event dispatch (MONITOR). */
    public void exit() {
        int[] d = depth.get();
        if (d[0] > 0) d[0]--;
    }

    private static List<Vector> eyes(Player p, PlayerData d, long now) {
        List<Vector> out = new ArrayList<>(2);
        Location l = p.getLocation();
        double eh = p.getEyeHeight();
        out.add(new Vector(l.getX(), l.getY() + eh, l.getZ()));
        PlayerData.Movement m = d.move;
        int len = m.histX.length;
        if (m.histCount >= 2) {
            int i = (m.histIdx - 2 + len) % len;
            if (now - m.histT[i] < 1500L) out.add(new Vector(m.histX[i], m.histY[i] + eh, m.histZ[i]));
        }
        return out;
    }

    private static BoundingBox box(Block b) {
        BoundingBox bb;
        try {
            bb = b.getBoundingBox();
        } catch (Throwable t) {
            bb = null;
        }
        if (bb == null || bb.getVolume() <= 1.0E-6) {
            bb = new BoundingBox(b.getX(), b.getY(), b.getZ(), b.getX() + 1, b.getY() + 1, b.getZ() + 1);
        }
        return bb;
    }

    private static double blockReach(Player p) {
        double r = Physics.attribute(p, Keys.BLOCK_RANGE, 4.5);
        if (p.getGameMode() == GameMode.CREATIVE) r = Math.max(r, 6.0);
        return r;
    }

    /**
     * Fastest progress per tick this player could legitimately make on the
     * block right now. Mining in the air or under water is five times slower
     * in vanilla; that penalty is undone here so jumping or swimming mid-dig
     * can never make a legit break look too fast.
     */
    private static double maxSpeed(Player p, Block b) {
        double speed;
        try {
            speed = b.getBreakSpeed(p);
        } catch (Throwable t) {
            return -1.0;
        }
        boolean ground;
        try {
            ground = p.isOnGround();
        } catch (Throwable t) {
            ground = false;
        }
        if (!ground) speed *= 5.0;
        if (p.isInWater()) speed *= 5.0;
        return speed;
    }

    // ================================================================== digging

    /** BlockDamageEvent: the client started digging. */
    public void onDigStart(Player p, Block b, boolean instant) {
        PlayerData d = plugin.players().get(p);
        PlayerData.Mining mi = d.mining;
        mi.digStart = System.currentTimeMillis();
        mi.digKey = BlockKey.of(b);
        mi.digSpeed = maxSpeed(p, b);
        plugin.combat().onDig(p, !instant);
        plugin.flood().hit(p, d, FloodType.DIG);
    }

    /** BlockDamageAbortEvent: the client stopped digging without breaking. */
    public void onDigAbort(Player p) {
        PlayerData d = plugin.players().get(p);
        d.mining.digKey = Long.MIN_VALUE;
        plugin.combat().onDig(p, false);
    }

    /**
     * BlockBreakEvent.
     *
     * @param nested true when another plugin broke the block from inside a break event
     * @return true when the break should be cancelled
     */
    public boolean onBreak(Player p, Block b, boolean nested) {
        Settings s = plugin.settings();
        if (!s.enabled) return false;
        PlayerData d = plugin.players().get(p);
        PlayerData.Mining mi = d.mining;
        long now = System.currentTimeMillis();
        long key = BlockKey.of(b);
        Material type = b.getType();
        plugin.combat().onDig(p, false);
        if (nested) return false;
        mi.totalBroken++;
        mi.lastBreak = now;
        long rate = mi.breaks.add(now);
        boolean cancel = false;
        World w = b.getWorld();
        List<Vector> eyes = eyes(p, d, now);
        BoundingBox bb = box(b);
        double dist = Double.MAX_VALUE;
        for (Vector e : eyes) dist = Math.min(dist, Raytrace.distance(e, bb));
        boolean survival = p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE;

        // ---- fast break: finished sooner than the tool, enchantments and effects allow
        if (survival && mi.digKey == key && mi.digStart > 0L && active(p, d, CheckType.FASTBREAK)) {
            double speed = Math.max(mi.digSpeed, maxSpeed(p, b));
            if (speed > 0.0 && speed < 1.0) {
                CheckConfig cf = s.check(CheckType.FASTBREAK);
                double expected = Math.ceil(1.0 / speed) * 50.0;
                double took = now - mi.digStart;
                double allowed = expected * cf.num("min-ratio", 0.8) - cf.num("jitter-ms", 150.0);
                if (took < allowed) {
                    mi.fastBreakBuffer += 1.0;
                    if (mi.fastBreakBuffer > cf.num("buffer", 2.0) * sens(s, CheckType.FASTBREAK, d)) {
                        if (flag(p, d, CheckType.FASTBREAK, 1.0 + (allowed - took) / Math.max(50.0, expected),
                                "broke " + Materials.pretty(type) + " in " + Math.round(took) + " ms (needs " + Math.round(expected) + " ms)")) {
                            cancel = true;
                        }
                    }
                } else {
                    mi.fastBreakBuffer = Math.max(0.0, mi.fastBreakBuffer - cf.num("decay", 0.5));
                }
            }
        }
        mi.digKey = Long.MIN_VALUE;

        // ---- nuker: rate, reach and direction
        if (active(p, d, CheckType.NUKER)) {
            CheckConfig cn = s.check(CheckType.NUKER);
            double sens = sens(s, CheckType.NUKER, d);
            double max = cn.num("max-instant-per-second", 30.0);
            if (rate > max) {
                mi.nukerBuffer += 1.0;
                if (mi.nukerBuffer > cn.num("buffer", 3.0) * sens) {
                    if (flag(p, d, CheckType.NUKER, 1.0 + (rate - max) / max, rate + " blocks broken in one second")) cancel = true;
                }
            } else {
                mi.nukerBuffer = Math.max(0.0, mi.nukerBuffer - 0.2);
            }
            double reach = blockReach(p) + cn.num("reach-margin", 1.0) + (plugin.violations().laggy(d) ? 0.5 : 0.0);
            if (dist > reach) {
                mi.reachBuffer += 1.0;
                if (mi.reachBuffer > cn.num("reach-buffer", 1.0) * sens) {
                    if (flag(p, d, CheckType.NUKER, 1.0 + (dist - reach), "broke a block " + Text.f2(dist) + " blocks away (max "
                            + Text.f2(reach) + ")")) {
                        cancel = true;
                    }
                }
            } else {
                mi.reachBuffer = Math.max(0.0, mi.reachBuffer - 0.5);
            }
            if (dist > 1.5 && !d.bedrock) {
                Location l = p.getLocation();
                Vector look = CombatChecks.direction(l.getYaw(), l.getPitch());
                double angle = Raytrace.angle(eyes.get(0), look, bb.getCenter());
                if (angle > cn.num("max-angle", 100.0)) {
                    mi.behindBuffer += 1.0;
                    if (mi.behindBuffer > cn.num("angle-buffer", 3.0) * sens) {
                        if (flag(p, d, CheckType.NUKER, 1.2, "broke a block " + Math.round(angle) + " deg away from where they look")) {
                            cancel = true;
                        }
                    }
                } else {
                    mi.behindBuffer = Math.max(0.0, mi.behindBuffer - 0.5);
                }
            }
        }

        // ---- ghost hand: the block was not reachable by sight
        if (dist > 1.8 && active(p, d, CheckType.GHOSTHAND) && !visible(w, eyes, bb)) {
            CheckConfig cg = s.check(CheckType.GHOSTHAND);
            mi.ghostBuffer += 1.0;
            if (mi.ghostBuffer > cg.num("buffer", 2.0) * sens(s, CheckType.GHOSTHAND, d)) {
                if (flag(p, d, CheckType.GHOSTHAND, 1.3, "broke " + Materials.pretty(type) + " through solid blocks")) cancel = true;
            }
        } else {
            mi.ghostBuffer = Math.max(0.0, mi.ghostBuffer - 0.5);
        }

        plugin.flood().hit(p, d, FloodType.BREAK);
        return cancel;
    }

    /**
     * BlockBreakEvent at MONITOR, only when no plugin cancelled it: the block
     * really breaks, so it feeds the X-ray statistics and the bait ores. The
     * block still has its old type at this point.
     */
    public void onBreakDone(Player p, Block b) {
        if (!plugin.settings().enabled || nested()) return;
        PlayerData d = plugin.players().get(p);
        long now = System.currentTimeMillis();
        plugin.xray().onBreak(p, d, b, b.getType(), now);
        plugin.baits().onBreak(p, d, b, now);
    }

    private static boolean visible(World w, List<Vector> eyes, BoundingBox bb) {
        for (Vector e : eyes) {
            if (Raytrace.canSee(w, e, bb)) return true;
        }
        return false;
    }

    // ================================================================== placing

    /**
     * BlockPlaceEvent.
     *
     * @return true when the placement should be cancelled
     */
    public boolean onPlace(Player p, Block placed, Block against, boolean nested) {
        Settings s = plugin.settings();
        if (!s.enabled) return false;
        PlayerData d = plugin.players().get(p);
        plugin.combat().onPlace(p);
        if (nested) return false;
        PlayerData.Mining mi = d.mining;
        long now = System.currentTimeMillis();
        mi.totalPlaced++;
        mi.lastPlace = now;
        long rate = mi.places.add(now);
        plugin.flood().hit(p, d, FloodType.PLACE);
        boolean cancel = false;

        // ---- fast place
        if (active(p, d, CheckType.FASTPLACE)) {
            CheckConfig cf = s.check(CheckType.FASTPLACE);
            double max = cf.num("max-per-second", 22.0);
            if (rate > max) {
                mi.placeBuffer += 0.25;
                if (mi.placeBuffer > cf.num("buffer", 2.0) * sens(s, CheckType.FASTPLACE, d)) {
                    if (flag(p, d, CheckType.FASTPLACE, 1.0 + (rate - max) / max, rate + " blocks placed in one second")) cancel = true;
                }
            } else {
                mi.placeBuffer = Math.max(0.0, mi.placeBuffer - 0.1);
            }
        }

        if (against == null || against.equals(placed) || d.bedrock || !active(p, d, CheckType.SCAFFOLD)) return cancel;
        BlockFace face = against.getFace(placed);
        if (face == null || face == BlockFace.SELF) return cancel;
        CheckConfig cs = s.check(CheckType.SCAFFOLD);
        double sens = sens(s, CheckType.SCAFFOLD, d);
        List<Vector> eyes = eyes(p, d, now);
        BoundingBox bb = box(against);

        // ---- reach
        double dist = Double.MAX_VALUE;
        for (Vector e : eyes) dist = Math.min(dist, Raytrace.distance(e, bb));
        double reach = blockReach(p) + cs.num("reach-margin", 0.6) + (plugin.violations().laggy(d) ? 0.5 : 0.0);
        if (dist > reach) {
            mi.reachBuffer += 1.0;
            if (mi.reachBuffer > cs.num("reach-buffer", 1.0) * sens) {
                if (flag(p, d, CheckType.SCAFFOLD, 1.0 + (dist - reach), "placed against a block " + Text.f2(dist) + " blocks away")) {
                    cancel = true;
                }
            }
        }

        // ---- the clicked face must face the player: a ray cannot hit the back of a block
        boolean faceOk = false;
        for (Vector e : eyes) {
            if (facesEye(face, bb, e, cs.num("face-margin", 0.05))) {
                faceOk = true;
                break;
            }
        }
        if (!faceOk) {
            mi.faceBuffer += 1.0;
            if (mi.faceBuffer > cs.num("face-buffer", 1.0) * sens) {
                if (flag(p, d, CheckType.SCAFFOLD, 1.3, "placed against the hidden " + face.name().toLowerCase(java.util.Locale.ROOT)
                        + " face of " + Materials.pretty(against.getType()))) {
                    cancel = true;
                }
            }
        } else {
            mi.faceBuffer = Math.max(0.0, mi.faceBuffer - 0.25);
        }

        // ---- the rotation used for the placement must point at the clicked block
        Location l = p.getLocation();
        plugin.scheduler().entityLater(p, new PendingPlace(p, d, eyes, bb, l.getYaw(), l.getPitch(), against.getType()), 1L);
        return cancel;
    }

    /** Is the eye on the outer side of the plane of {@code face}? */
    static boolean facesEye(BlockFace face, BoundingBox bb, Vector eye, double margin) {
        switch (face) {
            case UP:
                return eye.getY() > bb.getMaxY() - margin;
            case DOWN:
                return eye.getY() < bb.getMinY() + margin;
            case NORTH:
                return eye.getZ() < bb.getMinZ() + margin;
            case SOUTH:
                return eye.getZ() > bb.getMaxZ() - margin;
            case WEST:
                return eye.getX() < bb.getMinX() + margin;
            case EAST:
                return eye.getX() > bb.getMaxX() - margin;
            default:
                return true;
        }
    }

    private final class PendingPlace implements Runnable {
        private final Player player;
        private final PlayerData data;
        private final List<Vector> eyes;
        private final BoundingBox box;
        private final Material against;
        private final float[] yaws = new float[3];
        private final float[] pitches = new float[3];
        private int samples;

        PendingPlace(Player player, PlayerData data, List<Vector> eyes, BoundingBox box, float yaw, float pitch, Material against) {
            this.player = player;
            this.data = data;
            this.eyes = eyes;
            this.box = box;
            this.against = against;
            yaws[0] = yaw;
            pitches[0] = pitch;
            samples = 1;
        }

        @Override
        public void run() {
            if (!player.isOnline()) return;
            Location l = player.getLocation();
            yaws[samples] = l.getYaw();
            pitches[samples] = l.getPitch();
            samples++;
            if (samples < 3) {
                plugin.scheduler().entityLater(player, this, 1L);
                return;
            }
            verifyPlace(this);
        }
    }

    private void verifyPlace(PendingPlace a) {
        Settings s = plugin.settings();
        Player p = a.player;
        PlayerData d = a.data;
        if (!s.enabled || !active(p, d, CheckType.SCAFFOLD)) return;
        CheckConfig cs = s.check(CheckType.SCAFFOLD);
        double expand = cs.num("expand", 0.15);
        for (int k = 0; k < a.samples; k++) {
            Vector look = CombatChecks.direction(a.yaws[k], a.pitches[k]);
            for (Vector eye : a.eyes) {
                if (Raytrace.lookHits(eye, look, a.box, expand, 8.0)) {
                    d.mining.lookBuffer = Math.max(0.0, d.mining.lookBuffer - cs.num("decay", 0.35));
                    return;
                }
            }
        }
        PlayerData.Mining mi = d.mining;
        mi.lookBuffer += 1.0;
        if (mi.lookBuffer > cs.num("buffer", 3.0) * sens(s, CheckType.SCAFFOLD, d)) {
            flag(p, d, CheckType.SCAFFOLD, 1.0, "placed against " + Materials.pretty(a.against) + " without looking at it");
        }
    }

    // ================================================================== using blocks

    /**
     * Right-click on a block (PlayerInteractEvent RIGHT_CLICK_BLOCK).
     *
     * @return true when the interaction should be cancelled
     */
    public boolean onUseBlock(Player p, Block b) {
        Settings s = plugin.settings();
        if (!s.enabled || b == null) return false;
        PlayerData d = plugin.players().get(p);
        plugin.combat().onInteract(p);
        plugin.flood().hit(p, d, FloodType.INTERACT);
        Material type = b.getType();
        if (!Materials.isContainer(type) || d.bedrock || !active(p, d, CheckType.GHOSTHAND)) return false;
        long now = System.currentTimeMillis();
        List<Vector> eyes = eyes(p, d, now);
        BoundingBox bb = box(b);
        double dist = Double.MAX_VALUE;
        for (Vector e : eyes) dist = Math.min(dist, Raytrace.distance(e, bb));
        if (dist <= 1.8 || visible(b.getWorld(), eyes, bb)) {
            d.mining.ghostBuffer = Math.max(0.0, d.mining.ghostBuffer - 0.5);
            return false;
        }
        CheckConfig cg = s.check(CheckType.GHOSTHAND);
        d.mining.ghostBuffer += 1.0;
        if (d.mining.ghostBuffer > cg.num("container-buffer", 0.0) * sens(s, CheckType.GHOSTHAND, d)) {
            return flag(p, d, CheckType.GHOSTHAND, 1.5, "opened " + Materials.pretty(type) + " through solid blocks");
        }
        return false;
    }
}
