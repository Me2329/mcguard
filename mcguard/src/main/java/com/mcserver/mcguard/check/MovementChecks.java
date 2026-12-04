package com.mcserver.mcguard.check;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.config.CheckConfig;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.platform.Compat;
import com.mcserver.mcguard.util.Keys;
import com.mcserver.mcguard.util.Materials;
import com.mcserver.mcguard.util.Physics;
import com.mcserver.mcguard.util.Raytrace;
import com.mcserver.mcguard.util.Text;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * Server-side movement model.
 *
 * Paper/Spigot fire one PlayerMoveEvent per client movement packet that moved
 * more than 1/16 block or turned more than 10 degrees, i.e. one event per
 * client tick while walking. Every check here therefore works per event (per
 * tick) instead of per wall-clock second, which keeps it immune to network
 * lag: a lagging client still sends one packet per tick, just late.
 *
 * Nothing trusts the client's own "on ground" flag except the ground-spoof
 * check, whose whole point is comparing that flag with the blocks around.
 */
public final class MovementChecks {

    /** Blocks fallen after n ticks of free fall starting at rest (vanilla gravity 0.08, drag 0.98). */
    private static final double[] FREE_FALL = new double[64];

    static {
        double v = 0.0;
        double y = 0.0;
        for (int i = 1; i < FREE_FALL.length; i++) {
            v = (v - 0.08) * 0.98;
            y -= v;
            FREE_FALL[i] = y;
        }
    }

    private final McGuardPlugin plugin;

    public MovementChecks(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    // ================================================================== helpers

    private static boolean recent(long now, long stamp, long window) {
        return stamp > 0L && now - stamp < window;
    }

    /** Ticks until a jump with initial vertical velocity {@code v0} reaches its apex. */
    public static int ticksToApex(double v0) {
        int n = 0;
        double v = v0;
        while (v > 0.0 && n < 80) {
            v = (v - 0.08) * 0.98;
            n++;
        }
        return n;
    }

    public static double freeFall(int ticks) {
        return FREE_FALL[Math.max(0, Math.min(FREE_FALL.length - 1, ticks))];
    }

    private static boolean finite(Location l) {
        return Double.isFinite(l.getX()) && Double.isFinite(l.getY()) && Double.isFinite(l.getZ())
                && Float.isFinite(l.getYaw()) && Float.isFinite(l.getPitch());
    }

    private boolean active(Player p, PlayerData d, CheckType t) {
        return plugin.violations().active(p, d, t);
    }

    /** Records a violation; true when the move should be set back. */
    private boolean flag(Player p, PlayerData d, CheckType t, double severity, String detail) {
        boolean cancel = plugin.violations().flag(p, d, t, severity, detail);
        return cancel && plugin.settings().setbacks;
    }

    /** Check tolerance, widened for Bedrock (Geyser) players whose movement is translated. */
    private static double sens(Settings s, CheckType t, PlayerData d) {
        double v = s.sens(t);
        return d.bedrock && s.bedrockLenient ? v * 1.6 : v;
    }

    private static long lag(int ping) {
        return Math.max(0, Math.min(ping, 1000));
    }

    // ================================================================== PlayerMoveEvent

    /** Frozen players may look around but not move. */
    private static void holdFrozen(PlayerMoveEvent e, PlayerData d, Location from, Location to) {
        long now = System.currentTimeMillis();
        if (to.getYaw() != from.getYaw() || to.getPitch() != from.getPitch()) d.lastInput = now;
        if (from.getWorld() != to.getWorld()) return;
        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();
        if (dx * dx + dy * dy + dz * dz <= 1.0E-8) return;
        d.lastInput = now;
        Location back = from.clone();
        back.setYaw(to.getYaw());
        back.setPitch(to.getPitch());
        d.move.selfTeleport = now;
        e.setTo(back);
    }

    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo();
        if (to == null) return;
        Settings s = plugin.settings();
        Player p = e.getPlayer();
        PlayerData d = plugin.players().get(p);
        if (d.frozen) {
            // a staff freeze holds even while the checks are switched off
            holdFrozen(e, d, e.getFrom(), to);
            return;
        }
        if (!s.enabled) return;
        PlayerData.Movement m = d.move;
        Location from = e.getFrom();
        long now = System.currentTimeMillis();
        World w = to.getWorld();
        if (w == null || from.getWorld() != w) {
            reset(m, to);
            return;
        }
        long gap = m.lastEvent == 0L ? 0L : now - m.lastEvent;
        m.lastEvent = now;
        m.events++;
        m.moveRate.add(now);

        if (!finite(to)) {
            if (active(p, d, CheckType.INVALIDMOVE)) {
                plugin.violations().flag(p, d, CheckType.INVALIDMOVE, 5.0, "non-finite position");
            }
            e.setCancelled(true);
            return;
        }

        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();
        double h = Math.sqrt(dx * dx + dz * dz);
        boolean moved = h > 1.0E-4 || Math.abs(dy) > 1.0E-4;
        boolean rotated = to.getYaw() != from.getYaw() || to.getPitch() != from.getPitch();
        if (moved || rotated) d.lastInput = now;

        int ping = d.ping();
        if (rotated) plugin.combat().onRotation(p, d, from.getYaw(), from.getPitch(), to.getYaw(), to.getPitch(), now);
        if (plugin.playerChecks().onMove(p, d, from, to, h, now)) {
            setback(e, m, from, to, from, now);
            return;
        }
        boolean timerCancel = timer(p, d, m, s, now, ping);
        if (!moved) {
            if (timerCancel) e.setCancelled(true);
            return;
        }
        m.lastMovedEvent = now;
        pushHistory(m, to, now);
        plugin.combat().trackKnockback(p, d, to, now);
        if (timerCancel) {
            setback(e, m, from, to, from, now);
            return;
        }

        // ---- impossible single moves (teleport-length jumps without a teleport)
        double dist = Math.sqrt(h * h + dy * dy);
        CheckConfig ci = s.check(CheckType.INVALIDMOVE);
        double maxDelta = ci.num("max-delta", 10.0);
        if (dist > maxDelta && !pushed(d, m, s, now, ping) && active(p, d, CheckType.INVALIDMOVE)) {
            if (flag(p, d, CheckType.INVALIDMOVE, 1.0 + dist / maxDelta, Text.f1(dist) + " blocks in one move")) {
                setback(e, m, from, to, from, now);
                return;
            }
        }

        if (p.isGliding()) {
            if (glide(p, d, m, s, w, to, h, dy, gap, now, ping)) setback(e, m, from, to, from, now);
            return;
        }
        if (skipPhysics(p, d, s, now, ping)) {
            relax(m, to, dy);
            return;
        }

        Physics.Env env = Physics.sample(p, w, to.getX(), to.getY(), to.getZ());
        remember(m, env, now);
        boolean support = env.ground || env.liquid || env.climb || env.web || env.scaffolding || env.powderSnow || env.bubble;
        m.lastPhysicsTime = now;
        if (!support) m.lastAirTime = now;
        boolean wasGround = m.wasGround;
        boolean air = !env.ground || !wasGround;
        pushSpeed(m, h, air);
        double scale = Math.max(1.0, Physics.attribute(p, Keys.SCALE, 1.0));
        boolean vExempt = verticalExempt(p, d, m, env, s, now, ping);
        Location target = null;

        // ---- support / airborne bookkeeping
        if (support) {
            if (m.airEvents > 0 || !wasGround) landed(p, d, m, env, s, w, to, now);
            double y = to.getY();
            m.groundY = y;
            m.peakY = y;
            m.apexY = y;
            m.apexEvents = 0;
            m.airEvents = 0;
            m.riseEvents = 0;
            m.flightBuffer = Math.max(0.0, m.flightBuffer - 0.25);
            m.ascendBuffer = Math.max(0.0, m.ascendBuffer - 0.5);
            if (env.ground) m.lastGroundTime = now;
        } else if (vExempt) {
            double y = to.getY();
            m.groundY = y;
            m.apexY = y;
            m.apexEvents = 0;
            m.airEvents = 0;
            m.riseEvents = 0;
            m.takeoffV0 = Math.max(0.42, dy);
            if (env.honey || Physics.amplifier(p, Keys.SLOW_FALLING) >= 0 || Physics.amplifier(p, Keys.LEVITATION) >= 0) {
                m.peakY = y;
            } else if (y > m.peakY) {
                m.peakY = y;
            }
        } else {
            if (m.airEvents == 0) {
                m.takeoffV0 = Math.max(Physics.jumpVelocity(p), dy);
                m.apexY = Math.max(from.getY(), to.getY());
                m.apexEvents = 0;
            }
            m.airEvents++;
            if (to.getY() > m.apexY) {
                m.apexY = to.getY();
                m.apexEvents = 0;
            } else {
                m.apexEvents++;
            }
            if (to.getY() > m.peakY) m.peakY = to.getY();
        }

        // ---- vertical: rise, mid-air rise, gravity
        if (!support && !vExempt) {
            Location t = vertical(p, d, m, s, env, to, dy, scale, now);
            if (t != null) target = t;
        }

        // ---- step
        if (wasGround && env.ground && dy > 0.0 && !vExempt && active(p, d, CheckType.STEP)) {
            CheckConfig cs = s.check(CheckType.STEP);
            double maxStep = Math.max(Physics.attribute(p, Keys.STEP_HEIGHT, 0.6) * scale, Physics.jumpVelocity(p))
                    + cs.num("margin", 0.05);
            if (dy > maxStep) {
                m.stepBuffer += 1.0;
                if (m.stepBuffer > cs.num("buffer", 0.0) * sens(s, CheckType.STEP, d)) {
                    m.stepBuffer = 0.0;
                    if (flag(p, d, CheckType.STEP, 1.0 + (dy - maxStep) * 2.0,
                            "stepped " + Text.f2(dy) + " blocks (max " + Text.f2(maxStep) + ")")) {
                        if (target == null) target = from;
                    }
                }
            }
        }

        // ---- jesus (walking on liquid)
        if (!support && env.liquidBelow && !env.liquid && !vExempt && Math.abs(dy) < 0.08 && h > 0.04
                && !recent(now, m.lastLiquid, 300L) && active(p, d, CheckType.JESUS)) {
            CheckConfig cj = s.check(CheckType.JESUS);
            m.jesusMoves++;
            if (m.jesusMoves > cj.num("moves", 8.0) * sens(s, CheckType.JESUS, d)) {
                m.jesusMoves = 0;
                if (flag(p, d, CheckType.JESUS, 1.5, "walked on liquid for " + cj.integer("moves", 8) + "+ moves")) {
                    if (target == null) target = m.setback;
                }
            }
        } else if (support || Math.abs(dy) > 0.2) {
            m.jesusMoves = Math.max(0, m.jesusMoves - 2);
        }

        // ---- ground spoof (NoFall that lies about being on the ground)
        if (!d.bedrock && !vExempt && active(p, d, CheckType.NOFALL)) {
            boolean claims = p.isOnGround();
            if (claims && !support && dy < -0.08 && !env.unknown) {
                if (++m.groundSpoof >= s.check(CheckType.NOFALL).integer("spoof-moves", 3)) {
                    m.groundSpoof = 0;
                    m.spoofFall = true;
                    flag(p, d, CheckType.NOFALL, 1.0, "claims ground while falling " + Text.f2(-dy * 20.0) + " m/s");
                }
            } else if (!claims || support) {
                m.groundSpoof = 0;
            }
        }

        // ---- horizontal speed
        Location speedTarget = speed(p, d, m, s, env, now, ping);
        if (speedTarget != null && target == null) target = speedTarget;

        // ---- noslow
        if (noslow(p, d, m, s, env, now, ping) && target == null) target = from;

        // ---- phase
        if (phase(p, d, m, s, w, env, from, to, h, dy, now, ping) && target == null) target = from;

        if (target != null) {
            setback(e, m, from, to, target, now);
            return;
        }
        if ((env.ground || env.liquid || env.climb) && m.speedBuffer < 1.0 && m.ascendBuffer <= 0.0 && m.flightBuffer < 1.0) {
            m.setback = to.clone();
        }
        m.wasGround = env.ground;
        m.hasLast = true;
        m.lastX = to.getX();
        m.lastY = to.getY();
        m.lastZ = to.getZ();
        m.lastYaw = to.getYaw();
        m.lastPitch = to.getPitch();
    }

    // ================================================================== vertical

    private Location vertical(Player p, PlayerData d, PlayerData.Movement m, Settings s, Physics.Env env,
                              Location to, double dy, double scale, long now) {
        CheckConfig cf = s.check(CheckType.FLIGHT);
        double sf = sens(s, CheckType.FLIGHT, d);
        boolean flightOn = active(p, d, CheckType.FLIGHT);
        boolean spiderOn = active(p, d, CheckType.SPIDER);
        boolean wall = env.wall || recent(now, m.lastWall, 150L);
        CheckType climbType = wall && spiderOn ? CheckType.SPIDER : CheckType.FLIGHT;
        boolean climbOn = climbType == CheckType.SPIDER || flightOn;
        boolean bouncing = now < m.bounceUntil;
        Location target = null;

        // (1) total rise above the last supported position
        if (dy > 0.0 && climbOn) {
            double bounce = bouncing ? m.bounceAllowance : 0.0;
            double allowed = Physics.simulateJump(m.takeoffV0) * scale + cf.num("rise-margin", 0.6) + bounce;
            double rise = to.getY() - m.groundY;
            if (rise > allowed) {
                m.ascendBuffer += 1.0;
                if (m.ascendBuffer > cf.num("rise-buffer", 1.0) * sf) {
                    m.ascendBuffer = 0.0;
                    String what = climbType == CheckType.SPIDER ? "climbed " : "rose ";
                    if (flag(p, d, climbType, 1.0 + (rise - allowed),
                            what + Text.f2(rise) + " blocks without support (max " + Text.f2(allowed) + ")")) {
                        target = m.setback;
                    }
                }
            }
        }

        // (2) still rising long after a jump would have peaked
        int apexTicks = ticksToApex(m.takeoffV0) + cf.integer("apex-margin", 3);
        if (dy > 0.01 && m.airEvents > apexTicks && !bouncing && climbOn) {
            m.riseEvents++;
            if (m.riseEvents >= Math.max(1, (int) Math.round(cf.num("rise-events", 2.0) * sf))) {
                m.riseEvents = 0;
                if (flag(p, d, climbType, 1.2,
                        "rising +" + Text.f3(dy) + " after " + m.airEvents + " airborne ticks (jump peaks at " + (apexTicks - 3) + ")")) {
                    if (target == null) target = m.setback;
                }
            }
        }

        // (3) falling slower than gravity (glide / hover / slow-fall hacks)
        int minTicks = cf.integer("glide-ticks", 12);
        if (flightOn && !bouncing && m.apexEvents >= minTicks) {
            int k = Math.min(m.apexEvents, FREE_FALL.length - 1);
            double expected = FREE_FALL[k] * cf.num("gravity-ratio", 0.3);
            double drop = m.apexY - to.getY();
            if (drop < expected - 0.1) {
                m.flightBuffer += 1.0;
                if (m.flightBuffer > cf.num("buffer", 2.0) * sf) {
                    m.flightBuffer = 0.0;
                    boolean hover = drop < 0.15;
                    if (flag(p, d, CheckType.FLIGHT, 1.0 + (expected - drop) / 2.0,
                            (hover ? "hovering: fell " : "gliding: fell ") + Text.f2(drop) + " of " + Text.f2(FREE_FALL[k])
                                    + " blocks in " + k + " ticks")) {
                        if (target == null) target = m.setback;
                    }
                    m.apexY = to.getY();
                    m.apexEvents = 0;
                }
            } else {
                m.flightBuffer = Math.max(0.0, m.flightBuffer - 0.5);
            }
        }
        return target;
    }

    private boolean verticalExempt(Player p, PlayerData d, PlayerData.Movement m, Physics.Env env, Settings s, long now, int ping) {
        if (env.unknown || env.honey) return true;
        try {
            if (!p.hasGravity()) return true;
        } catch (Throwable ignored) {
            // very old API
        }
        if (!Physics.vanillaGravity(p)) return true;
        if (Physics.amplifier(p, Keys.LEVITATION) >= 0 || Physics.amplifier(p, Keys.SLOW_FALLING) >= 0) {
            m.lastLevitation = now;
            return true;
        }
        long lag = lag(ping);
        return recent(now, m.lastLevitation, 1500L + lag)
                || recent(now, d.lastVelocity, s.graceVelocity + lag)
                || recent(now, d.lastExplosion, 2500L + lag)
                || recent(now, m.lastClimb, 500L)
                || recent(now, m.lastWeb, 500L)
                || recent(now, m.lastPowderSnow, 500L)
                || recent(now, m.lastHoney, 500L)
                || recent(now, m.lastLiquid, 1000L + lag)
                || recent(now, m.lastBubble, 2000L + lag)
                || recent(now, m.lastGlide, 1500L + lag)
                || recent(now, d.lastRiptide, 3000L + lag)
                || recent(now, d.lastVehicle, 1500L + lag)
                || recent(now, d.lastFlying, 1500L + lag)
                || recent(now, d.lastTeleport, s.graceTeleport + lag);
    }

    /** States where the movement model does not apply at all. */
    private boolean skipPhysics(Player p, PlayerData d, Settings s, long now, int ping) {
        try {
            if (p.isFlying()) {
                d.lastFlying = now;
                return true;
            }
            if (p.isInsideVehicle()) {
                d.lastVehicle = now;
                return true;
            }
            if (p.getGameMode() == GameMode.SPECTATOR || p.isSleeping() || p.isDead()) return true;
        } catch (Throwable t) {
            return true;
        }
        if (Compat.riptiding(p, d.lastRiptide)) return true;
        long lag = lag(ping);
        return recent(now, d.lastTeleport, s.graceTeleport + lag)
                || recent(now, d.lastWorldChange, s.graceWorld + lag)
                || recent(now, d.lastRespawn, s.graceRespawn + lag)
                || recent(now, d.lastGamemodeChange, s.graceGamemode)
                || now - d.joinTime < s.graceJoin;
    }

    /** Something outside the player's control moved them very fast. */
    private static boolean pushed(PlayerData d, PlayerData.Movement m, Settings s, long now, int ping) {
        long lag = lag(ping);
        return recent(now, d.lastVelocity, s.graceVelocity + lag)
                || recent(now, d.lastExplosion, 3000L + lag)
                || recent(now, d.lastRiptide, 3500L + lag)
                || recent(now, m.lastGlide, 2500L + lag)
                || recent(now, d.lastVehicle, 2000L + lag)
                || recent(now, d.lastTeleport, s.graceTeleport + lag)
                || recent(now, d.lastFlying, 2000L + lag);
    }

    // ================================================================== landing / nofall

    private void landed(Player p, PlayerData d, PlayerData.Movement m, Physics.Env env, Settings s, World w, Location to, long now) {
        double fall = m.peakY - to.getY();
        boolean spoofed = m.spoofFall;
        m.spoofFall = false;
        m.landTime = now;
        m.landFall = fall;
        if (fall > 0.5 && (env.slime || env.bed)) {
            // slime returns the full fall height, beds about 66% of the impact speed (~44% height)
            m.bounceAllowance = (env.slime ? fall : fall * 0.45) + 1.0;
            m.bounceUntil = now + 1500L + Math.round(fall * 80.0);
        }
        if (fall < 1.0 || d.bedrock || env.liquid || env.web || env.climb || env.scaffolding || env.powderSnow
                || env.bubble || env.slime || env.honey || env.unknown) {
            return;
        }
        if (!active(p, d, CheckType.NOFALL)) return;
        GameMode gm = p.getGameMode();
        if (gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR || p.isInvulnerable()) return;
        double safe = Physics.attribute(p, Keys.SAFE_FALL, 3.0);
        double mult = Physics.attribute(p, Keys.FALL_MULTIPLIER, 1.0);
        CheckConfig c = s.check(CheckType.NOFALL);
        if (mult <= 0.0 || fall < safe + c.num("min-extra-fall", 1.5)) return;
        Material below = Physics.type(w, Physics.floor(to.getX()), Physics.floor(to.getY() - 0.2), Physics.floor(to.getZ()));
        if (below != null && Materials.isSoftLanding(below)) return;
        if (Physics.amplifier(p, Keys.SLOW_FALLING) >= 0 || !fallDamageEnabled(w)) return;
        if (recent(now, d.lastDamage, 800L) || recent(now, d.combat.lastAttack, 1500L) || recent(now, d.lastVelocity, 4000L)
                || recent(now, d.lastExplosion, 4000L) || recent(now, m.lastGlide, 2000L) || recent(now, d.lastTeleport, 3000L)
                || recent(now, d.lastVehicle, 2000L) || recent(now, d.lastRiptide, 4000L) || recent(now, m.lastLevitation, 2500L)
                || recent(now, d.lastFlying, 3000L) || recent(now, m.lastClimb, 1500L) || recent(now, m.lastLiquid, 1500L)
                || recent(now, m.lastWeb, 1500L) || recent(now, m.lastHoney, 1500L)) {
            return;
        }
        final double expected = Math.ceil((fall - safe) * mult);
        final long landTime = now;
        final Location landAt = to.clone();
        m.awaitFallDamage = true;
        plugin.scheduler().entityLater(p, () -> verifyFall(p, d, landTime, landAt, fall, expected, spoofed), 8L);
    }

    private void verifyFall(Player p, PlayerData d, long landTime, Location landAt, double fall, double expected, boolean spoofed) {
        PlayerData.Movement m = d.move;
        if (!m.awaitFallDamage || m.landTime != landTime) return;
        m.awaitFallDamage = false;
        if (!p.isOnline() || p.isDead()) return;
        if (d.lastFallDamage >= landTime - 100L) return;
        if (d.lastTeleport >= landTime || m.selfTeleport >= landTime - 60L) return;
        Location now = p.getLocation();
        if (now.getWorld() != landAt.getWorld() || now.distanceSquared(landAt) > 36.0) return;
        boolean cancel = flag(p, d, CheckType.NOFALL, 1.0 + expected / 4.0,
                "no fall damage after " + Text.f1(fall) + " blocks" + (spoofed ? " (ground spoof)" : ""));
        if (cancel && plugin.settings().nofallDamage && expected > 0.0) {
            try {
                p.damage(expected);
            } catch (Throwable ignored) {
                // player left or damage was blocked
            }
        }
    }

    private static boolean fallDamageEnabled(World w) {
        try {
            Boolean v = w.getGameRuleValue(GameRule.FALL_DAMAGE);
            return v == null || v;
        } catch (Throwable t) {
            // unknown game rule API: assume enabled only if we cannot tell otherwise
            return true;
        }
    }

    // ================================================================== speed

    private Location speed(Player p, PlayerData d, PlayerData.Movement m, Settings s, Physics.Env env, long now, int ping) {
        if (!active(p, d, CheckType.SPEED)) return null;
        CheckConfig c = s.check(CheckType.SPEED);
        int window = Math.max(4, Math.min(40, c.integer("window", 8)));
        if (m.spdCount < window) return null;
        double avg = windowSum(m, window) / window * 20.0;
        boolean anyAir = windowAir(m, window);
        double limit = speedLimit(p, d, m, env, s, anyAir, now, ping);
        double ss = sens(s, CheckType.SPEED, d);
        double lim = limit * (1.0 + c.num("slack", 0.08) * ss);
        m.lastSpeed = avg;
        m.windowSpeed = avg;
        if (avg > m.peakSpeed) m.peakSpeed = avg;
        if (avg <= lim) {
            m.speedBuffer = Math.max(0.0, m.speedBuffer - 0.15);
            return null;
        }
        double over = avg / lim - 1.0;
        m.speedBuffer += 1.0 + over * 3.0;
        double buffer = c.num("buffer", 3.0) * ss;
        if (m.speedBuffer <= buffer) return null;
        m.speedBuffer = buffer * 0.5;
        if (flag(p, d, CheckType.SPEED, 0.6 + over * 4.0,
                Text.f2(avg) + " m/s, limit " + Text.f2(lim) + (anyAir ? " (air)" : " (ground)"))) {
            m.spdCount = 0;
            return m.setback;
        }
        return null;
    }

    private double speedLimit(Player p, PlayerData d, PlayerData.Movement m, Physics.Env env, Settings s, boolean air, long now, int ping) {
        double attr = Physics.attribute(p, Keys.MOVEMENT_SPEED, 0.1);
        if (!(attr > 0.0)) attr = 0.1;
        // the sprint flag reaches the server after the client already sped up
        if (!p.isSprinting()) attr *= 1.3;
        if (attr >= m.peakAttr || now - m.peakAttrTime > 1500L) {
            m.peakAttr = attr;
            m.peakAttrTime = now;
        }
        double a = Math.max(attr, m.peakAttr);
        double ground = a / 0.454 * 20.0;
        double limit = air ? ground * 1.6 + 0.6 : ground * 1.12 + 0.35;
        long lag = lag(ping);
        boolean head = recent(now, m.lastHeadBlocked, 1200L);
        if (head) limit *= 1.3;
        if (recent(now, m.lastIce, 2000L)) limit *= head ? 4.2 : 2.7;
        if (recent(now, m.lastSlime, 1500L)) limit *= 1.7;
        if (recent(now, m.lastSoulSand, 1500L) && Physics.bootsLevel(p, Keys.SOUL_SPEED) > 0) limit *= 1.35;
        if (env.liquid || recent(now, m.lastLiquid, 2000L)) {
            double water = 7.5 + 2.6 * Physics.bootsLevel(p, Keys.DEPTH_STRIDER);
            if (Physics.amplifier(p, Keys.DOLPHINS_GRACE) >= 0) water = Math.max(water, 32.0);
            limit = Math.max(limit, water);
        }
        if (recent(now, d.lastVelocity, s.graceVelocity + lag)) limit += m.velH * 36.0 + 2.5;
        if (recent(now, d.lastExplosion, 2500L + lag)) limit += 14.0;
        if (recent(now, m.lastGlide, 2500L + lag)) limit += 35.0;
        if (recent(now, d.lastVehicle, 2000L + lag)) limit += 12.0;
        if (recent(now, d.lastRiptide, 3000L + lag)) limit += 45.0;
        if (recent(now, m.lastBubble, 1500L)) limit += 3.0;
        if (recent(now, d.lastFlying, 2500L + lag)) limit += 12.0;
        return limit;
    }

    private static void pushSpeed(PlayerData.Movement m, double h, boolean air) {
        int i = m.spdIdx;
        m.spdDist[i] = h;
        m.spdAir[i] = air;
        m.spdIdx = (i + 1) % m.spdDist.length;
        if (m.spdCount < m.spdDist.length) m.spdCount++;
    }

    private static double windowSum(PlayerData.Movement m, int n) {
        double sum = 0.0;
        int len = m.spdDist.length;
        for (int k = 1; k <= n; k++) sum += m.spdDist[(m.spdIdx - k + len) % len];
        return sum;
    }

    private static boolean windowAir(PlayerData.Movement m, int n) {
        int len = m.spdDist.length;
        for (int k = 1; k <= n; k++) {
            if (m.spdAir[(m.spdIdx - k + len) % len]) return true;
        }
        return false;
    }

    // ================================================================== noslow

    private boolean noslow(Player p, PlayerData d, PlayerData.Movement m, Settings s, Physics.Env env, long now, int ping) {
        boolean using;
        try {
            using = p.isHandRaised();
        } catch (Throwable t) {
            using = false;
        }
        if (!using) {
            m.useSince = 0L;
            return false;
        }
        if (m.useSince == 0L) m.useSince = now;
        long lag = lag(ping);
        if (now - m.useSince < 450L + lag / 2 || m.spdCount < 6 || !active(p, d, CheckType.NOSLOW)) return false;
        boolean slippery = recent(now, m.lastIce, 2500L) || recent(now, m.lastSlime, 1500L) || env.liquid
                || recent(now, m.lastLiquid, 1500L) || recent(now, d.lastVelocity, s.graceVelocity + lag)
                || recent(now, d.lastExplosion, 2500L + lag) || recent(now, m.lastGlide, 2500L + lag)
                || recent(now, d.lastRiptide, 3000L + lag) || recent(now, d.lastVehicle, 2000L + lag)
                || recent(now, m.lastBubble, 1500L) || recent(now, d.lastFlying, 2000L + lag);
        if (slippery) return false;
        CheckConfig c = s.check(CheckType.NOSLOW);
        double avg = windowSum(m, 6) / 6.0 * 20.0;
        boolean anyAir = windowAir(m, 6);
        double factor = Math.max(1.0, Physics.attribute(p, Keys.MOVEMENT_SPEED, 0.1) / 0.1);
        double sn = sens(s, CheckType.NOSLOW, d);
        double limit = (anyAir ? c.num("air-limit", 4.6) : c.num("ground-limit", 2.6)) * factor * (1.0 + 0.1 * sn);
        if (avg <= limit) {
            m.noslowBuffer = Math.max(0.0, m.noslowBuffer - 0.25);
            return false;
        }
        m.noslowBuffer += 1.0;
        if (m.noslowBuffer <= c.num("buffer", 3.0) * sn) return false;
        m.noslowBuffer = 0.0;
        return flag(p, d, CheckType.NOSLOW, 0.5 + (avg / limit - 1.0) * 3.0,
                Text.f2(avg) + " m/s while using " + usedItem(p) + " (max " + Text.f2(limit) + ")");
    }

    private static String usedItem(Player p) {
        try {
            ItemStack main = p.getInventory().getItemInMainHand();
            if (main != null && Materials.slowsWhenUsed(main.getType())) return Materials.pretty(main.getType());
            ItemStack off = p.getInventory().getItemInOffHand();
            if (off != null && Materials.slowsWhenUsed(off.getType())) return Materials.pretty(off.getType());
        } catch (Throwable ignored) {
            // inventory unavailable
        }
        return "an item";
    }

    // ================================================================== phase

    private boolean phase(Player p, PlayerData d, PlayerData.Movement m, Settings s, World w, Physics.Env env,
                          Location from, Location to, double h, double dy, long now, int ping) {
        if (env.unknown || !active(p, d, CheckType.PHASE)) return false;
        if (recent(now, d.lastExplosion, 1500L + lag(ping))) return false;
        CheckConfig c = s.check(CheckType.PHASE);
        double half = Math.max(0.1, p.getWidth() / 2.0 - 0.12);
        BoundingBox toBox = new BoundingBox(to.getX() - half, to.getY() + 0.1, to.getZ() - half,
                to.getX() + half, to.getY() + 0.55, to.getZ() + half);
        String detail = null;
        if (Physics.collides(w, toBox, false)) {
            BoundingBox fromBox = new BoundingBox(from.getX() - half, from.getY() + 0.1, from.getZ() - half,
                    from.getX() + half, from.getY() + 0.55, from.getZ() + half);
            if (!Physics.collides(w, fromBox, false)) detail = "moved into a solid block";
        }
        if (detail == null && Math.abs(dy) > 1.5 && h < 1.0) {
            Vector a = new Vector(from.getX(), from.getY() + 0.5, from.getZ());
            Vector b = new Vector(to.getX(), to.getY() + 0.5, to.getZ());
            if (Raytrace.occluded(w, a, b, Long.MIN_VALUE)) detail = "clipped " + Text.f1(Math.abs(dy)) + " blocks through a floor";
        }
        if (detail == null && h > 1.2 && !pushed(d, m, s, now, ping)) {
            Vector a1 = new Vector(from.getX(), from.getY() + 0.5, from.getZ());
            Vector b1 = new Vector(to.getX(), to.getY() + 0.5, to.getZ());
            Vector a2 = new Vector(from.getX(), from.getY() + 1.5, from.getZ());
            Vector b2 = new Vector(to.getX(), to.getY() + 1.5, to.getZ());
            if (Raytrace.occluded(w, a1, b1, Long.MIN_VALUE) && Raytrace.occluded(w, a2, b2, Long.MIN_VALUE)) {
                detail = "clipped " + Text.f1(h) + " blocks through a wall";
            }
        }
        if (detail == null) {
            m.phaseBuffer = Math.max(0.0, m.phaseBuffer - 0.1);
            return false;
        }
        m.phaseBuffer += 1.0;
        if (m.phaseBuffer <= c.num("buffer", 0.0) * sens(s, CheckType.PHASE, d)) return false;
        m.phaseBuffer = 0.0;
        return flag(p, d, CheckType.PHASE, 2.0, detail);
    }

    // ================================================================== timer

    private boolean timer(Player p, PlayerData d, PlayerData.Movement m, Settings s, long now, int ping) {
        long last = m.timerLast;
        m.timerLast = now;
        if (last == 0L || d.bedrock) return false;
        if (!active(p, d, CheckType.TIMER)) {
            m.timerBalance = 0.0;
            return false;
        }
        CheckConfig c = s.check(CheckType.TIMER);
        long elapsed = now - last;
        double credit = c.num("max-lag-credit-ms", 3000.0);
        m.timerBalance += 50.0 - elapsed;
        if (m.timerBalance < -credit) m.timerBalance = -credit;
        if (plugin.ticks().lagging(s.tpsThreshold) || plugin.ticks().worstGapMs() > 400.0) {
            if (m.timerBalance > 0.0) m.timerBalance = 0.0;
            return false;
        }
        double limit = c.num("max-balance-ms", 250.0) + lag(ping) * 0.4;
        if (m.timerBalance <= limit) {
            if (m.timerBuffer > 0.0) m.timerBuffer = Math.max(0.0, m.timerBuffer - 0.005);
            return false;
        }
        double excess = m.timerBalance - limit;
        m.timerBalance = limit * 0.5;
        m.timerBuffer += 1.0;
        if (m.timerBuffer < c.num("buffer", 2.0) * sens(s, CheckType.TIMER, d)) return false;
        m.timerBuffer = 0.5;
        double rate = m.moveRate.count(now) / 5.0;
        return flag(p, d, CheckType.TIMER, 1.0 + excess / 100.0,
                "+" + Math.round(excess) + "ms ahead, " + Math.round(rate / 20.0 * 100.0) + "% game speed");
    }

    // ================================================================== elytra

    private boolean glide(Player p, PlayerData d, PlayerData.Movement m, Settings s, World w, Location to,
                          double h, double dy, long gap, long now, int ping) {
        m.lastGlide = now;
        double y = to.getY();
        m.groundY = y;
        m.peakY = y;
        m.apexY = y;
        m.apexEvents = 0;
        m.airEvents = 0;
        m.spdCount = 0;
        m.takeoffV0 = Math.max(0.42, dy);
        m.wasGround = false;
        if (!active(p, d, CheckType.GLIDE)) {
            m.glideStart = 0L;
            return false;
        }
        long lag = lag(ping);
        boolean boosted = recent(now, d.lastBoost, 3200L + lag) || recent(now, d.lastVelocity, s.graceVelocity + lag)
                || recent(now, d.lastExplosion, 2500L + lag) || recent(now, d.lastRiptide, 3500L + lag)
                || recent(now, d.lastTeleport, s.graceTeleport + lag);
        boolean loaded = Physics.block(w, Physics.floor(to.getX()), Physics.floor(y), Physics.floor(to.getZ())) != null;
        if (m.glideStart == 0L || boosted || gap > 250L || !loaded) {
            m.glideStart = now;
            m.glideRefY = y;
            m.glideRefTime = now;
            m.glideRefSpeed = h;
            m.glideHoverWindows = 0;
            return false;
        }
        CheckConfig c = s.check(CheckType.GLIDE);
        double sg = sens(s, CheckType.GLIDE, d);
        boolean cancel = false;
        double speed = Math.sqrt(h * h + dy * dy);
        double max = c.num("max-speed", 4.2);
        if (speed > max) {
            m.glideBuffer += 1.0;
            if (m.glideBuffer > c.num("buffer", 1.0) * sg) {
                m.glideBuffer = 0.0;
                cancel = flag(p, d, CheckType.GLIDE, 1.0 + (speed - max), Text.f1(speed * 20.0) + " m/s without a boost");
            }
        } else {
            m.glideBuffer = Math.max(0.0, m.glideBuffer - 0.1);
        }
        if (now - m.glideRefTime >= 1000L) {
            double dyw = y - m.glideRefY;
            // drag removes ~18% speed per second: holding height AND speed without rockets is impossible
            boolean impossible = h < 0.25 ? dyw > -0.3 : dyw > -0.05 && h >= m.glideRefSpeed * 0.93;
            if (impossible) {
                m.glideHoverWindows++;
            } else {
                m.glideHoverWindows = 0;
            }
            int need = Math.max(2, (int) Math.round(c.num("windows", 2.0) * sg));
            if (m.glideHoverWindows >= need) {
                m.glideHoverWindows = 0;
                cancel |= flag(p, d, CheckType.GLIDE, 1.5,
                        (dyw > 0.05 ? "climbed " + Text.f1(dyw) + " blocks" : "held altitude") + " at "
                                + Text.f1(h * 20.0) + " m/s for " + need + "s without rockets");
            }
            m.glideRefY = y;
            m.glideRefTime = now;
            m.glideRefSpeed = h;
        }
        return cancel;
    }

    // ================================================================== periodic (motionless cheats)

    /** Every 10 ticks per player: catches hovering in place, which sends no move events at all. */
    public void hoverTick(Player p, PlayerData d) {
        Settings s = plugin.settings();
        PlayerData.Movement m = d.move;
        long now = System.currentTimeMillis();
        if (!s.enabled || d.bedrock || d.frozen || now - m.lastMovedEvent < 450L) {
            m.spoofTicks = 0;
            return;
        }
        int ping = d.ping();
        if (!active(p, d, CheckType.FLIGHT) || skipPhysics(p, d, s, now, ping) || p.isGliding() || !p.isOnGround()) {
            m.spoofTicks = 0;
            return;
        }
        Location l = p.getLocation();
        World w = l.getWorld();
        if (w == null) return;
        Physics.Env env = Physics.sample(p, w, l.getX(), l.getY(), l.getZ());
        if (env.ground || env.unknown || env.liquid || env.climb || env.web || env.scaffolding || env.powderSnow
                || env.bubble || env.honey || verticalExempt(p, d, m, env, s, now, ping)) {
            m.spoofTicks = 0;
            return;
        }
        double half = p.getWidth() / 2.0 + 0.1;
        BoundingBox below = new BoundingBox(l.getX() - half, l.getY() - 0.7, l.getZ() - half, l.getX() + half, l.getY(), l.getZ() + half);
        if (Physics.collides(w, below, true)) {
            m.spoofTicks = 0;
            return;
        }
        if (++m.spoofTicks < Math.max(2, Math.min(20, s.check(CheckType.FLIGHT).integer("hover-checks", 3)))) return;
        m.spoofTicks = 0;
        if (!flag(p, d, CheckType.FLIGHT, 2.0, "hovering in place while claiming to stand on ground")) return;
        Location back = m.setback;
        if (back == null || back.getWorld() != w || back.distanceSquared(l) > s.maxSetbackDistance * s.maxSetbackDistance) return;
        back = back.clone();
        back.setYaw(l.getYaw());
        back.setPitch(l.getPitch());
        m.selfTeleport = now;
        Compat.teleport(p, back);
    }

    // ================================================================== vehicles

    public void onVehicleMove(Player p, PlayerData d, Entity vehicle, Location from, Location to) {
        long now = System.currentTimeMillis();
        d.lastVehicle = now;
        PlayerData.Movement m = d.move;
        World w = to.getWorld();
        if (w == null || from.getWorld() != w || !active(p, d, CheckType.VEHICLE)) return;
        String type = vehicle.getType().name();
        try {
            if (!vehicle.hasGravity()) return;
        } catch (Throwable ignored) {
            // assume gravity
        }
        if (type.contains("GHAST") || type.contains("PHANTOM") || type.contains("BEE") || type.contains("ALLAY")
                || type.contains("PARROT") || type.contains("VEX") || type.contains("BLAZE")) {
            return;
        }
        Settings s = plugin.settings();
        CheckConfig c = s.check(CheckType.VEHICLE);
        double sv = sens(s, CheckType.VEHICLE, d);
        boolean boat = type.contains("BOAT") || type.contains("RAFT") || type.contains("MINECART");
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        double h = Math.sqrt(dx * dx + dz * dz);
        if (!boat && h > c.num("mount-max-speed", 1.6) && !recent(now, d.lastVelocity, 2000L) && !recent(now, d.lastExplosion, 2500L)) {
            if (flag(p, d, CheckType.VEHICLE, 1.0 + h, pretty(type) + " moved " + Text.f1(h * 20.0) + " m/s")) {
                eject(p);
                return;
            }
        }
        BoundingBox bb = vehicle.getBoundingBox();
        BoundingBox under = new BoundingBox(bb.getMinX() - 0.05, bb.getMinY() - 0.6, bb.getMinZ() - 0.05,
                bb.getMaxX() + 0.05, bb.getMinY() + 0.05, bb.getMaxZ() + 0.05);
        boolean support = Physics.collides(w, under, true) || liquidOrRail(w, bb);
        if (support || recent(now, d.lastVelocity, 2000L) || recent(now, d.lastExplosion, 2500L)) {
            m.vehicleAirSince = 0L;
            m.vehicleRefY = to.getY();
            return;
        }
        if (m.vehicleAirSince == 0L) {
            m.vehicleAirSince = now;
            m.vehicleRefY = to.getY();
            return;
        }
        if (to.getY() < m.vehicleRefY - 0.5) {
            m.vehicleRefY = to.getY();
            m.vehicleAirSince = now;
            return;
        }
        double rise = to.getY() - m.vehicleRefY;
        double maxRise = boat ? c.num("boat-max-rise", 0.8) : c.num("mount-max-rise", 6.0);
        long maxAir = Math.round((boat ? c.num("boat-air-ms", 1500.0) : c.num("mount-air-ms", 3000.0)) * sv);
        long air = now - m.vehicleAirSince;
        if (rise > maxRise || air > maxAir) {
            m.vehicleAirSince = now;
            m.vehicleRefY = to.getY();
            String detail = rise > maxRise
                    ? pretty(type) + " rose " + Text.f1(rise) + " blocks in the air"
                    : pretty(type) + " stayed airborne " + air + "ms without falling";
            if (flag(p, d, CheckType.VEHICLE, 1.5, detail)) eject(p);
        }
    }

    /** "OAK_BOAT" -> "oak boat". */
    private static String pretty(String enumName) {
        return enumName.toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
    }

    private static void eject(Player p) {
        try {
            p.leaveVehicle();
        } catch (Throwable ignored) {
            // vehicle already gone
        }
    }

    private static boolean liquidOrRail(World w, BoundingBox bb) {
        int x = Physics.floor(bb.getCenterX());
        int z = Physics.floor(bb.getCenterZ());
        int y = Physics.floor(bb.getMinY());
        for (int dy = 0; dy >= -1; dy--) {
            Block b = Physics.block(w, x, y + dy, z);
            if (b == null) return true;
            String n = b.getType().name();
            if (n.contains("RAIL") || Materials.LIQUID_LIKE.contains(b.getType())) return true;
            try {
                if (b.getBlockData() instanceof org.bukkit.block.data.Waterlogged
                        && ((org.bukkit.block.data.Waterlogged) b.getBlockData()).isWaterlogged()) {
                    return true;
                }
            } catch (Throwable ignored) {
                // block data unavailable
            }
        }
        return false;
    }

    // ================================================================== state changes from listeners

    public void onTeleport(Player p, Location to) {
        if (to == null) return;
        PlayerData d = plugin.players().get(p);
        long now = System.currentTimeMillis();
        boolean self = now - d.move.selfTeleport < 250L;
        reset(d.move, to);
        if (!self) d.lastTeleport = now;
    }

    public void onVelocity(Player p, Vector v) {
        PlayerData d = plugin.players().get(p);
        long now = System.currentTimeMillis();
        double h = Math.sqrt(v.getX() * v.getX() + v.getZ() * v.getZ());
        PlayerData.Movement m = d.move;
        if (!recent(now, d.lastVelocity, 1000L) || h > m.velH) m.velH = h;
        m.velY = v.getY();
        d.lastVelocity = now;
        plugin.combat().onVelocity(p, d, v, now);
    }

    public void onElytraBoost(Player p) {
        plugin.players().get(p).lastBoost = System.currentTimeMillis();
    }

    public void onRiptide(Player p) {
        plugin.players().get(p).lastRiptide = System.currentTimeMillis();
    }

    /** Pistons, wind charges, explosions and anything else that shoves the player. */
    public void onPush(Player p) {
        plugin.players().get(p).lastExplosion = System.currentTimeMillis();
    }

    public void onDamage(Player p, boolean fall, boolean explosion) {
        PlayerData d = plugin.players().get(p);
        long now = System.currentTimeMillis();
        d.lastDamage = now;
        if (fall) d.lastFallDamage = now;
        if (explosion) d.lastExplosion = now;
    }

    public void onFlightToggle(Player p) {
        plugin.players().get(p).lastFlying = System.currentTimeMillis();
    }

    public void onGlideToggle(Player p, boolean gliding) {
        PlayerData d = plugin.players().get(p);
        d.move.lastGlide = System.currentTimeMillis();
        if (!gliding) d.move.glideStart = 0L;
    }

    public void onVehicleChange(Player p) {
        PlayerData d = plugin.players().get(p);
        d.lastVehicle = System.currentTimeMillis();
        d.move.vehicleAirSince = 0L;
    }

    public void onWorldChange(Player p) {
        PlayerData d = plugin.players().get(p);
        d.lastWorldChange = System.currentTimeMillis();
        reset(d.move, p.getLocation());
    }

    public void onRespawn(Player p, Location at) {
        PlayerData d = plugin.players().get(p);
        d.lastRespawn = System.currentTimeMillis();
        reset(d.move, at);
    }

    public void onGamemode(Player p) {
        PlayerData d = plugin.players().get(p);
        d.lastGamemodeChange = System.currentTimeMillis();
        plugin.violations().invalidate(d);
    }

    // ================================================================== bookkeeping

    private static void remember(PlayerData.Movement m, Physics.Env env, long now) {
        if (env.ice) m.lastIce = now;
        if (env.slime) m.lastSlime = now;
        if (env.honey) m.lastHoney = now;
        if (env.climb || env.scaffolding) m.lastClimb = now;
        if (env.liquid) m.lastLiquid = now;
        if (env.web) m.lastWeb = now;
        if (env.bubble) m.lastBubble = now;
        if (env.soulSand) m.lastSoulSand = now;
        if (env.powderSnow) m.lastPowderSnow = now;
        if (env.bed) m.lastBed = now;
        if (env.headBlocked) m.lastHeadBlocked = now;
        if (env.wall) m.lastWall = now;
    }

    private static void pushHistory(PlayerData.Movement m, Location to, long now) {
        int i = m.histIdx;
        m.histX[i] = to.getX();
        m.histY[i] = to.getY();
        m.histZ[i] = to.getZ();
        m.histT[i] = now;
        m.histIdx = (i + 1) % m.histX.length;
        if (m.histCount < m.histX.length) m.histCount++;
    }

    /** Excused movement (flying, vehicles, grace windows): keep references fresh so nothing stale is compared later. */
    private static void relax(PlayerData.Movement m, Location to, double dy) {
        double y = to.getY();
        m.groundY = y;
        m.peakY = y;
        m.apexY = y;
        m.apexEvents = 0;
        m.airEvents = 0;
        m.riseEvents = 0;
        m.takeoffV0 = Math.max(0.42, dy);
        m.spdCount = 0;
        m.speedBuffer = Math.max(0.0, m.speedBuffer - 0.5);
        m.flightBuffer = 0.0;
        m.ascendBuffer = 0.0;
        m.groundSpoof = 0;
        m.jesusMoves = 0;
        m.wasGround = true;
        m.awaitFallDamage = false;
        m.spoofFall = false;
        m.glideStart = 0L;
        m.setback = to.clone();
    }

    /** Full restart after a teleport, respawn or world change. */
    public static void reset(PlayerData.Movement m, Location to) {
        if (to == null) return;
        relax(m, to, 0.0);
        m.speedBuffer = 0.0;
        m.stepBuffer = 0.0;
        m.phaseBuffer = 0.0;
        m.noslowBuffer = 0.0;
        m.glideBuffer = 0.0;
        m.glideHoverWindows = 0;
        m.spoofTicks = 0;
        m.vehicleAirSince = 0L;
        if (m.timerBalance > 0.0) m.timerBalance = 0.0;
        m.hasLast = false;
    }

    private void setback(PlayerMoveEvent e, PlayerData.Movement m, Location from, Location to, Location target, long now) {
        Settings s = plugin.settings();
        Location dest = target == null ? from : target;
        if (dest.getWorld() != to.getWorld()
                || dest.distanceSquared(to) > s.maxSetbackDistance * s.maxSetbackDistance) {
            dest = from;
        }
        dest = dest.clone();
        dest.setYaw(to.getYaw());
        dest.setPitch(to.getPitch());
        m.selfTeleport = now;
        m.spdCount = 0;
        e.setTo(dest);
    }
}
