package com.mcserver.mcguard.data;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** What McGuard learned about a player's client this session. */
public final class ClientProfile {

    public enum ProbeState {
        /** Not run yet. */
        NONE,
        /** A round is in flight. */
        PENDING,
        /** Rounds finished and the vanilla control key resolved: results are trustworthy. */
        DONE,
        /** The vanilla control key did not resolve: the client blocks the probe. */
        BLOCKED,
        /** The control key came back as its raw key: a mod is shielding translations. */
        SHIELDED,
        /** No answer within the timeout. */
        TIMEOUT,
        /** This server cannot run the probe (needs Paper with virtual signs). */
        UNSUPPORTED
    }

    public volatile String brand;
    /** "api" (Paper), "channel" (minecraft:brand payload) or null. */
    public volatile String brandSource;
    public volatile long brandTime;
    public final Set<String> channels = ConcurrentHashMap.newKeySet();
    /** Detected mod/cheat name -> how it was found. */
    public final Map<String, String> mods = new ConcurrentHashMap<>();
    public volatile ProbeState probe = ProbeState.NONE;
    public final Map<String, String> probeResults = Collections.synchronizedMap(new LinkedHashMap<>());
    public volatile int probeRounds;
    public volatile long probeLatencyMs = -1L;
    public volatile boolean spoofSuspected;
    public volatile String spoofReason;
    public volatile String packStatus = "none";
    public volatile long packTime;
    public volatile boolean fairplaySent;
    public volatile boolean brandChecked;
    public volatile int registeredChannelCount;
    /** Number of cheat signatures (not harmless mods) matched this session. */
    public volatile int cheatSignals;

    public String brandOr(String def) {
        String b = brand;
        return b == null || b.isEmpty() ? def : b;
    }
}
