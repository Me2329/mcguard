package com.mcserver.mcguard.violation;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.CheckCategory;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.config.CheckConfig;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.FlagEntry;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.data.PlayerRecord;
import com.mcserver.mcguard.platform.TaskHandle;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * The single entry point every check reports through: decides whether a check
 * runs for a player (enabled, applies-to, exemptions, grace), turns detections
 * into VL, history, logs, alerts, webhooks and punishments, and tells the
 * caller whether to cancel / set back.
 */
public final class ViolationManager {

    /** One global entry for /mcguard logs. */
    public static final class GlobalFlag {
        public final String player;
        public final FlagEntry entry;

        GlobalFlag(String player, FlagEntry entry) {
            this.player = player;
            this.entry = entry;
        }
    }

    private static final int TARGET_OPS = 1;
    private static final int TARGET_STAFF = 1 << 1;
    private static final int TARGET_CREATIVE = 1 << 2;
    private static final int TARGET_SPECTATOR = 1 << 3;
    private static final int TARGET_ADVENTURE = 1 << 4;
    private static final int TARGET_SURVIVAL = 1 << 5;
    private static final int TARGET_FLIGHT = 1 << 6;
    private static final int TARGET_BEDROCK = 1 << 7;
    private static final int TARGET_BYPASS = 1 << 8;

    private final McGuardPlugin plugin;
    private final AtomicLongArray flagsByCheck = new AtomicLongArray(CheckType.values().length);
    private final AtomicLong totalFlags = new AtomicLong();
    private final AtomicLong cancels = new AtomicLong();
    private final ConcurrentLinkedDeque<GlobalFlag> recent = new ConcurrentLinkedDeque<>();
    private final AtomicInteger recentSize = new AtomicInteger();
    private final long started = System.currentTimeMillis();
    private TaskHandle decayTask = TaskHandle.NONE;

    public ViolationManager(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        decayTask.cancel();
        Settings s = plugin.settings();
        long period = s.decayInterval * 20L;
        decayTask = plugin.scheduler().globalTimer(this::decay, period, period);
    }

    public void stop() {
        decayTask.cancel();
    }

    private void decay() {
        Settings s = plugin.settings();
        long now = System.currentTimeMillis();
        double amount = s.decayPerSecond * s.decayInterval;
        long quiet = s.decayInterval * 1000L;
        for (PlayerData d : plugin.players().all()) d.decay(amount, now, quiet);
    }

    // ------------------------------------------------------------------ gating

    /**
     * Should check {@code t} run for this player right now? Cheap enough to call
     * on every event; checks call it before doing any real work.
     */
    public boolean active(Player p, PlayerData d, CheckType t) {
        Settings s = plugin.settings();
        if (!s.enabled) return false;
        CheckConfig c = s.check(t);
        if (!c.enabled) return false;
        long now = System.currentTimeMillis();
        if (d.isExempt(t, now)) return false;
        World w = p.getWorld();
        if (!s.disabledWorlds.isEmpty() && s.disabledWorlds.contains(w.getName().toLowerCase(Locale.ROOT))) return false;
        if (t.category == CheckCategory.MOVEMENT || t.category == CheckCategory.COMBAT) {
            if (now - d.joinTime < s.graceJoin) return false;
            if (s.lagComp && d.ping() > s.maxPing) return false;
        }
        return applies(p, d, t, s, c, now);
    }

    public boolean applies(Player p, PlayerData d, CheckType t) {
        Settings s = plugin.settings();
        return applies(p, d, t, s, s.check(t), System.currentTimeMillis());
    }

    private boolean applies(Player p, PlayerData d, CheckType t, Settings s, CheckConfig c, long now) {
        Boolean forced = s.appliesPlayers.get(d.name.toLowerCase(Locale.ROOT));
        if (forced != null) return forced;
        refreshTargets(p, d, now);
        int mask = d.targetMask;
        if ((d.bypassMask & (1L << t.ordinal())) != 0L) mask |= TARGET_BYPASS;
        for (int i = 0; i < Settings.TARGETS.size(); i++) {
            if ((mask & (1 << i)) == 0) continue;
            String target = Settings.TARGETS.get(i);
            Boolean local = c.appliesTo.get(target);
            boolean on = local != null ? local : s.appliesTo.getOrDefault(target, Settings.defaultApplies(target));
            if (!on) return false;
        }
        return true;
    }

    private void refreshTargets(Player p, PlayerData d, long now) {
        if (now - d.targetCacheAt < 1000L) return;
        int mask = 0;
        try {
            if (p.isOp()) mask |= TARGET_OPS;
            if (p.hasPermission("mcguard.staff")) mask |= TARGET_STAFF;
            GameMode gm = p.getGameMode();
            if (gm == GameMode.CREATIVE) mask |= TARGET_CREATIVE;
            else if (gm == GameMode.SPECTATOR) mask |= TARGET_SPECTATOR;
            else if (gm == GameMode.ADVENTURE) mask |= TARGET_ADVENTURE;
            else mask |= TARGET_SURVIVAL;
            if (p.getAllowFlight()) mask |= TARGET_FLIGHT;
            if (d.bedrock) mask |= TARGET_BEDROCK;
            long bypass = 0L;
            if (p.hasPermission("mcguard.bypass")) {
                bypass = -1L;
            } else {
                for (CheckType t : CheckType.values()) {
                    if (p.isPermissionSet("mcguard.bypass." + t.id) && p.hasPermission("mcguard.bypass." + t.id)) {
                        bypass |= 1L << t.ordinal();
                    }
                }
            }
            d.bypassMask = bypass;
        } catch (Throwable ignored) {
            // permission plugins can throw on a disconnecting player
        }
        d.targetMask = mask;
        d.targetCacheAt = now;
    }

    /** Forces applies-to to be recomputed (gamemode change, permission change, config change). */
    public void invalidate(PlayerData d) {
        d.targetCacheAt = 0L;
    }

    public void invalidateAll() {
        for (PlayerData d : plugin.players().all()) d.targetCacheAt = 0L;
    }

    /** Lag compensation: true when the player's ping is high enough to widen tolerances. */
    public boolean laggy(PlayerData d) {
        Settings s = plugin.settings();
        return s.lagComp && d.ping() > s.pingThreshold;
    }

    // ------------------------------------------------------------------ flagging

    /**
     * Records a detection.
     *
     * @param severity how far over the limit (1.0 = one normal violation)
     * @return true when the caller should cancel the action or set the player back
     */
    public boolean flag(Player p, PlayerData d, CheckType t, double severity, String detail) {
        Settings s = plugin.settings();
        CheckConfig c = s.check(t);
        long now = System.currentTimeMillis();
        double add = Math.max(0.05, Math.min(25.0, severity)) * c.weight;
        double vl = d.addVl(t, add, now);
        int ping = d.ping();
        double tps = plugin.ticks().tps();
        Location loc;
        try {
            loc = p.getLocation();
        } catch (Throwable e) {
            loc = null;
        }
        FlagEntry entry = new FlagEntry(now, t, vl, severity, detail,
                loc == null || loc.getWorld() == null ? "?" : loc.getWorld().getName(),
                loc == null ? 0 : loc.getX(), loc == null ? 0 : loc.getY(), loc == null ? 0 : loc.getZ(), ping, tps);
        d.addHistory(entry, s.historySize);
        flagsByCheck.incrementAndGet(t.ordinal());
        totalFlags.incrementAndGet();
        recent.addFirst(new GlobalFlag(d.name, entry));
        if (recentSize.incrementAndGet() > 1000) {
            recent.pollLast();
            recentSize.decrementAndGet();
        }
        PlayerRecord r = plugin.records().cached(d.uuid);
        if (r != null) r.addFlag(t.id);
        plugin.logger().flag(d.name, entry);
        if (s.logConsole) plugin.getLogger().info("[flag] " + d.name + " " + t.display + " vl=" + Math.round(vl) + " " + detail);
        plugin.alerts().flag(p, d, t, vl, entry);
        if (s.webhookEnabled && s.webhookFlags && vl >= s.webhookMinVl) {
            plugin.webhook().queue(":warning: **" + d.name + "** failed **" + t.display + "** (" + detail + ") VL "
                    + Math.round(vl) + " | ping " + ping + "ms");
        }
        plugin.punishments().evaluate(p, d, t, vl, c);
        boolean cancel = s.mode.cancels && c.cancel;
        if (cancel) cancels.incrementAndGet();
        return cancel;
    }

    // ------------------------------------------------------------------ stats

    public long flags(CheckType t) {
        return flagsByCheck.get(t.ordinal());
    }

    public long totalFlags() {
        return totalFlags.get();
    }

    public long cancels() {
        return cancels.get();
    }

    public long started() {
        return started;
    }

    public java.util.List<GlobalFlag> recent(int max, String player, CheckType check) {
        java.util.List<GlobalFlag> out = new java.util.ArrayList<>();
        for (GlobalFlag g : recent) {
            if (player != null && !g.player.equalsIgnoreCase(player)) continue;
            if (check != null && g.entry.check != check) continue;
            out.add(g);
            if (out.size() >= max) break;
        }
        return out;
    }

    public void clearRecent(String player) {
        if (player == null) {
            recent.clear();
            recentSize.set(0);
            return;
        }
        recent.removeIf(g -> g.player.equalsIgnoreCase(player));
        recentSize.set(recent.size());
    }
}
