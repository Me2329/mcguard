package com.mcserver.mcguard.network;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.platform.TaskHandle;
import com.mcserver.mcguard.util.Durations;
import com.mcserver.mcguard.util.IpRange;
import com.mcserver.mcguard.util.RateCounter;
import com.mcserver.mcguard.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Live attack detection.
 *
 * A Bukkit plugin cannot see raw TCP/UDP traffic, so McGuard watches every
 * signal that IS visible from inside the server and correlates them once per
 * second while an attack is happening:
 * <ul>
 *   <li>bot/join floods: login rate, per-IP login rate, repeated bot name "shapes"</li>
 *   <li>server-list ping floods: status pings per second and per IP</li>
 *   <li>network saturation (volumetric DDoS): every connected player's ping rising
 *       together while the server itself still ticks at full speed</li>
 *   <li>in-game packet floods reported by the flood guard</li>
 * </ul>
 * During an attack, "attack mode" only lets known players in, offending IPs
 * are firewalled temporarily, staff get live updates every 10 s and the
 * incident is written to attacks.yml.
 */
public final class AttackMonitor {

    public enum State { CALM, SUSPECTED, ATTACK }

    public enum Kind {
        JOIN_FLOOD("bot/join flood"),
        PING_FLOOD("server-list ping flood"),
        NETWORK("network saturation (possible DDoS)"),
        PACKET_FLOOD("in-game packet flood"),
        MANUAL("manual");

        public final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    public static final class Decision {
        public static final Decision ALLOW = new Decision(true, null, null);
        public final boolean allowed;
        public final String message;
        public final String reason;

        Decision(boolean allowed, String message, String reason) {
            this.allowed = allowed;
            this.message = message;
            this.reason = reason;
        }

        static Decision deny(String message, String reason) {
            return new Decision(false, message, reason);
        }
    }

    public static final class Incident {
        public final long start;
        public volatile long end;
        public final Set<Kind> kinds = ConcurrentHashMap.newKeySet();
        public volatile int peakJoins;
        public volatile int peakPings;
        public volatile int peakAvgPing;
        public final AtomicLong refused = new AtomicLong();
        public final AtomicLong joins = new AtomicLong();
        public final AtomicLong pings = new AtomicLong();
        public final Set<String> ips = ConcurrentHashMap.newKeySet();
        public volatile int uniqueIps;
        public volatile String trigger = "";

        Incident(long start) {
            this.start = start;
        }

        public String kindsText() {
            List<String> l = new ArrayList<>();
            for (Kind k : kinds) l.add(k.label);
            return l.isEmpty() ? "unknown" : String.join(", ", l);
        }

        public long duration() {
            return (end == 0 ? System.currentTimeMillis() : end) - start;
        }
    }

    private final McGuardPlugin plugin;
    private final RateCounter joins1 = new RateCounter(1000L, 10);
    private final RateCounter joins10 = new RateCounter(10_000L, 10);
    private final RateCounter pings1 = new RateCounter(1000L, 10);
    private final RateCounter refused10 = new RateCounter(10_000L, 10);
    private final Map<String, RateCounter> ipJoins = new ConcurrentHashMap<>();
    private final Map<String, RateCounter> ipPings = new ConcurrentHashMap<>();
    private final Map<String, RateCounter> shapes = new ConcurrentHashMap<>();
    private final Set<String> blockedShapes = ConcurrentHashMap.newKeySet();
    private final AtomicInteger packetFloods = new AtomicInteger();
    private final ConcurrentLinkedDeque<Incident> history = new ConcurrentLinkedDeque<>();
    private final File file;
    private volatile State state = State.CALM;
    private volatile Incident current;
    private volatile long lastTrigger;
    private volatile long lastLive;
    private volatile long lastSuspectAlert;
    private volatile double pingBaseline = -1.0;
    private volatile double avgPing;
    private volatile int lastJoinRate;
    private volatile int lastPingRate;
    private volatile boolean networkSpike;
    private long lastCleanup;
    private TaskHandle task = TaskHandle.NONE;

    public AttackMonitor(McGuardPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "attacks.yml");
    }

    public void start() {
        load();
        task.cancel();
        task = plugin.scheduler().globalTimer(this::tick, 20L, 20L);
    }

    public void stop() {
        task.cancel();
        if (current != null) {
            current.end = System.currentTimeMillis();
            history.addFirst(current);
            current = null;
        }
        saveNow();
    }

    // ------------------------------------------------------------------ inputs

    public boolean attackActive() {
        String mode = plugin.settings().attackMode;
        if (mode.equals("on")) return true;
        if (mode.equals("off")) return false;
        return state == State.ATTACK;
    }

    /** Called from AsyncPlayerPreLoginEvent (async thread). */
    public Decision onPreLogin(InetAddress address, String ip, String name, UUID uuid, boolean known, boolean verified, int trust) {
        Settings s = plugin.settings();
        long now = System.currentTimeMillis();
        joins1.add(now);
        joins10.add(now);
        Incident inc = current;
        if (inc != null) {
            inc.joins.incrementAndGet();
            if (inc.ips.size() < 100_000) inc.ips.add(ip);
        }
        boolean trusted = known || verified;
        // Behind a proxy without IP forwarding every player arrives from loopback:
        // per-address limits would treat the whole server as one person.
        boolean shared = isShared(address);
        long perIp = shared ? 0L : ipJoins.computeIfAbsent(ip, k -> new RateCounter(10_000L, 10)).add(now);
        if (perIp > s.perIpJoins && !trusted) {
            IpRange range = IpRange.parse(ip);
            if (range != null && plugin.firewall().match(address) == null) {
                plugin.firewall().add(range, s.perIpBlockMs, "join flood (" + perIp + " logins in 10s)", "McGuard");
                plugin.logger().attack("firewalled " + ip + " for " + Durations.format(s.perIpBlockMs) + " (" + perIp + " logins/10s)");
            }
            return refuse(inc, "&cToo many connection attempts from your address.\n&7Try again later.", "per-ip join rate");
        }
        String shape = shape(name);
        if (!trusted) {
            if (attackActive() && blockedShapes.contains(shape)) {
                return refuse(inc, Text.color(s.attackMessage), "bot name pattern " + shape);
            }
            long sameShape = shapes.computeIfAbsent(shape, k -> new RateCounter(10_000L, 10)).add(now);
            if (sameShape >= 8 && shape.length() >= 5) blockedShapes.add(shape);
            for (java.util.regex.Pattern p : s.botNamePatterns) {
                if (p.matcher(name).matches()) return refuse(inc, Text.color(s.attackMessage), "bot name pattern (config)");
            }
        }
        if (attackActive()) {
            if (!trusted || !s.allowKnownDuringAttack) {
                return refuse(inc, Text.color(s.attackMessage), "attack mode: unknown player");
            }
            if (!verified && trust < s.minTrustDuringAttack) {
                return refuse(inc, Text.color(s.attackMessage), "attack mode: trust " + trust);
            }
        }
        if (s.lockdown && !trusted) {
            return refuse(inc, Text.color(s.lockdownMessage), "lockdown");
        }
        if (s.maxAccountsPerIp > 0 && !verified && !shared) {
            int same = 0;
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getUniqueId().equals(uuid)) continue;
                if (p.getAddress() != null && p.getAddress().getAddress() != null
                        && ip.equals(p.getAddress().getAddress().getHostAddress())) {
                    same++;
                }
            }
            if (same >= s.maxAccountsPerIp) {
                return refuse(inc, "&cToo many accounts are online from your connection (" + same + ").", "accounts per IP");
            }
        }
        return Decision.ALLOW;
    }

    /** Loopback / wildcard addresses are a proxy or the host itself, never one player. */
    static boolean isShared(InetAddress address) {
        return address != null && (address.isLoopbackAddress() || address.isAnyLocalAddress());
    }

    private Decision refuse(Incident inc, String message, String reason) {
        refused10.add(System.currentTimeMillis());
        if (inc != null) inc.refused.incrementAndGet();
        return Decision.deny(message, reason);
    }

    /** Server-list ping. @return true when this address is flooding pings (cancel if the server allows). */
    public boolean onPing(InetAddress address) {
        long now = System.currentTimeMillis();
        pings1.add(now);
        Incident inc = current;
        if (inc != null) inc.pings.incrementAndGet();
        if (address == null) return false;
        String ip = address.getHostAddress();
        return ipPings.computeIfAbsent(ip, k -> new RateCounter(1000L, 10)).add(now) > 20;
    }

    public boolean isPingFlooding(InetAddress address) {
        if (address == null) return false;
        RateCounter c = ipPings.get(address.getHostAddress());
        return c != null && c.count(System.currentTimeMillis()) > 20;
    }

    public void onPacketFlood() {
        packetFloods.incrementAndGet();
    }

    // ------------------------------------------------------------------ evaluation

    private void tick() {
        Settings s = plugin.settings();
        long now = System.currentTimeMillis();
        int joinRate = (int) joins1.count(now);
        double joinRate10 = joins10.count(now) / 10.0;
        int pingRate = (int) pings1.count(now);
        int floods = packetFloods.getAndSet(0);
        lastJoinRate = joinRate;
        lastPingRate = pingRate;

        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        int n = 0;
        long sum = 0;
        List<Integer> pings = new ArrayList<>();
        for (Player p : online) {
            int ping;
            try {
                ping = p.getPing();
            } catch (Throwable t) {
                continue;
            }
            if (ping <= 0 || ping > 60_000) continue;
            pings.add(ping);
            sum += ping;
            n++;
        }
        double avg = n == 0 ? 0.0 : sum / (double) n;
        avgPing = avg;
        double tps = plugin.ticks().tps();
        boolean spike = false;
        if (s.pingSpikeEnabled && n >= s.pingSpikeMinPlayers && pingBaseline > 0) {
            int affected = 0;
            for (int ping : pings) {
                if (ping >= pingBaseline + s.pingSpikeMinIncrease) affected++;
            }
            spike = avg >= pingBaseline * s.pingSpikeMultiplier
                    && avg - pingBaseline >= s.pingSpikeMinIncrease
                    && affected >= Math.max(s.pingSpikeMinPlayers, (int) Math.ceil(n * 0.6))
                    && tps >= 18.0;
        }
        networkSpike = spike;
        if (!spike && n > 0) {
            pingBaseline = pingBaseline < 0 ? avg : pingBaseline * 0.97 + avg * 0.03;
        }

        EnumSet<Kind> kinds = EnumSet.noneOf(Kind.class);
        if (joinRate >= s.joinThreshold || joinRate10 >= s.joinThreshold * 0.6) kinds.add(Kind.JOIN_FLOOD);
        if (pingRate >= s.pingFloodThreshold) kinds.add(Kind.PING_FLOOD);
        if (spike) kinds.add(Kind.NETWORK);
        if (floods >= 3) kinds.add(Kind.PACKET_FLOOD);

        boolean auto = s.attackMode.equals("auto");
        if (!kinds.isEmpty()) {
            lastTrigger = now;
            if (state != State.ATTACK) {
                if (auto || s.attackMode.equals("on")) enter(kinds, describe(joinRate, pingRate, avg, floods));
            } else if (current != null) {
                current.kinds.addAll(kinds);
            }
        } else if (state == State.ATTACK && !s.attackMode.equals("on") && now - lastTrigger >= s.calmSeconds * 1000L) {
            exit();
        } else if (state != State.ATTACK) {
            boolean half = joinRate >= s.joinThreshold / 2.0 || pingRate >= s.pingFloodThreshold / 2.0;
            if (half && state == State.CALM) {
                state = State.SUSPECTED;
                if (now - lastSuspectAlert > 60_000L) {
                    lastSuspectAlert = now;
                    plugin.alerts().attack("&eTraffic rising: " + describe(joinRate, pingRate, avg, floods)
                            + " &7- watching for an attack.");
                }
            } else if (!half && state == State.SUSPECTED) {
                state = State.CALM;
            }
        }
        if (s.attackMode.equals("on") && state != State.ATTACK) enter(EnumSet.of(Kind.MANUAL), "attack mode forced on");

        Incident inc = current;
        if (inc != null) {
            inc.peakJoins = Math.max(inc.peakJoins, joinRate);
            inc.peakPings = Math.max(inc.peakPings, pingRate);
            inc.peakAvgPing = Math.max(inc.peakAvgPing, (int) avg);
            inc.uniqueIps = inc.ips.size();
            if (now - lastLive >= 10_000L) {
                lastLive = now;
                plugin.alerts().attack("&cLIVE &7" + Durations.format(inc.duration()) + " &8| &f" + inc.kindsText()
                        + " &8| &7" + describe(joinRate, pingRate, avg, floods)
                        + " &8| &7refused &f" + inc.refused.get() + " &8| &7IPs &f" + inc.uniqueIps
                        + " &8| &7firewall &f" + plugin.firewall().list().size() + " &8| &7TPS &f" + Text.f1(tps));
            }
        }
        if (now - lastCleanup > 30_000L) {
            lastCleanup = now;
            ipJoins.entrySet().removeIf(e -> e.getValue().count(now) == 0);
            ipPings.entrySet().removeIf(e -> e.getValue().count(now) == 0);
            shapes.entrySet().removeIf(e -> e.getValue().count(now) == 0);
            plugin.firewall().prune();
        }
    }

    private String describe(int joins, int pings, double avg, int floods) {
        String base = joins + " joins/s, " + pings + " pings/s, avg ping " + Math.round(avg) + "ms";
        if (pingBaseline > 0) base += " (baseline " + Math.round(pingBaseline) + "ms)";
        if (floods > 0) base += ", " + floods + " flooding players";
        return base;
    }

    private synchronized void enter(Set<Kind> kinds, String why) {
        if (state == State.ATTACK) return;
        state = State.ATTACK;
        Incident inc = new Incident(System.currentTimeMillis());
        inc.kinds.addAll(kinds);
        inc.trigger = why;
        current = inc;
        lastLive = System.currentTimeMillis();
        lastTrigger = lastLive;
        String msg = "&c&lATTACK DETECTED &8- &f" + inc.kindsText() + " &8(" + why + ")&7. Attack mode is ON: only known players can join.";
        plugin.alerts().attack(msg);
        plugin.logger().attack("START " + inc.kindsText() + " | " + why);
    }

    private synchronized void exit() {
        Incident inc = current;
        state = State.CALM;
        current = null;
        blockedShapes.clear();
        if (inc == null) return;
        inc.end = System.currentTimeMillis();
        inc.uniqueIps = inc.ips.size();
        history.addFirst(inc);
        while (history.size() > 50) history.pollLast();
        String summary = "Attack over after " + Durations.format(inc.duration()) + ": " + inc.kindsText()
                + " | peak " + inc.peakJoins + " joins/s, " + inc.peakPings + " pings/s, avg ping " + inc.peakAvgPing
                + "ms | refused " + inc.refused.get() + " | " + inc.uniqueIps + " IPs";
        plugin.alerts().attack("&a" + summary);
        plugin.logger().attack("END " + summary);
        save();
    }

    /** Staff toggle (also persisted as network.attack-mode). */
    public void forceEnd() {
        if (state == State.ATTACK) exit();
    }

    /** Dev/test: injects a synthetic login burst that the next tick evaluates. */
    public void simulate(int joinsPerSecond) {
        long now = System.currentTimeMillis();
        joins1.add(now, joinsPerSecond);
        joins10.add(now, joinsPerSecond);
    }

    // ------------------------------------------------------------------ persistence

    private void load() {
        history.clear();
        if (!file.isFile()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (Map<?, ?> m : y.getMapList("incidents")) {
            try {
                Incident i = new Incident(((Number) m.get("start")).longValue());
                i.end = ((Number) m.get("end")).longValue();
                Object kinds = m.get("kinds");
                if (kinds instanceof List) {
                    for (Object k : (List<?>) kinds) {
                        try {
                            i.kinds.add(Kind.valueOf(String.valueOf(k).toUpperCase(Locale.ROOT)));
                        } catch (IllegalArgumentException ignored) {
                            // unknown kind from a newer version
                        }
                    }
                }
                i.peakJoins = ((Number) m.get("peak-joins")).intValue();
                i.peakPings = ((Number) m.get("peak-pings")).intValue();
                i.peakAvgPing = ((Number) m.get("peak-avg-ping")).intValue();
                i.refused.set(((Number) m.get("refused")).longValue());
                i.uniqueIps = ((Number) m.get("unique-ips")).intValue();
                Object trig = m.get("trigger");
                i.trigger = trig == null ? "" : String.valueOf(trig);
                history.addLast(i);
            } catch (RuntimeException ignored) {
                // skip corrupt entry
            }
        }
    }

    private YamlConfiguration toYaml() {
        YamlConfiguration y = new YamlConfiguration();
        List<Map<String, Object>> list = new ArrayList<>();
        for (Incident i : history) {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("start", i.start);
            m.put("end", i.end);
            List<String> kinds = new ArrayList<>();
            for (Kind k : i.kinds) kinds.add(k.name());
            m.put("kinds", kinds);
            m.put("peak-joins", i.peakJoins);
            m.put("peak-pings", i.peakPings);
            m.put("peak-avg-ping", i.peakAvgPing);
            m.put("refused", i.refused.get());
            m.put("unique-ips", i.uniqueIps);
            m.put("trigger", i.trigger);
            list.add(m);
        }
        y.set("incidents", list);
        return y;
    }

    private void save() {
        String data = toYaml().saveToString();
        plugin.io(() -> write(data));
    }

    private void saveNow() {
        write(toYaml().saveToString());
    }

    private void write(String data) {
        try {
            Files.write(file.toPath(), data.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save attacks.yml: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ status

    public State state() {
        return state;
    }

    public Incident current() {
        return current;
    }

    public List<Incident> history() {
        return new ArrayList<>(history);
    }

    public int joinRate() {
        return lastJoinRate;
    }

    public int pingRate() {
        return lastPingRate;
    }

    public double avgPing() {
        return avgPing;
    }

    public double pingBaseline() {
        return pingBaseline;
    }

    public boolean networkSpike() {
        return networkSpike;
    }

    public long refusedRecently() {
        return refused10.count(System.currentTimeMillis());
    }

    public Set<String> blockedShapes() {
        return blockedShapes;
    }

    /** Name "shape": letters -> a, digits -> 0, others -> _ (e.g. "Steve123" -> "aaaaa000"). */
    public static String shape(String name) {
        StringBuilder b = new StringBuilder(name.length());
        for (char c : name.toCharArray()) {
            if (Character.isLetter(c)) b.append(Character.isUpperCase(c) ? 'A' : 'a');
            else if (Character.isDigit(c)) b.append('0');
            else b.append('_');
        }
        return b.toString();
    }
}
