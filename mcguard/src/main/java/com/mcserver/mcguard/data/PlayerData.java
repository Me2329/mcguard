package com.mcserver.mcguard.data;

import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.check.FloodType;
import com.mcserver.mcguard.util.RateCounter;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runtime state of one online player.
 *
 * Detection state is only mutated from the player's own thread (the main
 * thread, or the player's region on Folia). Violation levels can also be read
 * and changed by commands and async listeners, so they are synchronized.
 */
public final class PlayerData {

    private static final int CHECKS = CheckType.values().length;

    public final UUID uuid;
    public final String name;
    public final long joinTime = System.currentTimeMillis();
    public final boolean bedrock;
    public volatile Player player;
    public volatile String ip = "?";

    // ------------------------------------------------------------------ violations
    private final double[] vl = new double[CHECKS];
    private final long[] lastFlag = new long[CHECKS];
    private final int[] flags = new int[CHECKS];
    private final long[] lastAlert = new long[CHECKS];
    private final int[] suppressed = new int[CHECKS];
    public final ConcurrentLinkedDeque<FlagEntry> history = new ConcurrentLinkedDeque<>();
    public final AtomicInteger historyCount = new AtomicInteger();

    // ------------------------------------------------------------------ exemptions & staff state
    public volatile long exemptAllUntil;
    public final Map<CheckType, Long> exemptUntil = new ConcurrentHashMap<>();
    public volatile boolean frozen;
    public volatile String freezeReason = "";
    public volatile Location freezeAt;
    public volatile long mutedUntil;
    public volatile String muteReason = "";
    public volatile boolean verified;
    public volatile boolean monitorTarget;
    /** Cached applies-to targets (bitmask over Settings.TARGETS) and per-check bypass permissions. */
    public volatile long targetCacheAt;
    public volatile int targetMask;
    public volatile long bypassMask;
    public volatile long lastPunish;

    // ------------------------------------------------------------------ grace timestamps (ms)
    public volatile long lastTeleport;
    public volatile long lastWorldChange;
    public volatile long lastRespawn;
    public volatile long lastGamemodeChange;
    public volatile long lastVelocity;
    public volatile long lastDamage;
    public volatile long lastFallDamage;
    public volatile long lastExplosion;
    public volatile long lastRiptide;
    public volatile long lastBoost;
    public volatile long lastVehicle;
    public volatile long lastFlying;
    public volatile long lastMoveTime;
    public volatile long lastInput;

    public final Movement move = new Movement();
    public final Combat combat = new Combat();
    public final Mining mining = new Mining();
    public final Xray xray = new Xray();
    public final Esp esp = new Esp();
    public final Inv inv = new Inv();
    public final ClientProfile client = new ClientProfile();
    public final Flood flood = new Flood();
    public final Hacks hacks = new Hacks();

    public PlayerData(UUID uuid, String name, boolean bedrock) {
        this.uuid = uuid;
        this.name = name;
        this.bedrock = bedrock;
    }

    // ------------------------------------------------------------------ VL API

    public synchronized double addVl(CheckType t, double amount, long now) {
        int i = t.ordinal();
        vl[i] = Math.max(0.0, vl[i] + amount);
        lastFlag[i] = now;
        flags[i]++;
        return vl[i];
    }

    public synchronized double vl(CheckType t) {
        return vl[t.ordinal()];
    }

    public synchronized void setVl(CheckType t, double value) {
        vl[t.ordinal()] = Math.max(0.0, value);
    }

    public synchronized int flags(CheckType t) {
        return flags[t.ordinal()];
    }

    public synchronized long lastFlag(CheckType t) {
        return lastFlag[t.ordinal()];
    }

    public synchronized double totalVl() {
        double s = 0.0;
        for (double v : vl) s += v;
        return s;
    }

    public synchronized int totalFlags() {
        int s = 0;
        for (int f : flags) s += f;
        return s;
    }

    public synchronized void reset(CheckType t) {
        if (t == null) {
            java.util.Arrays.fill(vl, 0.0);
            java.util.Arrays.fill(flags, 0);
        } else {
            vl[t.ordinal()] = 0.0;
            flags[t.ordinal()] = 0;
        }
    }

    /** Removes {@code amount} VL from every check that has been quiet for {@code quietMs}. */
    public synchronized void decay(double amount, long now, long quietMs) {
        for (int i = 0; i < CHECKS; i++) {
            if (vl[i] > 0.0 && now - lastFlag[i] >= quietMs) vl[i] = Math.max(0.0, vl[i] - amount);
        }
    }

    /** Alert rate limiting: returns how many alerts were suppressed since the last one, or -1 to suppress. */
    public synchronized int alertGate(CheckType t, long now, long cooldown) {
        int i = t.ordinal();
        if (now - lastAlert[i] < cooldown) {
            suppressed[i]++;
            return -1;
        }
        lastAlert[i] = now;
        int s = suppressed[i];
        suppressed[i] = 0;
        return s;
    }

    public void addHistory(FlagEntry e, int max) {
        history.addFirst(e);
        if (historyCount.incrementAndGet() > max) {
            history.pollLast();
            historyCount.decrementAndGet();
        }
    }

    public boolean isExempt(CheckType t, long now) {
        if (exemptAllUntil > now) return true;
        Long until = exemptUntil.get(t);
        return until != null && until > now;
    }

    public int ping() {
        Player p = player;
        if (p == null) return 0;
        try {
            return Math.max(0, p.getPing());
        } catch (Throwable t) {
            return 0;
        }
    }

    // ------------------------------------------------------------------ state groups

    /** Movement tracking (player thread only). */
    public static final class Movement {
        public boolean hasLast;
        public double lastX;
        public double lastY;
        public double lastZ;
        public float lastYaw;
        public float lastPitch;
        public long lastEvent;
        public Location setback;
        public long lastGroundTime;
        public double groundY;
        public double peakY;
        public boolean wasGround;
        public boolean clientGround;
        public double fallStartY;
        public boolean falling;
        public long landTime;
        public double landFall;
        public boolean awaitFallDamage;
        public long airSince;

        // horizontal speed window (ring buffer of distance samples)
        public final double[] spdDist = new double[128];
        public final long[] spdTime = new long[128];
        public int spdIdx;
        public int spdCount;
        public double speedBuffer;
        public double lastSpeed;
        public double peakSpeed;

        // vertical / hover
        public double hoverRefY;
        public long hoverSince;
        public double flightBuffer;
        public double ascendBuffer;
        public int spiderMoves;
        public int jesusMoves;
        public int groundSpoof;
        public double stepBuffer;

        // timer
        public double timerBalance;
        public long timerLast;
        public double timerBuffer;

        // noslow
        public double noslowBuffer;

        // glide
        public long glideStart;
        public double glideRefY;
        public long glideRefTime;
        public double glideBuffer;

        // vehicle
        public long vehicleAirSince;
        public double vehicleRefY;
        public double vehicleBuffer;

        // phase
        public double phaseBuffer;

        // environment memory (ms timestamps)
        public long lastIce;
        public long lastSlime;
        public long lastHoney;
        public long lastClimb;
        public long lastLiquid;
        public long lastWeb;
        public long lastBubble;
        public long lastSoulSand;
        public long lastPowderSnow;
        public long lastBed;
        public long lastHeadBlocked;

        // position history for lag-compensated reach
        public final double[] histX = new double[48];
        public final double[] histY = new double[48];
        public final double[] histZ = new double[48];
        public final long[] histT = new long[48];
        public int histIdx;
        public int histCount;
        public int events;
        public double omniBuffer;
        public double sprintBuffer;

        // misc
        public long selfTeleport;
        public double velH;
        public double velY;
        public long lastGlide;
        public long lastWall;
        public long lastLevitation;
        public double windowSpeed;
        public long useSince;
        public int glideClimbWindows;
        public int glideHoverWindows;

        // vertical model: events since leaving support, apex tracking, launch velocity
        public int airEvents;
        public double apexY;
        public int apexEvents;
        public double takeoffV0 = 0.42;
        public double bounceAllowance;
        public long bounceUntil;
        public double glideRefSpeed;
        public final boolean[] spdAir = new boolean[128];
        public final RateCounter moveRate = new RateCounter(5000L, 10);
        public int spoofTicks;
        public long lastMovedEvent;
        public double peakAttr = 0.1;
        public long peakAttrTime;
        public boolean spoofFall;
        public int riseEvents;
        /** Last move event whose position had no support below (a real airborne state). */
        public long lastAirTime;
        /** Last move event checked with full physics (not excused by flight, vehicles or grace). */
        public long lastPhysicsTime;
        /** Since when the player has been sprinting with too little food to sprint. */
        public long lowFoodSince;
    }

    /** Combat tracking. */
    public static final class Combat {
        public final long[] swings = new long[96];
        public int swingIdx;
        public int swingCount;
        public long lastSwing;
        public long lastDig;
        public long lastAttack;
        public UUID lastTarget;
        public final long[] hitTimes = new long[16];
        public final UUID[] hitTargets = new UUID[16];
        public final float[] hitYaws = new float[16];
        public int hitIdx;
        public double reachBuffer;
        public double auraBuffer;
        public int auraHits;
        public int auraMisses;
        public double wallBuffer;
        public double multiBuffer;
        public final float[] yawDeltas = new float[80];
        public final float[] pitchDeltas = new float[80];
        public int aimIdx;
        public int aimCount;
        public double aimBuffer;
        public long lastSnap;
        public float lastSnapSize;
        public double kbX;
        public double kbY;
        public double kbZ;
        public long kbTime;
        public double kbStartX;
        public double kbStartY;
        public double kbStartZ;
        public double kbMaxProj;
        public double kbMaxRise;
        public boolean kbPending;
        public boolean kbOnGround;
        public double velocityBuffer;
        public double cpsBuffer;
        public double peakCps;
        public double lastReach;
        public double peakReach;
        public int hits;
        public double critBuffer;
        public long useStart;
        public Material useMaterial;
        public double fastUseBuffer;

        // swing bookkeeping: arm swings that belong to mining, placing or dropping are not clicks
        public volatile boolean pendingSwing;
        public volatile long pendingSwingAt;
        public double noSwingBuffer;
        public boolean digging;
        public long digStartTime;
        public long lastPlace;
        public long lastDrop;
        public long lastInteract;
        public int clickSamples;
        // aim analysis
        public int aimWindowSamples;
        public int gcdFails;
        public int repeats;
        public float lastPitchDelta;
        public float lastYawDelta;
        public double gcdBuffer;
        public double repeatBuffer;
        public int gcdSamples;
        public int fastYawSamples;
        // rapid item use
        public final RateCounter throwables = new RateCounter(1000L, 10);
        public final RateCounter bowShots = new RateCounter(1000L, 10);
        public double blockHitBuffer;
        // knockback tracking: moved events and any client activity since the velocity was sent
        public int kbEvents;
        public int kbAlive;
        public long lastMulti;
        public double consistencyBuffer;
        public long lastWallHit;
    }

    /** Block break/place tracking. */
    public static final class Mining {
        public long digStart;
        public long digKey = Long.MIN_VALUE;
        public final RateCounter breaks = new RateCounter(1000L, 10);
        public final RateCounter instantBreaks = new RateCounter(1000L, 10);
        public final RateCounter places = new RateCounter(1000L, 10);
        public double fastBreakBuffer;
        public double nukerBuffer;
        public double placeBuffer;
        public double scaffoldBuffer;
        public double ghostBuffer;
        public long lastBreak;
        public int totalBroken;
        public int totalPlaced;
        /** Fastest legitimate progress per tick seen while digging the current block. */
        public double digSpeed;
        public double behindBuffer;
        public double reachBuffer;
        public double faceBuffer;
        public double lookBuffer;
        public long lastPlace;
    }

    /** X-ray statistics and active bait blocks. */
    public static final class Xray {
        /** Rolling window of mined "relevant" blocks: stone-like and ores. */
        public final ArrayDeque<Material> window = new ArrayDeque<>();
        public final EnumMap<Material, Integer> windowOres = new EnumMap<>(Material.class);
        public int windowStone;
        public final EnumMap<Material, Integer> sessionOres = new EnumMap<>(Material.class);
        public int sessionStone;
        public final long[] pathKeys = new long[24];
        public final long[] pathTimes = new long[24];
        public int pathIdx;
        public int pathCount;
        public int hiddenOres;
        public int straightToHidden;
        public double buffer;
        public final ConcurrentLinkedDeque<String> oreLog = new ConcurrentLinkedDeque<>();
        public final AtomicInteger oreLogSize = new AtomicInteger();
        public final Map<Long, Bait> baits = new ConcurrentHashMap<>();
        public long lastBaitRound;
        public int baitsPlaced;
        public int baitReaches;
        public int baitStrong;
        public double baitBuffer;
        public long lastBaitHit;
        /** Running count of relevant (stone/ore) breaks; window entries are numbered with it. */
        public long relevantTotal;
        /** Sequence numbers of hidden-vein discoveries and of beeline approaches inside the window. */
        public final ArrayDeque<Long> hiddenSeq = new ArrayDeque<>();
        public final ArrayDeque<Long> beelineSeq = new ArrayDeque<>();
        public final ArrayDeque<Long> hiddenOreSeq = new ArrayDeque<>();
        /** Recently mined valuable ores, to tell a new vein from the rest of one already found. */
        public final long[] veinKeys = new long[16];
        public final Material[] veinTypes = new Material[16];
        public final boolean[] veinHidden = new boolean[16];
        public int veinIdx;
        public long lastXrayFlag;
    }

    /** A client-side fake block. */
    public static final class Bait {
        public final long key;
        public final String world;
        public final Material shown;
        public final long placedAt;
        public final long expiresAt;
        public boolean seenTurn;
        /** Distance from the player when it was placed, and the player's break count at that moment. */
        public double startDistance;
        public int brokenAtPlace;

        public Bait(long key, String world, Material shown, long placedAt, long expiresAt) {
            this.key = key;
            this.world = world;
            this.shown = shown;
            this.placedAt = placedAt;
            this.expiresAt = expiresAt;
        }
    }

    /** ESP sampler state, per observed target. */
    public static final class Esp {
        public final Map<UUID, Pair> pairs = new HashMap<>();
        public double buffer;
        public int samples;
        public int hiddenAimSamples;
        public int trackHits;
        public int preAims;
        public long lastFlag;
        public long lastScore;
        public String lastDetail = "";
    }

    public static final class Pair {
        public long hiddenSince;
        public boolean hidden;
        public long lastHiddenAim;
        public long hiddenAimStart;
        public double lastTargetYaw = Double.NaN;
        public double lastTargetPitch = Double.NaN;
        public int trackScore;
        public long trackWindowStart;
        public long lastSeen;
        /** Angular distance the target travelled (from the observer's view) while hidden. */
        public double hiddenTravel;
        public int hiddenCount;
        public int hiddenAimCount;
        /** Last angular velocity of the target and how often it changed direction in the window. */
        public double lastDYaw = Double.NaN;
        public double lastDPitch = Double.NaN;
        public int dirChanges;
        public double errorSum;
    }

    /** Container screens and inventory clicks. */
    public static final class Inv {
        public volatile boolean containerOpen;
        public long openedAt;
        public float openYaw;
        public float openPitch;
        public double openX;
        public double openZ;
        public final long[] clickTimes = new long[40];
        public int clickIdx;
        public int clickCount;
        public double buffer;
        public double moveBuffer;
        public long firstClickAt;
        public double firstClickBuffer;
        public double clickMoveBuffer;
        public String openType = "";
        /** Horizontal distance walked on the ground with the container open, after the grace period. */
        public double drift;
    }

    /** State for AutoTotem, CrystalAura, AirPlace, FastClimb and NoWeb (player's own thread). */
    public static final class Hacks {
        // fast climb: rise since the climb started, in move events
        public boolean climbing;
        public double climbStartY;
        public Location climbFrom;
        public int climbEvents;
        public double climbBuffer;
        // no web
        public double webBuffer;
        // air place
        public double airPlaceBuffer;
        // auto totem
        public long totemPopAt;
        public boolean totemWatch;
        public double totemBuffer;
        // crystal aura
        public final RateCounter crystalBreaks = new RateCounter(1000L, 10);
        public double crystalRateBuffer;
        public double crystalPredictBuffer;
    }

    /** Packet/event flood counters (used from several threads). */
    public static final class Flood {
        public final EnumMap<FloodType, RateCounter> counters = new EnumMap<>(FloodType.class);
        public final RateCounter chat = new RateCounter(5000L, 10);
        public volatile String lastMessage = "";
        public volatile int duplicates;
        public volatile double spamBuffer;
        public final RateCounter commands = new RateCounter(5000L, 10);
        public final long[] lastFlag = new long[FloodType.values().length];
        /** Separate from lastFlag: an ordinary flag must not delay the kick when the flood keeps growing. */
        public final long[] lastKick = new long[FloodType.values().length];
        public volatile long lastMessageTime;
        public volatile long lastReminder;

        public Flood() {
            for (FloodType t : FloodType.values()) counters.put(t, new RateCounter(1000L, 10));
        }

        public RateCounter counter(FloodType t) {
            return counters.get(t);
        }
    }
}
