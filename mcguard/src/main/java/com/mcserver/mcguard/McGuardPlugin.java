package com.mcserver.mcguard;

import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.check.CombatChecks;
import com.mcserver.mcguard.check.FloodGuard;
import com.mcserver.mcguard.check.HackChecks;
import com.mcserver.mcguard.check.MovementChecks;
import com.mcserver.mcguard.check.PlayerChecks;
import com.mcserver.mcguard.check.WorldChecks;
import com.mcserver.mcguard.client.ClientIntel;
import com.mcserver.mcguard.client.ClientListener;
import com.mcserver.mcguard.client.Signatures;
import com.mcserver.mcguard.command.McGuardCommand;
import com.mcserver.mcguard.compat.paper.FoliaSchedulerImpl;
import com.mcserver.mcguard.compat.paper.PaperCombatListener;
import com.mcserver.mcguard.compat.paper.PaperListener;
import com.mcserver.mcguard.compat.paper.TranslationProbe;
import com.mcserver.mcguard.compat.spigot.LegacyChatListener;
import com.mcserver.mcguard.config.ConfigManager;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.data.PlayerDataManager;
import com.mcserver.mcguard.data.RecordStore;
import com.mcserver.mcguard.esp.EspEngine;
import com.mcserver.mcguard.listener.CombatListener;
import com.mcserver.mcguard.listener.CoreListener;
import com.mcserver.mcguard.listener.HackListener;
import com.mcserver.mcguard.listener.InventoryListener;
import com.mcserver.mcguard.listener.MovementListener;
import com.mcserver.mcguard.listener.WorldListener;
import com.mcserver.mcguard.network.AttackMonitor;
import com.mcserver.mcguard.network.BanStore;
import com.mcserver.mcguard.network.Firewall;
import com.mcserver.mcguard.network.LoginGuard;
import com.mcserver.mcguard.platform.LegacyScheduler;
import com.mcserver.mcguard.platform.Platform;
import com.mcserver.mcguard.platform.Scheduler;
import com.mcserver.mcguard.platform.TaskHandle;
import com.mcserver.mcguard.platform.TickMonitor;
import com.mcserver.mcguard.violation.AlertService;
import com.mcserver.mcguard.violation.PunishmentService;
import com.mcserver.mcguard.staff.RoleSync;
import com.mcserver.mcguard.staff.StaffRoles;
import com.mcserver.mcguard.util.Text;
import com.mcserver.mcguard.violation.StaffPrefs;
import com.mcserver.mcguard.violation.ViolationLogger;
import com.mcserver.mcguard.violation.ViolationManager;
import com.mcserver.mcguard.violation.Webhook;
import com.mcserver.mcguard.xray.BaitManager;
import com.mcserver.mcguard.xray.XrayEngine;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * McGuard 2 - server-side anticheat and anti-bot for every Bukkit-family
 * server (CraftBukkit, Spigot, Paper, Purpur, Pufferfish, Leaf, Folia and
 * hybrids), Minecraft 1.20 to 26.x, from one jar.
 *
 * Design:
 *  - Plain Bukkit events plus optional Paper events behind {@link Platform}
 *    flags. No NMS and no packet library, so nothing breaks on a version bump.
 *  - Detection state is only touched on the owning player's thread (the entity
 *    scheduler on Folia); shared state is concurrent or synchronised.
 *  - Checks raise violations; {@link ViolationManager} decides what happens.
 */
public class McGuardPlugin extends JavaPlugin {

    private static volatile McGuardPlugin instance;

    private Scheduler scheduler;
    private ExecutorService ioExecutor;

    private ConfigManager configs;
    private PlayerDataManager players;
    private RecordStore records;
    private ViolationManager violations;
    private AlertService alerts;
    private PunishmentService punishments;
    private StaffPrefs staff;
    private StaffRoles roles;
    private RoleSync roleSync;
    private long lastRoleSync;
    private ViolationLogger logger;
    private Webhook webhook;
    private BanStore bans;
    private Firewall firewall;
    private AttackMonitor attack;
    private TickMonitor ticks;

    private MovementChecks movement;
    private CombatChecks combat;
    private WorldChecks world;
    private HackChecks hacks;
    private PlayerChecks playerChecks;
    private FloodGuard flood;
    private XrayEngine xray;
    private BaitManager baits;
    private EspEngine esp;

    private Signatures signatures;
    private ClientIntel client;
    private CoreListener core;

    private final Map<UUID, TaskHandle> playerTimers = new ConcurrentHashMap<>();
    private final Map<String, Long> errorLog = new ConcurrentHashMap<>();
    private TaskHandle housekeeping = TaskHandle.NONE;
    private long lastSave;
    private long lastPrune;
    private long lastRescan;
    private long lastPurge;
    private final java.util.concurrent.atomic.AtomicInteger errorCount = new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicInteger pendingTasks = new java.util.concurrent.atomic.AtomicInteger();
    private long enabledAt;

    public static McGuardPlugin instance() {
        return instance;
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void onEnable() {
        instance = this;
        enabledAt = System.currentTimeMillis();
        ioExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "McGuard-IO");
            t.setDaemon(true);
            return t;
        });
        scheduler = Platform.FOLIA ? new FoliaSchedulerImpl(this) : new LegacyScheduler(this);

        configs = new ConfigManager(this);
        configs.load();
        for (String w : configs.warnings()) getLogger().warning("config.yml: " + w);

        players = new PlayerDataManager();
        records = new RecordStore(this);
        staff = new StaffPrefs(this);
        roles = new StaffRoles(this);
        roleSync = new RoleSync(this);
        logger = new ViolationLogger(this);
        webhook = new Webhook(this);
        alerts = new AlertService(this);
        punishments = new PunishmentService(this);
        violations = new ViolationManager(this);
        bans = new BanStore(this);
        firewall = new Firewall(this);
        attack = new AttackMonitor(this);
        ticks = new TickMonitor();

        movement = new MovementChecks(this);
        combat = new CombatChecks(this);
        world = new WorldChecks(this);
        hacks = new HackChecks(this);
        playerChecks = new PlayerChecks(this);
        flood = new FloodGuard(this);
        xray = new XrayEngine(this);
        baits = new BaitManager(this);
        esp = new EspEngine(this);

        signatures = new Signatures(this);
        signatures.load();
        for (String w : signatures.warnings()) getLogger().warning("signatures.yml: " + w);
        client = new ClientIntel(this, signatures);

        staff.load();
        roles.load();
        for (String w : roles.warnings()) getLogger().warning("roles.yml: " + w);
        bans.load();
        firewall.load();
        records.indexAsync();

        registerListeners();
        registerCommand();

        ticks.start(scheduler);
        violations.start();
        attack.start();
        webhook.start();
        long now = System.currentTimeMillis();
        lastSave = now;
        lastPrune = now;
        lastRescan = now;
        // first automatic purge 5 minutes after start, then daily
        lastPurge = now - 86_400_000L + 300_000L;
        housekeeping = scheduler.globalTimer(this::housekeeping, 20L, 20L);

        // After /reload (or a plugin manager reload) players are already online.
        for (Player p : getServer().getOnlinePlayers()) {
            scheduler.entity(p, () -> {
                if (!p.isOnline() || players.get(p.getUniqueId()) != null) return;
                PlayerData d = core.track(p);
                client.onJoin(p, d);
            });
        }

        getLogger().info("McGuard " + getDescription().getVersion() + " enabled - " + CheckType.values().length
                + " checks, " + signatures.size() + " client signatures | " + Platform.software() + " "
                + Platform.minecraftVersion() + " | scheduler: " + scheduler.name()
                + " | client probe: " + (client.probeSupported() ? "on" : "unavailable (needs Paper 1.20.1+)"));
    }

    private void registerListeners() {
        PluginManager pm = getServer().getPluginManager();
        core = new CoreListener(this);
        pm.registerEvents(core, this);
        pm.registerEvents(new MovementListener(this), this);
        pm.registerEvents(new CombatListener(this, Platform.PRE_ATTACK_EVENT), this);
        pm.registerEvents(new WorldListener(this), this);
        pm.registerEvents(new HackListener(this), this);
        pm.registerEvents(new InventoryListener(this), this);
        pm.registerEvents(new LoginGuard(this), this);
        ClientListener clientListener = new ClientListener(this, client);
        pm.registerEvents(clientListener, this);
        if (Platform.CHAT_EVENT) {
            pm.registerEvents(new PaperListener(this), this);
        } else {
            pm.registerEvents(new LegacyChatListener(this), this);
        }
        if (Platform.PRE_ATTACK_EVENT) pm.registerEvents(new PaperCombatListener(this), this);
        if (Platform.VIRTUAL_SIGN) {
            TranslationProbe probe = TranslationProbe.create(this);
            if (probe != null) client.setProbe(probe);
        }
        try {
            getServer().getMessenger().registerIncomingPluginChannel(this, ClientListener.BRAND_CHANNEL, clientListener);
        } catch (Throwable t) {
            getLogger().fine("Brand channel unavailable: " + t);
        }
    }

    private void registerCommand() {
        PluginCommand cmd = getCommand("mcguard");
        if (cmd == null) {
            getLogger().severe("plugin.yml is missing the mcguard command");
            return;
        }
        McGuardCommand executor = new McGuardCommand(this);
        cmd.setExecutor(executor);
        cmd.setTabCompleter(executor);
    }

    @Override
    public void onDisable() {
        housekeeping.cancel();
        for (TaskHandle h : playerTimers.values()) h.cancel();
        playerTimers.clear();
        if (players != null && baits != null && !Platform.FOLIA) {
            // Restore fake bait blocks for players who stay online across a reload.
            for (Player p : getServer().getOnlinePlayers()) {
                PlayerData d = players.get(p.getUniqueId());
                if (d == null) continue;
                try {
                    baits.clear(p, d);
                } catch (Throwable ignored) {
                    // best effort: the fake blocks disappear on relog anyway
                }
            }
        }
        if (ticks != null) ticks.stop();
        if (violations != null) violations.stop();
        if (attack != null) attack.stop();
        if (webhook != null) webhook.stop();
        if (records != null) records.saveAllNow();
        if (bans != null) bans.save();
        if (firewall != null) firewall.save();
        if (staff != null) staff.save();
        if (roleSync != null) roleSync.clearAll();
        if (configs != null) configs.saveNow();
        if (ioExecutor != null) {
            ioExecutor.shutdown();
            try {
                if (!ioExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                    getLogger().warning("Some McGuard data could not be written before shutdown.");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (players != null) players.clear();
        if (scheduler != null) scheduler.cancelAll();
        instance = null;
    }

    // ------------------------------------------------------------------ timers

    /** Per-player work that does not come from an event: ESP every 2 ticks, the rest every 10. */
    public void startPlayerTimer(Player p, PlayerData d) {
        UUID id = p.getUniqueId();
        stopPlayerTimer(id);
        int[] run = {0};
        TaskHandle h = scheduler.entityTimer(p, () -> {
            if (!p.isOnline() || d.player == null) return;
            long now = System.currentTimeMillis();
            try {
                esp.tick(p, d, now);
                if (++run[0] % 5 == 0) {
                    movement.hoverTick(p, d);
                    baits.tick(p, d, now);
                    playerChecks.tick(p, d, now);
                }
            } catch (Throwable t) {
                error("player timer", t);
            }
        }, 2L, 2L);
        playerTimers.put(id, h);
    }

    public void stopPlayerTimer(UUID id) {
        TaskHandle h = playerTimers.remove(id);
        if (h != null) h.cancel();
    }

    private void housekeeping() {
        long now = System.currentTimeMillis();
        Settings s = settings();
        try {
            if (now - lastSave >= s.saveInterval * 1000L) {
                lastSave = now;
                records.saveDirty();
            }
            if (now - lastRoleSync >= 5_000L) {
                lastRoleSync = now;
                roleSync.refreshAll();
            }
            if (now - lastPrune >= 60_000L) {
                lastPrune = now;
                bans.purgeExpired();
                firewall.prune();
                Set<UUID> online = new HashSet<>();
                for (Player p : getServer().getOnlinePlayers()) online.add(p.getUniqueId());
                records.evictStale(online, 600_000L);
            }
            if (now - lastPurge >= 86_400_000L) {
                lastPurge = now;
                final int days = s.retentionDays;
                io(() -> {
                    int removed = records.purge(days);
                    if (removed > 0) getLogger().info("Purged " + removed + " player record(s) unseen for " + days + "+ days.");
                });
            }
            if (s.clientScan && s.clientRescanMinutes > 0 && now - lastRescan >= s.clientRescanMinutes * 60_000L) {
                lastRescan = now;
                client.scanAll(null);
            }
        } catch (Throwable t) {
            error("housekeeping", t);
        }
    }

    /** Logs an unexpected error at most once a minute per source so a bug can never flood the console. */
    public void error(String where, Throwable t) {
        errorCount.incrementAndGet();
        long now = System.currentTimeMillis();
        Long last = errorLog.get(where);
        if (last != null && now - last < 60_000L) return;
        errorLog.put(where, now);
        getLogger().log(Level.WARNING, "Unexpected error in " + where + " (further errors suppressed for 60s)", t);
    }

    /** Unexpected internal errors since the plugin was enabled (shown by /mcguard status and selftest). */
    public int errors() {
        return errorCount.get();
    }

    /** Command work handed to another thread that has not finished yet (shown by /mcguard status). */
    public int pendingTasks() {
        return pendingTasks.get();
    }

    /** Pairs with {@link #taskFinished()}; called by commands before handing work to another thread. */
    public void taskStarted() {
        pendingTasks.incrementAndGet();
    }

    public void taskFinished() {
        pendingTasks.decrementAndGet();
    }

    /**
     * Waits (up to {@code timeoutMs}) until every IO task queued so far has run,
     * so a file saved a moment ago can be read back. Never call while holding a
     * lock an IO task might need.
     */
    public boolean flushIo(long timeoutMs) {
        ExecutorService ex = ioExecutor;
        if (ex == null || ex.isShutdown()) return true;
        try {
            ex.submit(() -> { }).get(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException
                 | RejectedExecutionException e) {
            return false;
        }
    }

    /** Runs blocking file IO off the server threads, in submission order. Inline once disabled. */
    public void io(Runnable task) {
        ExecutorService ex = ioExecutor;
        if (ex != null && !ex.isShutdown()) {
            try {
                ex.execute(() -> {
                    try {
                        task.run();
                    } catch (Throwable t) {
                        error("file io", t);
                    }
                });
                return;
            } catch (RejectedExecutionException ignored) {
                // shutting down: fall through and run inline
            }
        }
        try {
            task.run();
        } catch (Throwable t) {
            error("file io", t);
        }
    }

    public long enabledAt() {
        return enabledAt;
    }

    // ------------------------------------------------------------------ accessors

    public Scheduler scheduler() { return scheduler; }
    public ConfigManager configs() { return configs; }
    public Settings settings() { return configs == null ? null : configs.settings(); }
    public PlayerDataManager players() { return players; }
    public RecordStore records() { return records; }
    public ViolationManager violations() { return violations; }
    public AlertService alerts() { return alerts; }
    public PunishmentService punishments() { return punishments; }
    public StaffPrefs staff() { return staff; }
    public StaffRoles roles() { return roles; }
    public RoleSync roleSync() { return roleSync; }

    /**
     * The public chat prefix for a player ("" for none): the role tag placed in
     * staff-roles.chat-format, followed by a colour reset. Safe on async threads.
     */
    /** "[Mod] " style prefix for join/quit messages, or "" when off or no role. */
    public String joinTag(Player p) {
        Settings s = settings();
        if (s == null || roles == null || !s.rolesEnabled || !s.roleJoinTags) return "";
        StaffRoles.Role r = roles.of(p);
        return r == null ? "" : r.tag() + Text.color("&r ");
    }

    public String chatTag(Player p) {
        Settings s = settings();
        if (s == null || roles == null || !s.rolesEnabled || !s.roleChatTags) return "";
        StaffRoles.Role r = roles.of(p);
        if (r == null) return "";
        return Text.color(s.roleChatFormat.replace("{tag}", r.display + "&r"));
    }

    public ViolationLogger logger() { return logger; }
    public Webhook webhook() { return webhook; }
    public BanStore bans() { return bans; }
    public Firewall firewall() { return firewall; }
    public AttackMonitor attack() { return attack; }
    public TickMonitor ticks() { return ticks; }
    public MovementChecks movement() { return movement; }
    public CombatChecks combat() { return combat; }
    public WorldChecks world() { return world; }
    public HackChecks hacks() { return hacks; }
    public PlayerChecks playerChecks() { return playerChecks; }
    public FloodGuard flood() { return flood; }
    public XrayEngine xray() { return xray; }
    public BaitManager baits() { return baits; }
    public EspEngine esp() { return esp; }
    public Signatures signatures() { return signatures; }
    public ClientIntel client() { return client; }
}
