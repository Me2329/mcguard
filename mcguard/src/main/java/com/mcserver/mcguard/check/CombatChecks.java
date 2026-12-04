package com.mcserver.mcguard.check;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.config.CheckConfig;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.platform.Compat;
import com.mcserver.mcguard.util.Keys;
import com.mcserver.mcguard.util.Physics;
import com.mcserver.mcguard.util.Raytrace;
import com.mcserver.mcguard.util.Stats;
import com.mcserver.mcguard.util.Text;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Combat model.
 *
 * Every attack is judged against what the attacker's client could actually
 * have seen: the target's recent positions (lag compensated with its move
 * history), the attacker's eye at this and the previous tick, and the rotation
 * the client sent for the attack. The vanilla client sends the attack packet,
 * then the swing, then the movement packet carrying the rotation it aimed
 * with, all in the same tick - so the look check runs one and two ticks later,
 * once that rotation has arrived.
 */
public final class CombatChecks {

    private static final int HITS = 16;

    private final McGuardPlugin plugin;

    public CombatChecks(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    // ================================================================== helpers

    private static boolean recent(long now, long stamp, long window) {
        return stamp > 0L && now - stamp < window;
    }

    private static long lag(int ping) {
        return Math.max(0, Math.min(ping, 1000));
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

    /** Minecraft look vector for a yaw/pitch pair. */
    public static Vector direction(float yaw, float pitch) {
        double y = Math.toRadians(yaw);
        double p = Math.toRadians(pitch);
        double xz = Math.cos(p);
        return new Vector(-xz * Math.sin(y), -Math.sin(p), xz * Math.cos(y));
    }

    private static float yawTo(Vector from, Vector to) {
        return (float) Math.toDegrees(Math.atan2(-(to.getX() - from.getX()), to.getZ() - from.getZ()));
    }

    private static String describe(Entity e) {
        if (e instanceof Player) return ((Player) e).getName();
        return e.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    /** Spears (1.21.11+) carry their own, longer attack range. */
    private static boolean spear(Player p) {
        try {
            ItemStack hand = p.getInventory().getItemInMainHand();
            return hand != null && hand.getType().name().endsWith("SPEAR");
        } catch (Throwable t) {
            return false;
        }
    }

    private static double baseReach(Player p, CheckConfig c) {
        double base = Physics.attribute(p, Keys.ENTITY_RANGE, 3.0);
        if (p.getGameMode() == GameMode.CREATIVE) base = Math.max(base, 6.0);
        if (spear(p)) base = Math.max(base, c.num("spear-reach", 5.0));
        return base;
    }

    /** Controller mods turn the camera with an analog stick: no mouse grid, constant speeds. */
    private static boolean controller(PlayerData d) {
        for (String ch : d.client.channels) {
            if (ch.contains("controlify") || ch.contains("midnightcontrols") || ch.contains("controllable")) return true;
        }
        for (String mod : d.client.mods.keySet()) {
            String m = mod.toLowerCase(Locale.ROOT);
            if (m.contains("controlify") || m.contains("midnightcontrols") || m.contains("controllable")) return true;
        }
        return false;
    }

    /** The attacker's eye now and one move earlier: the client may have aimed from either. */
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

    /**
     * Where the attacker's client may have seen the target: for players every
     * position from their move history inside the attacker's latency window
     * (plus the one just before it); for mobs and riders the current box grown
     * by how far they move during that window.
     */
    private List<BoundingBox> targetBoxes(Entity target, long now, int ping) {
        List<BoundingBox> out = new ArrayList<>(12);
        BoundingBox current = target.getBoundingBox();
        double width = current.getWidthX();
        double height = current.getHeight();
        long window = lag(ping) + 300L;
        PlayerData td = target instanceof Player ? plugin.players().get(target.getUniqueId()) : null;
        if (td != null && !target.isInsideVehicle()) {
            out.add(current.clone());
            PlayerData.Movement tm = td.move;
            int len = tm.histX.length;
            for (int k = 1; k <= tm.histCount; k++) {
                int i = (tm.histIdx - k + len) % len;
                out.add(Physics.box(tm.histX[i], tm.histY[i], tm.histZ[i], width, height));
                if (now - tm.histT[i] > window) break;
            }
            return out;
        }
        Entity mover = target;
        if (target.isInsideVehicle() && target.getVehicle() != null) mover = target.getVehicle();
        Vector v = mover.getVelocity();
        double ticks = Math.min(20.0, (lag(ping) + 150.0) / 50.0);
        double grow = 0.1 + Math.min(3.0, Math.hypot(v.getX(), v.getZ()) * ticks);
        double growY = 0.1 + Math.min(3.0, Math.abs(v.getY()) * ticks);
        out.add(current.clone().expand(grow, growY, grow));
        return out;
    }

    private static List<BoundingBox> spread(List<BoundingBox> boxes, int max) {
        if (boxes.size() <= max) return boxes;
        List<BoundingBox> out = new ArrayList<>(max);
        double step = (boxes.size() - 1) / (double) (max - 1);
        for (int i = 0; i < max; i++) out.add(boxes.get((int) Math.round(i * step)));
        return out;
    }

    // ================================================================== attacks

    /**
     * A real attack packet (Paper's PrePlayerAttackEntityEvent, or a direct
     * melee EntityDamageByEntityEvent on Spigot).
     *
     * @return true when the attack should be cancelled
     */
    public boolean onAttack(Player p, Entity target) {
        Settings s = plugin.settings();
        if (!s.enabled || target == null || target == p) return false;
        World w = p.getWorld();
        if (target.getWorld() != w) return false;
        PlayerData d = plugin.players().get(p);
        PlayerData.Combat c = d.combat;
        long now = System.currentTimeMillis();
        int ping = d.ping();
        UUID tid = target.getUniqueId();

        int prev = (c.hitIdx + HITS - 1) % HITS;
        UUID prevTarget = c.hitTargets[prev];
        long prevTime = c.hitTimes[prev];
        float prevDir = c.hitYaws[prev];

        c.lastAttack = now;
        c.lastTarget = tid;
        c.hits++;
        c.pendingSwing = true;
        c.pendingSwingAt = now;

        List<Vector> eyes = eyes(p, d, now);
        List<BoundingBox> boxes = targetBoxes(target, now, ping);
        Vector eye = eyes.get(0);
        Vector center = target.getBoundingBox().getCenter();
        double flat = Math.hypot(center.getX() - eye.getX(), center.getZ() - eye.getZ());
        float dir = flat >= 1.0 ? yawTo(eye, center) : Float.NaN;
        int slot = c.hitIdx;
        c.hitTimes[slot] = now;
        c.hitTargets[slot] = tid;
        c.hitYaws[slot] = dir;
        c.hitIdx = (slot + 1) % HITS;

        boolean living = target instanceof LivingEntity;
        boolean charging = p.isHandRaised() && spear(p);
        boolean cancel = false;

        // ---- reach
        double dist = Double.MAX_VALUE;
        for (Vector e : eyes) {
            for (BoundingBox b : boxes) dist = Math.min(dist, Raytrace.distance(e, b));
        }
        c.lastReach = dist;
        if (dist > c.peakReach && dist < 64.0) c.peakReach = dist;
        if (!charging && active(p, d, CheckType.REACH)) {
            CheckConfig cr = s.check(CheckType.REACH);
            double limit = baseReach(p, cr) + cr.num("margin", 0.4)
                    + (plugin.violations().laggy(d) ? cr.num("lag-margin", 0.25) : 0.0)
                    + (d.bedrock ? cr.num("bedrock-margin", 0.5) : 0.0);
            if (dist > limit) {
                c.reachBuffer += 1.0;
                if (c.reachBuffer > cr.num("buffer", 1.5) * sens(s, CheckType.REACH, d)) {
                    if (flag(p, d, CheckType.REACH, 1.0 + (dist - limit) * 2.0,
                            "hit " + describe(target) + " from " + Text.f2(dist) + " blocks (max " + Text.f2(limit) + ")")) {
                        cancel = true;
                    }
                }
            } else {
                c.reachBuffer = Math.max(0.0, c.reachBuffer - cr.num("decay", 0.25));
            }
        }

        // ---- hitting through solid blocks
        if (living && dist > 0.8 && active(p, d, CheckType.WALLHIT)) {
            CheckConfig cw = s.check(CheckType.WALLHIT);
            boolean visible = false;
            List<BoundingBox> sample = spread(boxes, 8);
            outer:
            for (Vector e : eyes) {
                for (BoundingBox b : sample) {
                    if (Raytrace.canSee(w, e, b)) {
                        visible = true;
                        break outer;
                    }
                }
            }
            if (!visible) {
                c.wallBuffer += 1.0;
                c.lastWallHit = now;
                if (c.wallBuffer > cw.num("buffer", 1.0) * sens(s, CheckType.WALLHIT, d)) {
                    if (flag(p, d, CheckType.WALLHIT, 1.5, "hit " + describe(target) + " through a solid wall")) cancel = true;
                }
            } else {
                c.wallBuffer = Math.max(0.0, c.wallBuffer - cw.num("decay", 0.5));
            }
        }

        // ---- switching between targets faster than anyone can turn
        if (living && !d.bedrock && !Float.isNaN(dir) && prevTarget != null && !prevTarget.equals(tid)
                && !Float.isNaN(prevDir) && active(p, d, CheckType.MULTIAURA)) {
            CheckConfig cm = s.check(CheckType.MULTIAURA);
            long gap = now - prevTime;
            if (gap <= cm.millis("window-ms", 100L)) {
                double sep = Stats.yawDiff(dir, prevDir);
                if (sep > cm.num("min-angle", 75.0)) {
                    if (!recent(now, c.lastMulti, 10_000L)) c.multiBuffer = 0.0;
                    c.lastMulti = now;
                    c.multiBuffer += 1.0;
                    if (c.multiBuffer > cm.num("buffer", 2.0) * sens(s, CheckType.MULTIAURA, d)) {
                        if (flag(p, d, CheckType.MULTIAURA, 1.0 + sep / 90.0,
                                "hit two targets " + Math.round(sep) + " deg apart within " + gap + " ms")) {
                            cancel = true;
                        }
                    }
                }
            }
        }

        // ---- attacking while blocking with a shield (auto-block)
        if (!d.bedrock && active(p, d, CheckType.KILLAURA)) {
            CheckConfig ck = s.check(CheckType.KILLAURA);
            if (ck.flag("block-hit", true)) {
                boolean blocking;
                try {
                    blocking = p.isBlocking();
                } catch (Throwable t) {
                    blocking = false;
                }
                if (blocking) {
                    c.blockHitBuffer += 1.0;
                    if (c.blockHitBuffer > ck.num("block-hit-buffer", 2.0) * sens(s, CheckType.KILLAURA, d)) {
                        if (flag(p, d, CheckType.KILLAURA, 1.0, "attacked while blocking with a shield")) cancel = true;
                    }
                } else {
                    c.blockHitBuffer = Math.max(0.0, c.blockHitBuffer - 0.1);
                }
            }
        }

        // ---- look + swing verification once the rotation used for this attack has arrived
        if (living && !d.bedrock && !charging) {
            Location l = p.getLocation();
            plugin.scheduler().entityLater(p, new PendingAttack(p, d, target, eyes, boxes, l.getYaw(), l.getPitch(), now), 1L);
        }
        return cancel;
    }

    /** Samples the attacker's rotation one and two ticks after the attack, then verifies. */
    private final class PendingAttack implements Runnable {
        private final Player player;
        private final PlayerData data;
        private final Entity target;
        private final List<Vector> eyes;
        private final List<BoundingBox> boxes;
        private final float[] yaws = new float[3];
        private final float[] pitches = new float[3];
        private final long time;
        private int samples;

        PendingAttack(Player player, PlayerData data, Entity target, List<Vector> eyes, List<BoundingBox> boxes,
                      float yaw, float pitch, long time) {
            this.player = player;
            this.data = data;
            this.target = target;
            this.eyes = eyes;
            this.boxes = boxes;
            this.time = time;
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
            verify(this);
        }
    }

    private void verify(PendingAttack a) {
        Player p = a.player;
        PlayerData d = a.data;
        PlayerData.Combat c = d.combat;
        Settings s = plugin.settings();
        if (!s.enabled || !active(p, d, CheckType.KILLAURA)) {
            if (c.pendingSwingAt == a.time) c.pendingSwing = false;
            return;
        }
        CheckConfig ck = s.check(CheckType.KILLAURA);
        double sens = sens(s, CheckType.KILLAURA, d);

        // ---- the vanilla client always swings right after attacking
        if (c.pendingSwingAt == a.time) {
            if (c.pendingSwing) {
                c.pendingSwing = false;
                if (ck.flag("no-swing", true)) {
                    c.noSwingBuffer += 1.0;
                    if (c.noSwingBuffer > ck.num("no-swing-buffer", 2.0) * sens) {
                        flag(p, d, CheckType.KILLAURA, 1.2, "attacked " + describe(a.target) + " without swinging");
                    }
                }
            } else {
                c.noSwingBuffer = Math.max(0.0, c.noSwingBuffer - 0.25);
            }
        }

        // ---- did any rotation the client used around the attack point at the target?
        double expand = ck.num("expand", 0.3);
        boolean looked = false;
        double best = 180.0;
        for (int k = 0; k < a.samples && !looked; k++) {
            Vector look = direction(a.yaws[k], a.pitches[k]);
            for (Vector eye : a.eyes) {
                for (BoundingBox b : a.boxes) {
                    if (Raytrace.lookHits(eye, look, b, expand, 8.0)) {
                        looked = true;
                        break;
                    }
                    best = Math.min(best, Raytrace.angle(eye, look, b.getCenter()));
                }
                if (looked) break;
            }
        }
        if (looked) {
            c.auraHits++;
            c.auraBuffer = Math.max(0.0, c.auraBuffer - ck.num("decay", 0.35));
            return;
        }
        c.auraMisses++;
        c.auraBuffer += best > ck.num("max-angle", 75.0) ? 2.0 : 1.0;
        if (c.auraBuffer > ck.num("buffer", 3.0) * sens) {
            flag(p, d, CheckType.KILLAURA, 1.0 + Math.min(2.0, best / 45.0),
                    "hit " + describe(a.target) + " " + Math.round(best) + " deg away from the crosshair");
        }
    }

    // ================================================================== criticals

    /** Melee damage dealt by a player (EntityDamageByEntityEvent, cause ENTITY_ATTACK). */
    public void onDamageDealt(Player p, Entity target, EntityDamageByEntityEvent e) {
        Settings s = plugin.settings();
        if (!s.enabled || !(target instanceof LivingEntity)) return;
        PlayerData d = plugin.players().get(p);
        if (d.bedrock || !active(p, d, CheckType.CRITICALS)) return;
        Boolean reported = Compat.critical(e);
        boolean crit = reported != null ? reported : critEligible(p);
        if (!crit) return;
        long now = System.currentTimeMillis();
        PlayerData.Movement m = d.move;
        PlayerData.Combat c = d.combat;
        if (!recent(now, m.lastPhysicsTime, 1000L)) return;
        if (p.isFlying() || p.isGliding() || p.isInsideVehicle() || Compat.riptiding(p, d.lastRiptide)) return;
        if (recent(now, d.lastTeleport, 2000L) || recent(now, m.selfTeleport, 1000L) || recent(now, d.lastVehicle, 1500L)
                || recent(now, d.lastRespawn, 2000L) || recent(now, d.lastWorldChange, 2000L)) {
            return;
        }
        CheckConfig cc = s.check(CheckType.CRITICALS);
        String why = null;
        if (!recent(now, m.lastAirTime, cc.millis("air-window-ms", 300L))) {
            why = "critical hit without leaving the ground";
        } else if (m.airEvents > 0 && !hopExcused(p, d, now)) {
            double rise = m.apexY - m.groundY;
            double limit = Math.min(cc.num("min-jump", 0.2), Physics.jumpHeight(p) * 0.4);
            if (rise > 0.04 && rise < limit) why = "critical hit from a " + Text.f2(rise) + "-block hop";
        }
        if (why == null) {
            c.critBuffer = Math.max(0.0, c.critBuffer - 0.5);
            return;
        }
        c.critBuffer += 1.0;
        if (c.critBuffer > cc.num("buffer", 2.0) * sens(s, CheckType.CRITICALS, d)) {
            if (flag(p, d, CheckType.CRITICALS, 1.0, why) && cc.flag("reduce-damage", true)) {
                e.setDamage(e.getDamage() / 1.5);
            }
        }
    }

    /** Vanilla's own critical-hit condition, minus the attack cooldown (already reset when damage fires). */
    private static boolean critEligible(Player p) {
        try {
            return p.getFallDistance() > 0.0f && !p.isOnGround() && !Compat.climbing(p) && !p.isInWater()
                    && Physics.amplifier(p, Keys.BLINDNESS) < 0 && !p.isInsideVehicle() && !p.isSprinting();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Anything that legitimately launches a player a little way up. */
    private static boolean hopExcused(Player p, PlayerData d, long now) {
        PlayerData.Movement m = d.move;
        return recent(now, m.lastHeadBlocked, 600L) || recent(now, d.lastVelocity, 1500L) || recent(now, d.lastExplosion, 1500L)
                || recent(now, m.lastSlime, 1500L) || recent(now, m.lastBed, 1500L) || recent(now, m.lastClimb, 1500L)
                || recent(now, m.lastLiquid, 1500L) || recent(now, m.lastBubble, 1500L) || recent(now, m.lastHoney, 1500L)
                || recent(now, m.lastWeb, 1500L) || recent(now, m.lastPowderSnow, 1500L) || recent(now, d.lastFlying, 1500L)
                || recent(now, m.lastGlide, 1500L) || Physics.amplifier(p, Keys.LEVITATION) >= 0
                || Physics.amplifier(p, Keys.SLOW_FALLING) >= 0 || !Physics.vanillaGravity(p);
    }

    // ================================================================== swings and clicks

    public void onSwing(Player p) {
        PlayerData d = plugin.players().get(p);
        PlayerData.Combat c = d.combat;
        long now = System.currentTimeMillis();
        c.pendingSwing = false;
        c.lastSwing = now;
        // swings that belong to mining, placing, using or dropping are not clicks
        if (c.digging || recent(now, c.lastDig, 250L) || recent(now, c.lastPlace, 150L)
                || recent(now, c.lastInteract, 150L) || recent(now, c.lastDrop, 150L)) {
            return;
        }
        int len = c.swings.length;
        c.swings[c.swingIdx] = now;
        c.swingIdx = (c.swingIdx + 1) % len;
        if (c.swingCount < len) c.swingCount++;
        if (d.bedrock || !active(p, d, CheckType.AUTOCLICKER)) return;
        Settings s = plugin.settings();
        CheckConfig ca = s.check(CheckType.AUTOCLICKER);
        double sens = sens(s, CheckType.AUTOCLICKER, d);
        int cps = cps(c, now);
        if (cps > c.peakCps) c.peakCps = cps;
        double max = ca.num("max-cps", 20.0);
        if (cps > max) {
            c.cpsBuffer += 0.1;
            if (c.cpsBuffer > ca.num("buffer", 5.0) * sens) {
                c.cpsBuffer = 0.0;
                flag(p, d, CheckType.AUTOCLICKER, 1.0 + (cps - max) / 5.0, cps + " clicks per second (max " + Math.round(max) + ")");
            }
        } else {
            c.cpsBuffer = Math.max(0.0, c.cpsBuffer - 0.05);
        }
        if (++c.clickSamples >= 20) {
            c.clickSamples = 0;
            consistency(p, d, c, ca, sens);
        }
    }

    public static int cps(PlayerData.Combat c, long now) {
        int n = 0;
        int len = c.swings.length;
        for (int k = 0; k < c.swingCount; k++) {
            long t = c.swings[(c.swingIdx - 1 - k + len) % len];
            if (now - t > 1000L) break;
            n++;
        }
        return n;
    }

    /** Twenty clicks in a row with a machine-like rhythm. */
    private void consistency(Player p, PlayerData d, PlayerData.Combat c, CheckConfig ca, double sens) {
        double minDev = ca.num("min-deviation-ms", 8.0);
        if (minDev <= 0.0 || c.swingCount < 21) return;
        int len = c.swings.length;
        long[] t = new long[21];
        for (int k = 0; k < 21; k++) t[k] = c.swings[(c.swingIdx - 21 + k + len) % len];
        double[] iv = Stats.intervals(t);
        for (double v : iv) {
            if (v > 400.0 || v < 0.0) return;
        }
        double mean = Stats.mean(iv);
        if (mean <= 0.0 || 1000.0 / mean < ca.num("min-cps", 8.0)) return;
        double sd = Stats.stdDev(iv);
        if (sd < minDev / sens) {
            c.consistencyBuffer += 1.0;
            if (c.consistencyBuffer > ca.num("consistency-buffer", 1.0)) {
                c.consistencyBuffer = 0.0;
                flag(p, d, CheckType.AUTOCLICKER, 1.5, "machine-regular clicking: " + Text.f1(1000.0 / mean) + " CPS with "
                        + Text.f1(sd) + " ms deviation");
            }
        } else {
            c.consistencyBuffer = Math.max(0.0, c.consistencyBuffer - 0.5);
        }
    }

    public void onDig(Player p, boolean start) {
        PlayerData.Combat c = plugin.players().get(p).combat;
        long now = System.currentTimeMillis();
        c.lastDig = now;
        c.digging = start;
        if (start) c.digStartTime = now;
    }

    public void onPlace(Player p) {
        plugin.players().get(p).combat.lastPlace = System.currentTimeMillis();
    }

    public void onInteract(Player p) {
        plugin.players().get(p).combat.lastInteract = System.currentTimeMillis();
    }

    public void onDrop(Player p) {
        plugin.players().get(p).combat.lastDrop = System.currentTimeMillis();
    }

    // ================================================================== aim

    /** Called for every move event that changed the rotation. */
    public void onRotation(Player p, PlayerData d, float fromYaw, float fromPitch, float toYaw, float toPitch, long now) {
        PlayerData.Combat c = d.combat;
        if (c.kbPending) c.kbAlive++;
        if (now - c.lastAttack > 1500L || d.bedrock) return;
        if (p.isInsideVehicle() || recent(now, d.lastTeleport, 1000L) || recent(now, d.move.selfTeleport, 500L)) return;
        if (Math.abs(toPitch) > 85.0f || Math.abs(fromPitch) > 85.0f) return;
        float dYaw = toYaw - fromYaw;
        while (dYaw > 180.0f) dYaw -= 360.0f;
        while (dYaw < -180.0f) dYaw += 360.0f;
        float dPitch = toPitch - fromPitch;
        if (Math.abs(dYaw) > 120.0f || !active(p, d, CheckType.AIM) || controller(d)) return;
        Settings s = plugin.settings();
        CheckConfig ca = s.check(CheckType.AIM);
        int i = c.aimIdx;
        c.yawDeltas[i] = dYaw;
        c.pitchDeltas[i] = dPitch;
        c.aimIdx = (i + 1) % c.yawDeltas.length;
        if (c.aimCount < c.yawDeltas.length) c.aimCount++;
        c.aimWindowSamples++;

        // constant-speed turning: identical yaw steps while turning fast
        double minDelta = ca.num("repeat-min-delta", 5.0);
        if (Math.abs(dYaw) > minDelta) {
            c.fastYawSamples++;
            if (Math.abs(dYaw - c.lastYawDelta) < 1.0E-4f) c.repeats++;
        }
        // every real mouse turn is a whole number of sensitivity steps
        if (Math.abs(dPitch) > 0.02f && Math.abs(c.lastPitchDelta) > 0.02f && Math.abs(dPitch) < 30.0f) {
            c.gcdSamples++;
            if (gcd(dPitch, c.lastPitchDelta) < ca.num("min-gcd", 0.0078)) c.gcdFails++;
        }
        c.lastYawDelta = dYaw;
        c.lastPitchDelta = dPitch;

        if (c.aimWindowSamples < ca.integer("window", 40)) return;
        double sens = sens(s, CheckType.AIM, d);
        double buffer = ca.num("buffer", 2.0) * sens;
        if (c.fastYawSamples >= 10) {
            double ratio = (double) c.repeats / c.fastYawSamples;
            if (ratio > ca.num("repeat-ratio", 0.5)) {
                c.repeatBuffer += 1.0;
                if (c.repeatBuffer > buffer) {
                    c.repeatBuffer = 0.0;
                    flag(p, d, CheckType.AIM, 1.0, "constant-speed rotation (" + Text.pct(ratio) + " identical turns)");
                }
            } else {
                c.repeatBuffer = Math.max(0.0, c.repeatBuffer - 0.5);
            }
        }
        if (c.gcdSamples >= 15 && ca.flag("gcd", true)) {
            double ratio = (double) c.gcdFails / c.gcdSamples;
            if (ratio > ca.num("gcd-ratio", 0.75)) {
                c.gcdBuffer += 1.0;
                if (c.gcdBuffer > buffer) {
                    c.gcdBuffer = 0.0;
                    flag(p, d, CheckType.AIM, 1.0, "rotations off the mouse sensitivity grid (" + Text.pct(ratio) + " of turns)");
                }
            } else {
                c.gcdBuffer = Math.max(0.0, c.gcdBuffer - 0.5);
            }
        }
        c.aimWindowSamples = 0;
        c.fastYawSamples = 0;
        c.repeats = 0;
        c.gcdSamples = 0;
        c.gcdFails = 0;
    }

    /** Float-tolerant greatest common divisor of two rotation deltas, in degrees. */
    static double gcd(double a, double b) {
        a = Math.abs(a);
        b = Math.abs(b);
        if (a < b) {
            double t = a;
            a = b;
            b = t;
        }
        for (int i = 0; i < 64 && b > 9.0E-4; i++) {
            double r = a % b;
            a = b;
            b = r;
        }
        return a;
    }

    // ================================================================== knockback

    /** The server just sent the player a velocity (knockback, explosion, plugin push). */
    public void onVelocity(Player p, PlayerData d, Vector v, long now) {
        PlayerData.Combat c = d.combat;
        Location l = p.getLocation();
        c.kbX = v.getX();
        c.kbY = v.getY();
        c.kbZ = v.getZ();
        c.kbTime = now;
        c.kbStartX = l.getX();
        c.kbStartY = l.getY();
        c.kbStartZ = l.getZ();
        c.kbMaxProj = 0.0;
        c.kbMaxRise = 0.0;
        c.kbEvents = 0;
        c.kbAlive = 0;
        boolean onGround;
        try {
            onGround = p.isOnGround();
        } catch (Throwable t) {
            onGround = true;
        }
        c.kbOnGround = onGround;
        c.kbPending = Math.hypot(v.getX(), v.getZ()) >= 0.2 || v.getY() >= 0.2;
        if (!c.kbPending) return;
        long delay = Math.max(10L, (lag(d.ping()) * 2L + 700L) / 50L);
        plugin.scheduler().entityLater(p, () -> evaluateKnockback(p, d, now, 0), delay);
    }

    /** Called from the movement engine for every move event that changed position. */
    public void trackKnockback(Player p, PlayerData d, Location to, long now) {
        PlayerData.Combat c = d.combat;
        if (!c.kbPending) return;
        if (now - c.kbTime >= lag(d.ping()) / 2L) c.kbEvents++;
        track(c, to.getX(), to.getY(), to.getZ());
    }

    private static void track(PlayerData.Combat c, double x, double y, double z) {
        double vh = Math.hypot(c.kbX, c.kbZ);
        if (vh > 1.0E-6) {
            double proj = ((x - c.kbStartX) * c.kbX + (z - c.kbStartZ) * c.kbZ) / vh;
            if (proj > c.kbMaxProj) c.kbMaxProj = proj;
        }
        double rise = y - c.kbStartY;
        if (rise > c.kbMaxRise) c.kbMaxRise = rise;
    }

    private void evaluateKnockback(Player p, PlayerData d, long token, int attempt) {
        PlayerData.Combat c = d.combat;
        if (!c.kbPending || c.kbTime != token || !p.isOnline()) return;
        long now = System.currentTimeMillis();
        Location l = p.getLocation();
        if (l.getWorld() == null) return;
        track(c, l.getX(), l.getY(), l.getZ());
        int activity = c.kbEvents + c.kbAlive;
        if (activity < 3 && attempt == 0) {
            plugin.scheduler().entityLater(p, () -> evaluateKnockback(p, d, token, 1), 10L);
            return;
        }
        c.kbPending = false;
        // a client that sent nothing since the knockback is lagging, not cheating
        if (activity < 3) return;
        Settings s = plugin.settings();
        if (!s.enabled || d.bedrock || !active(p, d, CheckType.VELOCITY) || knockbackExcused(p, d, token, now)) return;
        CheckConfig cv = s.check(CheckType.VELOCITY);
        double vh = Math.hypot(c.kbX, c.kbZ);
        String detail = null;
        double severity = 1.0;
        if (vh >= cv.num("min-horizontal", 0.25) && !blockedHorizontally(p, c)) {
            double expected = vh * 2.0;
            double ratio = c.kbMaxProj / expected;
            double min = cv.num("min-ratio", 0.12);
            if (ratio < min) {
                detail = "took " + Text.pct(Math.max(0.0, ratio)) + " of the horizontal knockback";
                severity = 1.0 + (min - ratio) * 5.0;
            }
        }
        if (detail == null && c.kbY >= cv.num("min-vertical", 0.2) && !headBlocked(p, c)
                && Physics.amplifier(p, Keys.LEVITATION) < 0 && Physics.amplifier(p, Keys.SLOW_FALLING) < 0) {
            double expected = Physics.simulateJump(c.kbY);
            double ratio = expected <= 0.0 ? 1.0 : c.kbMaxRise / expected;
            if (ratio < cv.num("min-vertical-ratio", 0.25)) detail = "took " + Text.pct(Math.max(0.0, ratio)) + " of the vertical knockback";
        }
        if (detail == null) {
            c.velocityBuffer = Math.max(0.0, c.velocityBuffer - 0.5);
            return;
        }
        c.velocityBuffer += 1.0;
        if (c.velocityBuffer > cv.num("buffer", 1.0) * sens(s, CheckType.VELOCITY, d)) {
            flag(p, d, CheckType.VELOCITY, Math.min(3.0, severity), detail);
        }
    }

    private static boolean knockbackExcused(Player p, PlayerData d, long since, long now) {
        PlayerData.Movement m = d.move;
        if (d.frozen || p.isFlying() || p.isGliding() || p.isInsideVehicle() || p.isSleeping() || p.isDead()) return true;
        if (d.lastTeleport >= since || m.selfTeleport >= since || d.lastRespawn >= since || d.lastWorldChange >= since) return true;
        if (d.lastGamemodeChange >= since || Compat.riptiding(p, d.lastRiptide) || !Physics.vanillaGravity(p)) return true;
        long w = 1500L;
        return recent(now, m.lastLiquid, w) || recent(now, m.lastWeb, w) || recent(now, m.lastClimb, w)
                || recent(now, m.lastHoney, w) || recent(now, m.lastPowderSnow, w) || recent(now, m.lastBubble, w)
                || recent(now, m.lastSlime, w) || recent(now, d.lastVehicle, w) || recent(now, d.lastFlying, w)
                || recent(now, m.lastGlide, w) || !recent(now, m.lastPhysicsTime, 3000L);
    }

    private static boolean blockedHorizontally(Player p, PlayerData.Combat c) {
        double vh = Math.hypot(c.kbX, c.kbZ);
        if (vh < 1.0E-6) return true;
        double nx = c.kbX / vh * 0.7;
        double nz = c.kbZ / vh * 0.7;
        BoundingBox box = Physics.box(c.kbStartX + nx, c.kbStartY + 0.1, c.kbStartZ + nz, p.getWidth(), Math.max(0.2, p.getHeight() - 0.2));
        return Physics.collides(p.getWorld(), box, true);
    }

    private static boolean headBlocked(Player p, PlayerData.Combat c) {
        BoundingBox box = Physics.box(c.kbStartX, c.kbStartY + p.getHeight(), c.kbStartZ, p.getWidth(), 0.6);
        return Physics.collides(p.getWorld(), box, true);
    }

    // ================================================================== projectiles

    /**
     * A projectile launched by a player.
     *
     * @param bow true for bow shots, false for thrown items
     * @return true when the launch should be cancelled
     */
    public boolean onProjectile(Player p, boolean bow) {
        Settings s = plugin.settings();
        if (!s.enabled) return false;
        PlayerData d = plugin.players().get(p);
        if (!active(p, d, CheckType.FASTUSE)) return false;
        PlayerData.Combat c = d.combat;
        long now = System.currentTimeMillis();
        CheckConfig cf = s.check(CheckType.FASTUSE);
        long n = bow ? c.bowShots.add(now) : c.throwables.add(now);
        double max = bow ? cf.num("max-bow-per-second", 8.0) : cf.num("max-throws-per-second", 25.0);
        if (n <= max) {
            c.fastUseBuffer = Math.max(0.0, c.fastUseBuffer - 0.1);
            return false;
        }
        c.fastUseBuffer += 1.0;
        if (c.fastUseBuffer > cf.num("buffer", 1.0) * sens(s, CheckType.FASTUSE, d)) {
            return flag(p, d, CheckType.FASTUSE, 1.0 + (n - max) / max,
                    (bow ? "shot " + n + " arrows" : "threw " + n + " projectiles") + " in one second");
        }
        return false;
    }
}
