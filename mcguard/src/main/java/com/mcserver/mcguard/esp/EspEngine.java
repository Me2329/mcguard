package com.mcserver.mcguard.esp;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.config.CheckConfig;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.util.Keys;
import com.mcserver.mcguard.util.Physics;
import com.mcserver.mcguard.util.Raytrace;
import com.mcserver.mcguard.util.Text;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Live ESP / wallhack detection.
 *
 * Every two ticks each player's crosshair is compared with the players
 * around them, using where the observer's client actually showed each target
 * (the target's position history, delayed by the observer's ping). A target
 * counts as hidden only when no part of its hitbox can be seen through
 * occluding blocks.
 *
 * Two behaviours give ESP away:
 * <ul>
 *   <li><b>tracking</b>: keeping the crosshair within a few degrees of a
 *       moving target for a second and a half while it is hidden, including
 *       through changes of direction nobody could predict;</li>
 *   <li><b>pre-aim</b>: having followed a hidden target the whole time and
 *       being exactly on it the moment it comes out from behind a wall.</li>
 * </ul>
 * Vanilla draws name tags through walls, which is a legitimate way to follow
 * someone, so by default only targets whose name tag is hidden (sneaking,
 * invisible, or a scoreboard team that hides tags) are analysed.
 */
public final class EspEngine {

    private static final long PAIR_TTL_MS = 10_000L;

    private final McGuardPlugin plugin;

    public EspEngine(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    /** Signed yaw difference in (-180, 180]. */
    private static double wrap(double d) {
        d %= 360.0;
        if (d <= -180.0) d += 360.0;
        if (d > 180.0) d -= 360.0;
        return d;
    }

    /** Could the viewer's client draw the target's name tag through walls? */
    public static boolean nameHidden(Player viewer, Player target) {
        try {
            if (target.isSneaking()) return true;
            if (Keys.INVISIBILITY != null && target.hasPotionEffect(Keys.INVISIBILITY)) return true;
            Scoreboard sb = viewer.getScoreboard();
            Team team = sb.getEntryTeam(target.getName());
            if (team == null) return false;
            String status = team.getOption(Team.Option.NAME_TAG_VISIBILITY).name();
            switch (status) {
                case "NEVER":
                    return true;
                case "FOR_OTHER_TEAMS":
                    return !team.hasEntry(viewer.getName());
                case "FOR_OWN_TEAM":
                    return team.hasEntry(viewer.getName());
                default:
                    return false;
            }
        } catch (Throwable t) {
            return false;
        }
    }

    /** The target's feet where the observer's client was drawing it at {@code at}. */
    private static Vector lagged(Player t, PlayerData td, long at) {
        Location cur = t.getLocation();
        if (td == null) return cur.toVector();
        PlayerData.Movement m = td.move;
        int len = m.histX.length;
        int count = Math.min(m.histCount, len);
        if (count == 0) return cur.toVector();
        for (int i = 1; i <= count; i++) {
            int idx = (m.histIdx - i + len) % len;
            if (m.histT[idx] <= at) return new Vector(m.histX[idx], m.histY[idx], m.histZ[idx]);
        }
        int oldest = (m.histIdx - count + len) % len;
        return new Vector(m.histX[oldest], m.histY[oldest], m.histZ[oldest]);
    }

    private static void startHidden(PlayerData.Pair pr, long now) {
        pr.hidden = true;
        pr.hiddenSince = now;
        pr.hiddenTravel = 0.0;
        pr.hiddenCount = 0;
        pr.hiddenAimCount = 0;
        pr.trackScore = 0;
        pr.trackWindowStart = now;
        pr.dirChanges = 0;
        pr.errorSum = 0.0;
        pr.lastDYaw = Double.NaN;
        pr.lastDPitch = Double.NaN;
    }

    // ================================================================== sampling

    /** Per-player timer, every two ticks, on the observer's thread. */
    public void tick(Player p, PlayerData d, long now) {
        PlayerData.Esp e = d.esp;
        Settings s = plugin.settings();
        CheckConfig cc = s.check(CheckType.ESP);
        if (!cc.enabled || !s.enabled) return;
        if (e.buffer > 0.0) e.buffer = Math.max(0.0, e.buffer - cc.num("decay", 0.004));
        if (d.bedrock || p.getGameMode() == GameMode.SPECTATOR || p.isDead()) return;
        if (!plugin.violations().active(p, d, CheckType.ESP)) return;

        World w = p.getWorld();
        Location eyeLoc = p.getEyeLocation();
        Vector eye = eyeLoc.toVector();
        Vector look = eyeLoc.getDirection();
        double range = cc.num("range", 48.0);
        double fov = cc.num("fov", 30.0);
        double maxErr = cc.num("max-error", 5.0);
        double minMove = cc.num("min-target-move", 0.8);
        int trackSamples = Math.max(3, cc.integer("track-samples", 15));
        long minHidden = cc.millis("min-hidden-ms", 750L);
        long window = cc.millis("window-ms", 4000L);
        int needTurns = Math.max(0, cc.integer("min-direction-changes", 1));
        boolean needHiddenTag = cc.flag("require-hidden-nametag", true);
        int maxTargets = Math.max(1, cc.integer("max-targets", 4));
        long at = now - Math.min(1000L, d.ping()) - cc.millis("extra-delay-ms", 100L);

        List<Player> players;
        try {
            players = w.getPlayers();
        } catch (Throwable t) {
            return;
        }
        int traced = 0;
        for (Player t : players) {
            if (t == p || t.getGameMode() == GameMode.SPECTATOR || t.isDead()) continue;
            if (!plugin.scheduler().isOwned(t)) continue;
            Location tl = t.getLocation();
            double hx = tl.getX() - eye.getX();
            double hz = tl.getZ() - eye.getZ();
            if (hx * hx + hz * hz > range * range) continue;
            UUID id = t.getUniqueId();
            PlayerData.Pair pr = e.pairs.get(id);
            boolean glowing;
            try {
                glowing = t.isGlowing() || (Keys.GLOWING != null && t.hasPotionEffect(Keys.GLOWING));
            } catch (Throwable ex) {
                glowing = false;
            }
            if (glowing || (needHiddenTag && !nameHidden(p, t))) {
                if (pr != null) pr.hidden = false;
                continue;
            }

            Vector feet = lagged(t, plugin.players().get(id), at);
            BoundingBox box = Physics.box(feet.getX(), feet.getY(), feet.getZ(), t.getWidth(), t.getHeight());
            Vector center = box.getCenter();
            Vector to = center.clone().subtract(eye);
            double dist = to.length();
            if (dist < 3.0 || dist > range) continue;
            double err = Raytrace.angle(eye, look, center);
            double tYaw = Math.toDegrees(Math.atan2(-to.getX(), to.getZ()));
            double tPitch = -Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, to.getY() / dist))));
            if (pr == null) {
                pr = new PlayerData.Pair();
                e.pairs.put(id, pr);
            }
            double dYaw = Double.isNaN(pr.lastTargetYaw) ? Double.NaN : wrap(tYaw - pr.lastTargetYaw);
            double dPitch = Double.isNaN(pr.lastTargetPitch) ? Double.NaN : tPitch - pr.lastTargetPitch;
            pr.lastTargetYaw = tYaw;
            pr.lastTargetPitch = tPitch;
            pr.lastSeen = now;
            double moved = Double.isNaN(dYaw) ? 0.0 : Math.hypot(dYaw, dPitch);

            if (err > fov || traced >= maxTargets) {
                pr.hidden = false;
                continue;
            }
            traced++;
            boolean hidden = !Raytrace.canSee(w, eye, box);
            if (hidden) {
                if (!pr.hidden) {
                    startHidden(pr, now);
                    continue;
                }
                e.samples++;
                pr.hiddenCount++;
                if (moved < 30.0) pr.hiddenTravel += moved;
                boolean onTarget = err <= maxErr;
                if (onTarget) {
                    pr.hiddenAimCount++;
                    e.hiddenAimSamples++;
                }
                if (!Double.isNaN(dYaw) && moved >= minMove && moved < 30.0) {
                    if (!Double.isNaN(pr.lastDYaw)) {
                        double n1 = Math.hypot(dYaw, dPitch);
                        double n2 = Math.hypot(pr.lastDYaw, pr.lastDPitch);
                        if (n1 > 0.0 && n2 > 0.0 && (dYaw * pr.lastDYaw + dPitch * pr.lastDPitch) / (n1 * n2) < 0.7071) {
                            pr.dirChanges++;
                        }
                    }
                    pr.lastDYaw = dYaw;
                    pr.lastDPitch = dPitch;
                }
                if (now - pr.hiddenSince < minHidden) continue;
                if (now - pr.trackWindowStart > window) {
                    pr.trackWindowStart = now;
                    pr.trackScore = 0;
                    pr.dirChanges = 0;
                    pr.errorSum = 0.0;
                }
                if (onTarget && moved >= minMove && moved < 30.0) {
                    pr.trackScore++;
                    pr.errorSum += err;
                    if (pr.trackScore >= trackSamples && pr.dirChanges >= needTurns) {
                        e.trackHits++;
                        e.buffer += 1.0;
                        e.lastScore = now;
                        e.lastDetail = "followed " + t.getName() + " through walls for " + pr.trackScore
                                + " samples (avg error " + Text.f1(pr.errorSum / pr.trackScore) + " deg, "
                                + pr.dirChanges + " direction changes)";
                        pr.trackWindowStart = now;
                        pr.trackScore = 0;
                        pr.dirChanges = 0;
                        pr.errorSum = 0.0;
                    }
                }
            } else {
                if (pr.hidden) {
                    long hiddenFor = now - pr.hiddenSince;
                    if (hiddenFor >= cc.millis("pre-aim-min-hidden-ms", 1000L)
                            && pr.hiddenTravel >= cc.num("pre-aim-min-travel", 8.0)
                            && err <= cc.num("pre-aim-error", 3.0)
                            && pr.hiddenCount > 0
                            && (double) pr.hiddenAimCount / pr.hiddenCount >= cc.num("pre-aim-share", 0.6)) {
                        e.preAims++;
                        e.buffer += cc.num("pre-aim-points", 0.35);
                        e.lastScore = now;
                        e.lastDetail = "aimed at " + t.getName() + " behind a wall for " + hiddenFor + " ms before they appeared";
                    }
                }
                pr.hidden = false;
            }
        }

        if (!e.pairs.isEmpty()) {
            Iterator<Map.Entry<UUID, PlayerData.Pair>> it = e.pairs.entrySet().iterator();
            while (it.hasNext()) {
                if (now - it.next().getValue().lastSeen > PAIR_TTL_MS) it.remove();
            }
        }

        double sens = s.sens(CheckType.ESP);
        double need = cc.num("buffer", 3.0) * sens;
        if (e.buffer >= need && now - e.lastFlag > cc.millis("cooldown-ms", 10_000L)) {
            e.lastFlag = now;
            double severity = Math.min(3.0, e.buffer / need);
            e.buffer = need * 0.4;
            plugin.violations().flag(p, d, CheckType.ESP, severity, e.lastDetail);
        }
    }

    /** Status line for /mcguard esp info. */
    public String summary(PlayerData d) {
        PlayerData.Esp e = d.esp;
        return "samples " + e.samples + ", on hidden targets " + e.hiddenAimSamples + ", tracked " + e.trackHits
                + ", pre-aims " + e.preAims + ", buffer " + Text.f2(e.buffer);
    }

    /** Forgets all pair state (world change, reset). */
    public void reset(PlayerData d) {
        d.esp.pairs.clear();
    }
}
