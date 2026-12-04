package com.mcserver.mcguard.xray;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.config.CheckConfig;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.util.BlockKey;
import com.mcserver.mcguard.util.Materials;
import com.mcserver.mcguard.util.Physics;
import com.mcserver.mcguard.util.Text;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Bait ores: fake diamond (or ancient debris) blocks sent to one player only,
 * sealed inside solid stone where no legitimate player can see them.
 *
 * An X-ray mod renders them like any other ore, and so does an X-ray resource
 * pack, because the client really believes the block is there. Digging
 * straight to one therefore means the player saw through the stone.
 *
 * Placement keeps legit players from stumbling onto baits: they sit at least
 * three blocks above or below the player's level (a flat tunnel never touches
 * them), off the player's tunnel axes and out of the view cone. A hit counts
 * only when the player dug efficiently and converged on the bait from a
 * distance; a chance encounter takes the bait away before it can fool anyone.
 * One bait is never enough to flag: {@code min-score} needs two of them.
 */
public final class BaitManager {

    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private final McGuardPlugin plugin;

    public BaitManager(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    private static boolean survival(Player p) {
        GameMode gm = p.getGameMode();
        return gm == GameMode.SURVIVAL || gm == GameMode.ADVENTURE;
    }

    // ================================================================== periodic work

    /** Per-player timer: expires old baits and places a new round while the player mines underground. */
    public void tick(Player p, PlayerData d, long now) {
        PlayerData.Xray x = d.xray;
        if (!x.baits.isEmpty()) expire(p, x, now, false);
        CheckConfig cc = plugin.settings().check(CheckType.BAIT);
        if (!cc.enabled) return;
        if (now - x.lastBaitRound < cc.millis("interval-ms", 30_000L)) return;
        x.lastBaitRound = now;
        if (!survival(p) || !plugin.violations().active(p, d, CheckType.BAIT)) return;
        if (d.mining.lastBreak == 0L || now - d.mining.lastBreak > cc.millis("mining-window-ms", 60_000L)) return;
        if (x.baits.size() >= cc.integer("max-active", 16)) return;
        place(p, d, cc.integer("per-round", 3), now);
    }

    /**
     * Places up to {@code count} baits around the player now.
     *
     * @return how many were placed
     */
    public int place(Player p, PlayerData d, int count, long now) {
        CheckConfig cc = plugin.settings().check(CheckType.BAIT);
        PlayerData.Xray x = d.xray;
        World w = p.getWorld();
        Location l = p.getLocation();
        int px = l.getBlockX();
        int py = l.getBlockY();
        int pz = l.getBlockZ();
        boolean nether = w.getEnvironment() == World.Environment.NETHER;
        if (w.getEnvironment() == World.Environment.THE_END) return 0;
        if (py > (nether ? cc.integer("nether-max-y", 40) : cc.integer("overworld-max-y", 16))) return 0;
        if (cc.flag("underground-only", true)) {
            Block head = Physics.block(w, px, py + 1, pz);
            if (head == null || head.getLightFromSky() > cc.integer("max-sky-light", 4)) return 0;
        }
        double minDist = Math.max(4.0, cc.num("min-distance", 8.0));
        double maxDist = Math.max(minDist + 1.0, cc.num("max-distance", 20.0));
        int minDy = Math.max(2, cc.integer("min-dy", 3));
        int maxDy = Math.max(minDy, cc.integer("max-dy", 8));
        int corridor = Math.max(0, cc.integer("axis-corridor", 2));
        double cone = cc.num("look-cone", 40.0);
        long ttl = cc.millis("ttl-ms", 180_000L);
        Vector look = l.getDirection().setY(0.0);
        boolean hasLook = look.lengthSquared() > 1.0E-4;
        if (hasLook) look.normalize();

        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        int placed = 0;
        for (int attempt = 0; attempt < count * 16 && placed < count; attempt++) {
            double angle = rnd.nextDouble() * Math.PI * 2.0;
            double dist = minDist + rnd.nextDouble() * (maxDist - minDist);
            int dx = (int) Math.round(Math.cos(angle) * dist);
            int dz = (int) Math.round(Math.sin(angle) * dist);
            if (Math.abs(dx) <= corridor || Math.abs(dz) <= corridor) continue;
            if (hasLook) {
                double dot = (dx * look.getX() + dz * look.getZ()) / Math.sqrt(dx * dx + dz * dz);
                if (Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, dot)))) < cone) continue;
            }
            int dyAbs = minDy + rnd.nextInt(maxDy - minDy + 1);
            int bx = px + dx;
            int by = py + (rnd.nextBoolean() ? dyAbs : -dyAbs);
            int bz = pz + dz;
            long key = BlockKey.of(bx, by, bz);
            if (x.baits.containsKey(key) || nearBait(x, bx, by, bz)) continue;
            Block b = Physics.block(w, bx, by, bz);
            if (b == null || !Materials.BAIT_HOSTS.contains(b.getType()) || !sealed(w, bx, by, bz)) continue;
            Material shown = disguise(b.getType(), by, nether);
            if (shown == null) continue;
            BlockData data;
            try {
                data = shown.createBlockData();
            } catch (Throwable t) {
                continue;
            }
            p.sendBlockChange(b.getLocation(), data);
            PlayerData.Bait bait = new PlayerData.Bait(key, w.getName(), shown, now, now + ttl);
            bait.startDistance = Math.sqrt((double) dx * dx + (double) (by - py) * (by - py) + (double) dz * dz);
            bait.brokenAtPlace = d.mining.totalBroken;
            x.baits.put(key, bait);
            x.baitsPlaced++;
            placed++;
        }
        return placed;
    }

    private static boolean nearBait(PlayerData.Xray x, int bx, int by, int bz) {
        for (PlayerData.Bait b : x.baits.values()) {
            if (BlockKey.distSq(b.key, bx, by, bz) < 16.0) return true;
        }
        return false;
    }

    /** Every neighbour is a full opaque block, so nothing about the bait can be seen legitimately. */
    private static boolean sealed(World w, int bx, int by, int bz) {
        for (int[] f : FACES) {
            Block n = Physics.block(w, bx + f[0], by + f[1], bz + f[2]);
            if (n == null) return false;
            Material m = n.getType();
            if (!m.isOccluding() || Materials.ALL_ORES.contains(m)) return false;
        }
        return true;
    }

    private static Material disguise(Material host, int y, boolean nether) {
        if (nether) return Materials.byName("ANCIENT_DEBRIS");
        String h = host.name();
        if (h.equals("DEEPSLATE") || h.equals("TUFF") || y < 0) return Materials.byName("DEEPSLATE_DIAMOND_ORE");
        return Materials.byName("DIAMOND_ORE");
    }

    private void expire(Player p, PlayerData.Xray x, long now, boolean all) {
        Iterator<Map.Entry<Long, PlayerData.Bait>> it = x.baits.entrySet().iterator();
        while (it.hasNext()) {
            PlayerData.Bait b = it.next().getValue();
            if (!all && now < b.expiresAt) continue;
            if (restore(p, b) || all || now - b.expiresAt > 60_000L) it.remove();
        }
    }

    /** Shows the real block again. False when the block cannot be read from this thread yet. */
    private static boolean restore(Player p, PlayerData.Bait b) {
        World w = p.getWorld();
        if (!w.getName().equals(b.world)) return true;
        Block real = Physics.block(w, BlockKey.x(b.key), BlockKey.y(b.key), BlockKey.z(b.key));
        if (real == null) return false;
        p.sendBlockChange(real.getLocation(), real.getBlockData());
        return true;
    }

    /** Removes every bait, restoring the real blocks where possible (reload, world change, command). */
    public int clear(Player p, PlayerData d) {
        int n = d.xray.baits.size();
        if (n > 0) expire(p, d.xray, System.currentTimeMillis(), true);
        d.xray.baits.clear();
        return n;
    }

    // ================================================================== hits

    /** A block really broke (MONITOR). Checks it against the player's baits. */
    public void onBreak(Player p, PlayerData d, Block b, long now) {
        PlayerData.Xray x = d.xray;
        if (x.baits.isEmpty()) return;
        String world = b.getWorld().getName();
        int bx = b.getX();
        int by = b.getY();
        int bz = b.getZ();
        CheckConfig cc = plugin.settings().check(CheckType.BAIT);

        long key = BlockKey.of(bx, by, bz);
        PlayerData.Bait direct = x.baits.get(key);
        if (direct != null && direct.world.equals(world)) {
            x.baits.remove(key);
            if (direct.seenTurn) {
                x.baitStrong++;
                score(p, d, x, cc, now, cc.num("strong-points", 2.0), "mined a fake " + Materials.pretty(direct.shown));
            }
            return;
        }

        for (int[] f : FACES) {
            long nk = BlockKey.of(bx + f[0], by + f[1], bz + f[2]);
            PlayerData.Bait bait = x.baits.get(nk);
            if (bait == null || bait.seenTurn || !bait.world.equals(world)) continue;
            int dug = d.mining.totalBroken - bait.brokenAtPlace;
            double maxDug = cc.num("efficiency", 3.0) * bait.startDistance + cc.num("efficiency-slack", 8.0);
            if (dug <= maxDug && converged(x, bait, now, cc)) {
                bait.seenTurn = true;
                x.baitReaches++;
                score(p, d, x, cc, now, cc.num("reach-points", 1.0), "dug " + dug + " blocks straight to a fake "
                        + Materials.pretty(bait.shown) + " " + Text.f1(bait.startDistance) + " blocks away");
            } else {
                restore(p, bait);
                x.baits.remove(nk);
            }
        }
    }

    /**
     * The player's breaks since the bait was placed close in on it: at least
     * {@code approach-steps} tunnel steps, most of them getting closer, from
     * at least {@code approach-min-distance} blocks away.
     */
    static boolean converged(PlayerData.Xray x, PlayerData.Bait bait, long now, CheckConfig cc) {
        int tx = BlockKey.x(bait.key);
        int ty = BlockKey.y(bait.key);
        int tz = BlockKey.z(bait.key);
        int len = x.pathKeys.length;
        double[] dist = new double[len];
        int[] cx = new int[len];
        int[] cy = new int[len];
        int[] cz = new int[len];
        int n = 0;
        int count = 0;
        for (int i = x.pathCount; i >= 1; i--) {
            int idx = (x.pathIdx - i + len) % len;
            if (x.pathTimes[idx] < bait.placedAt || now - x.pathTimes[idx] > 600_000L) continue;
            long k = x.pathKeys[idx];
            int kx = BlockKey.x(k);
            int ky = BlockKey.y(k);
            int kz = BlockKey.z(k);
            double dd = Math.sqrt((double) (kx - tx) * (kx - tx) + (double) (ky - ty) * (ky - ty) + (double) (kz - tz) * (kz - tz));
            count++;
            if (n > 0 && cx[n - 1] == kx && cz[n - 1] == kz && Math.abs(cy[n - 1] - ky) <= 1) {
                if (dd < dist[n - 1]) dist[n - 1] = dd;
                continue;
            }
            dist[n] = dd;
            cx[n] = kx;
            cy[n] = ky;
            cz[n] = kz;
            n++;
        }
        int minSteps = Math.max(2, cc.integer("approach-steps", 4));
        if (count == 0 || n < minSteps + 1) return false;
        double share = cc.num("approach-ratio", 0.75);
        double minStart = cc.num("approach-min-distance", 5.0);
        int dec = 0;
        for (int start = n - 2; start >= 0; start--) {
            if (dist[start + 1] < dist[start]) dec++;
            int steps = n - 1 - start;
            if (steps >= minSteps && (double) dec / steps >= share && dist[start] >= minStart
                    && dist[start] - dist[n - 1] >= minStart - 1.5) {
                return true;
            }
        }
        return false;
    }

    private void score(Player p, PlayerData d, PlayerData.Xray x, CheckConfig cc, long now, double points, String detail) {
        if (x.lastBaitHit > 0L && now - x.lastBaitHit > cc.millis("reset-ms", 1_800_000L)) x.baitBuffer = 0.0;
        x.lastBaitHit = now;
        x.baitBuffer += points;
        if (!plugin.violations().active(p, d, CheckType.BAIT)) return;
        Settings s = plugin.settings();
        double sens = s.sens(CheckType.BAIT);
        if (d.bedrock && s.bedrockLenient) sens *= 1.6;
        double need = cc.num("min-score", 4.0) * sens;
        if (x.baitBuffer < need) return;
        double severity = Math.min(3.0, x.baitBuffer / 2.0);
        x.baitBuffer = need / 2.0;
        plugin.violations().flag(p, d, CheckType.BAIT, severity, detail + " (" + x.baitReaches + " reached, "
                + x.baitStrong + " mined)");
    }

    /** Status line for /mcguard bait info. */
    public String summary(PlayerData d) {
        PlayerData.Xray x = d.xray;
        return "active " + x.baits.size() + ", placed " + x.baitsPlaced + ", reached " + x.baitReaches + ", mined "
                + x.baitStrong + ", score " + Text.f1(x.baitBuffer);
    }
}
