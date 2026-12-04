package com.mcserver.mcguard.xray;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.config.CheckConfig;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.data.PlayerRecord;
import com.mcserver.mcguard.util.BlockKey;
import com.mcserver.mcguard.util.Materials;
import com.mcserver.mcguard.util.Physics;
import com.mcserver.mcguard.util.Text;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Statistical X-ray detection. It works for X-ray mods and X-ray resource
 * packs alike, because it only looks at what the player mines.
 *
 * Every valuable ore a player mines is classified when it is broken:
 * <ul>
 *   <li><b>exposed</b>: a natural opening (cave air, water, lava) touches it,
 *       so anyone could have seen it;</li>
 *   <li><b>hidden</b>: it was sealed in by solid blocks except where the
 *       player dug, so the player found it by tunnelling;</li>
 *   <li><b>beeline</b>: a hidden find the player tunnelled straight towards
 *       from at least five blocks away after turning towards it.</li>
 * </ul>
 * Over a window of the last {@code window-blocks} stone/ore breaks a legit
 * miner digs hundreds of stone per hidden vein and almost never turns towards
 * one. An X-ray user digs a few dozen and keeps turning straight at them.
 */
public final class XrayEngine {

    private static final long PATH_WINDOW_MS = 180_000L;
    private static final int LOG_SIZE = 50;
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    private static final Set<Material> DEFAULT_ORES = Materials.of(
            "DIAMOND_ORE", "DEEPSLATE_DIAMOND_ORE", "EMERALD_ORE", "DEEPSLATE_EMERALD_ORE", "ANCIENT_DEBRIS");

    private final McGuardPlugin plugin;
    private volatile Tracked tracked;

    private static final class Tracked {
        final CheckConfig source;
        final Set<Material> ores;

        Tracked(CheckConfig source, Set<Material> ores) {
            this.source = source;
            this.ores = ores;
        }
    }

    public XrayEngine(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    /** Ores that count as valuable for the statistics ({@code checks.xray.ores}). */
    public Set<Material> trackedOres() {
        CheckConfig cc = plugin.settings().check(CheckType.XRAY);
        Tracked t = tracked;
        if (t == null || t.source != cc) {
            List<String> names = cc.list("ores");
            Set<Material> set = names.isEmpty() ? DEFAULT_ORES : Materials.fromNames(names);
            t = new Tracked(cc, set.isEmpty() ? DEFAULT_ORES : set);
            tracked = t;
        }
        return t.ores;
    }

    /** Ore family: DEEPSLATE_DIAMOND_ORE and DIAMOND_ORE are both "diamond". */
    static String family(Material m) {
        String n = m.name();
        if (n.startsWith("DEEPSLATE_")) n = n.substring(10);
        if (n.endsWith("_ORE")) n = n.substring(0, n.length() - 4);
        return n;
    }

    // ================================================================== tunnel path

    static void pushPath(PlayerData.Xray x, long key, long now) {
        int len = x.pathKeys.length;
        x.pathKeys[x.pathIdx] = key;
        x.pathTimes[x.pathIdx] = now;
        x.pathIdx = (x.pathIdx + 1) % len;
        if (x.pathCount < len) x.pathCount++;
    }

    static boolean inPath(PlayerData.Xray x, long key) {
        int len = x.pathKeys.length;
        for (int i = 1; i <= x.pathCount; i++) {
            if (x.pathKeys[(x.pathIdx - i + len) % len] == key) return true;
        }
        return false;
    }

    /** Forgets the tunnel path and vein memory (world change, teleport, reset). */
    public void reset(PlayerData d) {
        PlayerData.Xray x = d.xray;
        x.pathCount = 0;
        x.pathIdx = 0;
        Arrays.fill(x.veinTypes, null);
        Arrays.fill(x.veinHidden, false);
    }

    /** Clears the statistics window (used by /mcguard xray reset). */
    public void clearWindow(PlayerData d) {
        PlayerData.Xray x = d.xray;
        x.window.clear();
        x.windowOres.clear();
        x.windowStone = 0;
        x.hiddenSeq.clear();
        x.beelineSeq.clear();
        x.hiddenOreSeq.clear();
        x.buffer = 0.0;
        x.lastXrayFlag = 0L;
    }

    // ================================================================== breaks

    /** A player broke {@code b} (still {@code type} in the world) and the break was allowed. */
    public void onBreak(Player p, PlayerData d, Block b, Material type, long now) {
        PlayerData.Xray x = d.xray;
        long key = BlockKey.of(b);
        boolean stone = Materials.STONE_LIKE.contains(type);
        Set<Material> valuableSet = trackedOres();
        boolean valuable = valuableSet.contains(type);
        boolean ore = valuable || Materials.ALL_ORES.contains(type);
        if (!stone && !ore) {
            pushPath(x, key, now);
            return;
        }

        if (stone) x.sessionStone++;
        else x.sessionOres.merge(type, 1, Integer::sum);
        PlayerRecord r = plugin.records().cached(d.uuid);
        if (r != null) {
            synchronized (r) {
                if (stone) r.stone++;
                else r.ores.merge(type.name().toLowerCase(Locale.ROOT), 1, Integer::sum);
                r.dirty = true;
            }
        }

        CheckConfig cc = plugin.settings().check(CheckType.XRAY);
        int windowSize = Math.max(100, cc.integer("window-blocks", 800));
        x.relevantTotal++;
        x.window.addLast(type);
        if (stone) x.windowStone++;
        else x.windowOres.merge(type, 1, Integer::sum);
        while (x.window.size() > windowSize) {
            Material old = x.window.pollFirst();
            if (old == null) break;
            if (Materials.STONE_LIKE.contains(old)) x.windowStone = Math.max(0, x.windowStone - 1);
            else x.windowOres.computeIfPresent(old, (k, v) -> v > 1 ? v - 1 : null);
        }
        long floor = x.relevantTotal - windowSize;
        prune(x.hiddenSeq, floor);
        prune(x.beelineSeq, floor);
        prune(x.hiddenOreSeq, floor);

        if (valuable) analyse(p, d, x, b, type, key, now, cc);
        pushPath(x, key, now);
    }

    private static void prune(ArrayDeque<Long> q, long floor) {
        while (!q.isEmpty() && q.peekFirst() <= floor) q.pollFirst();
    }

    private void analyse(Player p, PlayerData d, PlayerData.Xray x, Block b, Material type, long key, long now,
                         CheckConfig cc) {
        World w = b.getWorld();
        int bx = b.getX();
        int by = b.getY();
        int bz = b.getZ();
        String fam = family(type);
        int match = -1;
        for (int i = 0; i < x.veinKeys.length; i++) {
            Material vt = x.veinTypes[i];
            if (vt == null || !family(vt).equals(fam)) continue;
            if (BlockKey.distSq(x.veinKeys[i], bx, by, bz) <= 9.0) {
                match = i;
                break;
            }
        }
        boolean newVein = match < 0;
        boolean hidden = newVein ? hiddenBefore(x, w, bx, by, bz) : x.veinHidden[match];
        x.veinKeys[x.veinIdx] = key;
        x.veinTypes[x.veinIdx] = type;
        x.veinHidden[x.veinIdx] = hidden;
        x.veinIdx = (x.veinIdx + 1) % x.veinKeys.length;
        if (hidden) x.hiddenOreSeq.addLast(x.relevantTotal);

        String how;
        if (!newVein) {
            how = hidden ? "hidden vein" : "vein";
        } else if (!hidden) {
            how = "exposed";
        } else {
            x.hiddenOres++;
            x.hiddenSeq.addLast(x.relevantTotal);
            if (beeline(x, bx, by, bz, now, cc)) {
                x.straightToHidden++;
                x.beelineSeq.addLast(x.relevantTotal);
                how = "hidden, beeline";
            } else {
                how = "hidden";
            }
        }
        log(x, now, type, w, bx, by, bz, how);
        if (newVein && hidden) evaluate(p, d, x, now, cc);
    }

    /**
     * True when nothing but solid blocks and the player's own tunnel touched
     * the ore. Unknown neighbours (unloaded, other region) count as openings,
     * so missing data can only make a find look legitimate.
     */
    static boolean hiddenBefore(PlayerData.Xray x, World w, int bx, int by, int bz) {
        for (int[] f : FACES) {
            int nx = bx + f[0];
            int ny = by + f[1];
            int nz = bz + f[2];
            Block n = Physics.block(w, nx, ny, nz);
            if (n == null) return false;
            Material m = n.getType();
            if (m.isOccluding()) continue;
            if (!inPath(x, BlockKey.of(nx, ny, nz))) return false;
        }
        return true;
    }

    /**
     * Did the player tunnel straight at the ore? Looks at up to 16 breaks of
     * the last three minutes, collapses the two blocks of a tunnel column into
     * one step and finds the longest run of steps (at least four, starting at
     * least five blocks away) of which 80% got closer to the ore. It is a
     * beeline only if the player was heading somewhere else before that run
     * and turned at least 30 degrees towards the ore: walking down a straight
     * tunnel and finding an ore in the wall is not.
     */
    static boolean beeline(PlayerData.Xray x, int ox, int oy, int oz, long now, CheckConfig cc) {
        int maxEntries = 16;
        long[] keys = new long[maxEntries];
        int n = 0;
        int len = x.pathKeys.length;
        for (int i = 1; i <= x.pathCount && n < maxEntries; i++) {
            int idx = (x.pathIdx - i + len) % len;
            if (now - x.pathTimes[idx] > PATH_WINDOW_MS) break;
            keys[n++] = x.pathKeys[idx];
        }
        int minSteps = Math.max(2, cc.integer("beeline-min-steps", 4));
        if (n < minSteps + 1) return false;

        double[] metric = new double[n];
        int[] px = new int[n];
        int[] py = new int[n];
        int[] pz = new int[n];
        int cols = 0;
        for (int i = n - 1; i >= 0; i--) {
            long k = keys[i];
            int kx = BlockKey.x(k);
            int ky = BlockKey.y(k);
            int kz = BlockKey.z(k);
            double m = Math.hypot(kx - ox, kz - oz) + 0.5 * Math.abs(ky - oy);
            if (cols > 0 && px[cols - 1] == kx && pz[cols - 1] == kz && Math.abs(py[cols - 1] - ky) <= 1) {
                if (m < metric[cols - 1]) metric[cols - 1] = m;
                continue;
            }
            metric[cols] = m;
            px[cols] = kx;
            py[cols] = ky;
            pz[cols] = kz;
            cols++;
        }
        if (cols < minSteps + 1) return false;

        double share = cc.num("beeline-ratio", 0.8);
        double minStart = cc.num("beeline-min-distance", 5.0);
        int best = -1;
        int dec = 0;
        for (int start = cols - 2; start >= 0; start--) {
            if (metric[start + 1] < metric[start]) dec++;
            int steps = cols - 1 - start;
            if (steps >= minSteps && (double) dec / steps >= share && metric[start] >= minStart) best = start;
        }
        if (best < 1) return false;

        int from = Math.max(0, best - 4);
        double hx = px[best] - px[from];
        double hy = py[best] - py[from];
        double hz = pz[best] - pz[from];
        double ax = ox - px[best];
        double ay = oy - py[best];
        double az = oz - pz[best];
        double hl = Math.sqrt(hx * hx + hy * hy + hz * hz);
        double al = Math.sqrt(ax * ax + ay * ay + az * az);
        if (hl < 1e-6 || al < 1e-6) return false;
        double cos = (hx * ax + hy * ay + hz * az) / (hl * al);
        double turn = Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cos))));
        return turn >= cc.num("beeline-min-turn", 30.0);
    }

    private void evaluate(Player p, PlayerData d, PlayerData.Xray x, long now, CheckConfig cc) {
        if (!plugin.violations().active(p, d, CheckType.XRAY)) return;
        Settings s = plugin.settings();
        double sens = s.sens(CheckType.XRAY);
        if (d.bedrock && s.bedrockLenient) sens *= 1.6;
        int veins = x.hiddenSeq.size();
        int beelines = x.beelineSeq.size();
        int hiddenOres = x.hiddenOreSeq.size();
        int stone = x.windowStone;
        double perVein = veins == 0 ? Double.MAX_VALUE : (double) stone / veins;
        double ratio = hiddenOres == 0 ? 0.0 : (double) hiddenOres / (stone + hiddenOres);

        double score = 0.0;
        StringBuilder why = new StringBuilder();
        double maxRatio = Math.min(0.95, cc.num("max-ratio", 0.20) * sens);
        if (hiddenOres >= cc.integer("min-ores", 24) && ratio > maxRatio) {
            score += 1.0;
            why.append("ore ratio ").append(Text.pct(ratio));
        }
        double minStone = cc.num("min-stone-per-vein", 40.0) / sens;
        if (veins >= cc.integer("min-veins", 4) && perVein < minStone) {
            score += 1.0;
            if (why.length() > 0) why.append(", ");
            why.append(veins).append(" hidden veins in ").append(stone).append(" stone");
        }
        if (beelines >= cc.integer("min-beelines", 3)
                && (double) beelines / Math.max(1, veins) >= cc.num("beeline-share", 0.5)
                && perVein < minStone * 2.0) {
            score += 1.5;
            if (why.length() > 0) why.append(", ");
            why.append(beelines).append('/').append(veins).append(" dug straight at");
        }
        if (score <= 0.0) return;
        x.buffer += score;
        if (now - x.lastXrayFlag < cc.millis("cooldown-ms", 60_000L)) return;
        if (x.buffer < cc.num("buffer", 1.0) * sens) return;
        x.lastXrayFlag = now;
        double severity = Math.min(x.buffer, cc.num("max-severity", 4.0));
        x.buffer = 0.0;
        plugin.violations().flag(p, d, CheckType.XRAY, severity, why.toString());
    }

    private static void log(PlayerData.Xray x, long now, Material type, World w, int bx, int by, int bz, String how) {
        String entry = String.format(Locale.ROOT, "%tT %s %s %d %d %d (%s)",
                now, Materials.pretty(type), w.getName(), bx, by, bz, how);
        x.oreLog.addFirst(entry);
        if (x.oreLogSize.incrementAndGet() > LOG_SIZE) {
            x.oreLog.pollLast();
            x.oreLogSize.decrementAndGet();
        }
    }

    // ================================================================== reporting

    /** One-line summary of the live window, for /mcguard xray and the GUI. */
    public String summary(PlayerData d) {
        PlayerData.Xray x = d.xray;
        int veins = x.hiddenSeq.size();
        int stone = x.windowStone;
        int ores = x.hiddenOreSeq.size();
        double ratio = ores == 0 ? 0.0 : (double) ores / (stone + ores);
        return "window " + x.window.size() + " blocks, stone " + stone + ", hidden veins " + veins
                + ", beelines " + x.beelineSeq.size() + ", hidden-ore ratio " + Text.pct(ratio)
                + ", stone/vein " + (veins == 0 ? "-" : Text.f1((double) stone / veins));
    }
}
