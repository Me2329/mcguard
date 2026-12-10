package com.mcserver.mcguard.config;

import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.util.Durations;
import com.mcserver.mcguard.util.Text;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Immutable snapshot of config.yml used on hot paths. Rebuilt on every
 * reload/set, so reading it never touches YAML.
 */
public final class Settings {

    /** Targets understood by {@code applies-to}. */
    public static final List<String> TARGETS = List.of(
            "ops", "staff", "creative", "spectator", "adventure", "survival", "allow-flight", "bedrock", "bypass-permission");

    public final boolean enabled;
    public final Mode mode;
    public final String sensitivityName;
    public final double sensitivity;
    public final String prefix;
    public final boolean debug;
    public final Set<String> disabledWorlds;

    public final Map<String, Boolean> appliesTo;
    public final Map<String, Boolean> appliesPlayers;

    public final boolean lagComp;
    public final int pingThreshold;
    public final int maxPing;
    public final double tpsThreshold;

    public final boolean setbacks;
    public final boolean nofallDamage;
    public final double maxSetbackDistance;
    public final boolean bedrockLenient;

    public final long graceJoin;
    public final long graceTeleport;
    public final long graceWorld;
    public final long graceRespawn;
    public final long graceVelocity;
    public final long graceGamemode;

    public final int decayInterval;
    public final double decayPerSecond;
    public final int historySize;

    public final boolean alertsEnabled;
    public final double alertMinVl;
    public final long alertCooldown;
    public final boolean alertSound;
    public final boolean alertClickable;
    public final boolean alertConsole;
    public final String alertFormat;

    public final boolean autokick;
    public final boolean autoban;
    public final boolean announce;
    public final String kickMessage;
    public final String banMessage;
    public final long defaultBanMs;
    public final List<String> banCommands;
    public final double totalKickVl;
    public final double totalBanVl;

    public final boolean logFile;
    public final boolean logConsole;
    public final int saveInterval;
    public final int retentionDays;

    public final boolean webhookEnabled;
    public final String webhookUrl;
    public final String webhookUser;
    public final double webhookMinVl;
    public final boolean webhookFlags;
    public final boolean webhookPunish;
    public final boolean webhookAttacks;

    public final String attackMode;
    public final int joinThreshold;
    public final int pingFloodThreshold;
    public final int perIpJoins;
    public final long perIpBlockMs;
    public final int maxAccountsPerIp;
    public final int calmSeconds;
    public final boolean allowKnownDuringAttack;
    public final int minTrustDuringAttack;
    public final boolean lockdown;
    public final String lockdownMessage;
    public final String attackMessage;
    public final boolean pingSpikeEnabled;
    public final double pingSpikeMultiplier;
    public final int pingSpikeMinIncrease;
    public final int pingSpikeMinPlayers;
    public final List<Pattern> botNamePatterns;

    public final boolean fairplayEnabled;
    public final List<String> fairplayCodes;
    public final String packUrl;
    public final String packSha1;
    public final String packPrompt;
    public final boolean packEnforce;
    public final boolean packKickOnDecline;

    public final boolean clientScan;
    public final long clientScanDelayTicks;
    public final int clientRescanMinutes;
    public final boolean probeEnabled;
    public final int probeKeysPerLine;
    public final int probeMaxRounds;
    public final long probeGapTicks;
    public final String probeOnBlocked;
    public final String probeOnShielded;
    public final String probeOnTimeout;
    public final String brandMissingAction;
    public final int brandMaxLength;
    public final String brandSpoofAction;
    public final int maxChannels;
    public final boolean clientAutoWatch;
    public final String clientKickMessage;
    public final long clientBanMs;

    public final String freezeMessage;
    public final int freezeReminderSeconds;
    public final List<String> freezeAllowedCommands;
    public final List<String> freezeQuitCommands;
    public final String muteMessage;
    public final List<String> muteBlockedCommands;

    public final boolean rolesEnabled;
    public final boolean roleChatTags;
    public final boolean roleStaffChatTags;
    public final String roleChatFormat;
    public final boolean roleGrantAccess;
    public final boolean roleTabTags;
    public final boolean roleJoinTags;

    private final EnumMap<CheckType, CheckConfig> checks = new EnumMap<>(CheckType.class);

    public Settings(FileConfiguration c) {
        enabled = c.getBoolean("enabled", true);
        mode = Mode.parse(c.getString("mode"), Mode.BALANCED);
        String sens = c.getString("sensitivity", "normal");
        sensitivityName = Mode.validSensitivity(sens) ? sens.toLowerCase(Locale.ROOT) : "normal";
        sensitivity = Mode.sensitivity(sensitivityName);
        prefix = Text.color(c.getString("prefix", "&8[&bMcGuard&8] &7"));
        debug = c.getBoolean("debug", false);
        Set<String> worlds = new HashSet<>();
        for (String w : c.getStringList("disabled-worlds")) worlds.add(w.toLowerCase(Locale.ROOT));
        disabledWorlds = Collections.unmodifiableSet(worlds);

        Map<String, Boolean> applies = new HashMap<>();
        for (String t : TARGETS) {
            applies.put(t, c.getBoolean("applies-to." + t, defaultApplies(t)));
        }
        appliesTo = Collections.unmodifiableMap(applies);
        Map<String, Boolean> players = new HashMap<>();
        ConfigurationSection ps = c.getConfigurationSection("applies-to.players");
        if (ps != null) {
            for (String k : ps.getKeys(false)) players.put(k.toLowerCase(Locale.ROOT), ps.getBoolean(k, true));
        }
        appliesPlayers = Collections.unmodifiableMap(players);

        lagComp = c.getBoolean("lag-compensation.enabled", true);
        pingThreshold = Math.max(0, c.getInt("lag-compensation.ping-threshold-ms", 120));
        maxPing = Math.max(100, c.getInt("lag-compensation.max-ping-ms", 1000));
        tpsThreshold = c.getDouble("lag-compensation.tps-threshold", 17.0);

        setbacks = c.getBoolean("setbacks.enabled", true);
        nofallDamage = c.getBoolean("setbacks.nofall-damage", true);
        maxSetbackDistance = Math.max(4.0, c.getDouble("setbacks.max-distance", 48.0));
        bedrockLenient = c.getBoolean("setbacks.bedrock-lenient", true);

        graceJoin = Math.max(0L, c.getLong("grace.join-ms", 5000L));
        graceTeleport = Math.max(0L, c.getLong("grace.teleport-ms", 2500L));
        graceWorld = Math.max(0L, c.getLong("grace.world-change-ms", 4000L));
        graceRespawn = Math.max(0L, c.getLong("grace.respawn-ms", 3000L));
        graceVelocity = Math.max(0L, c.getLong("grace.velocity-ms", 1500L));
        graceGamemode = Math.max(0L, c.getLong("grace.gamemode-ms", 2000L));

        decayInterval = Math.max(1, c.getInt("violations.decay-interval-seconds", 10));
        decayPerSecond = Math.max(0.0, c.getDouble("violations.decay-per-second", 0.25));
        historySize = Math.max(10, Math.min(5000, c.getInt("violations.history-size", 200)));

        alertsEnabled = c.getBoolean("alerts.enabled", true);
        alertMinVl = Math.max(0.0, c.getDouble("alerts.min-vl", 5.0));
        alertCooldown = Math.max(0L, c.getLong("alerts.cooldown-ms", 1500L));
        alertSound = c.getBoolean("alerts.sound", true);
        alertClickable = c.getBoolean("alerts.clickable", true);
        alertConsole = c.getBoolean("alerts.console", true);
        alertFormat = c.getString("alerts.format",
                "&c{player} &7failed &f{check} &8(&7{detail}&8) &7VL &c{vl} &8| &7ping {ping}ms &8| &7trust {trust}");

        autokick = c.getBoolean("punishments.autokick", true);
        autoban = c.getBoolean("punishments.autoban", false);
        announce = c.getBoolean("punishments.announce", true);
        kickMessage = c.getString("punishments.kick-message", "&cKicked by McGuard\n&7{check}");
        banMessage = c.getString("punishments.ban-message",
                "&cBanned by McGuard\n&7Reason: &f{reason}\n&7Expires: &f{expires}");
        Long ban = Durations.parse(c.getString("punishments.default-ban-duration", "30d"));
        defaultBanMs = ban == null ? 30L * 86_400_000L : ban;
        banCommands = Collections.unmodifiableList(new ArrayList<>(c.getStringList("punishments.commands-on-ban")));
        totalKickVl = Math.max(0.0, c.getDouble("punishments.total-vl-kick", 0.0));
        totalBanVl = Math.max(0.0, c.getDouble("punishments.total-vl-ban", 0.0));

        logFile = c.getBoolean("logging.file", true);
        logConsole = c.getBoolean("logging.console-flags", false);
        saveInterval = Math.max(30, c.getInt("storage.save-interval-seconds", 300));
        retentionDays = Math.max(1, c.getInt("storage.retention-days", 90));

        webhookEnabled = c.getBoolean("webhook.enabled", false);
        webhookUrl = c.getString("webhook.url", "");
        webhookUser = c.getString("webhook.username", "McGuard");
        webhookMinVl = Math.max(0.0, c.getDouble("webhook.min-vl", 15.0));
        webhookFlags = c.getBoolean("webhook.events.flags", true);
        webhookPunish = c.getBoolean("webhook.events.punishments", true);
        webhookAttacks = c.getBoolean("webhook.events.attacks", true);

        attackMode = c.getString("network.attack-mode", "auto").toLowerCase(Locale.ROOT);
        joinThreshold = Math.max(1, c.getInt("network.join-threshold", 12));
        pingFloodThreshold = Math.max(1, c.getInt("network.ping-threshold", 150));
        perIpJoins = Math.max(1, c.getInt("network.per-ip-joins", 4));
        Long block = Durations.parse(c.getString("network.per-ip-block", "10m"));
        perIpBlockMs = block == null ? 600_000L : block;
        maxAccountsPerIp = Math.max(0, c.getInt("network.max-accounts-per-ip", 3));
        calmSeconds = Math.max(5, c.getInt("network.calm-seconds", 60));
        allowKnownDuringAttack = c.getBoolean("network.allow-known-during-attack", true);
        minTrustDuringAttack = Math.max(0, Math.min(100, c.getInt("network.min-trust-during-attack", 30)));
        lockdown = c.getBoolean("network.lockdown", false);
        lockdownMessage = c.getString("network.lockdown-message",
                "&cThe server is in lockdown.\n&7Only known players can join right now.");
        attackMessage = c.getString("network.attack-message",
                "&cThe server is under attack.\n&7New players cannot join for a moment - try again in a minute.");
        pingSpikeEnabled = c.getBoolean("network.ping-spike.enabled", true);
        pingSpikeMultiplier = Math.max(1.2, c.getDouble("network.ping-spike.multiplier", 3.0));
        pingSpikeMinIncrease = Math.max(20, c.getInt("network.ping-spike.min-increase-ms", 150));
        pingSpikeMinPlayers = Math.max(1, c.getInt("network.ping-spike.min-players", 3));
        List<Pattern> patterns = new ArrayList<>();
        for (String s : c.getStringList("network.bot-name-patterns")) {
            try {
                patterns.add(Pattern.compile(s));
            } catch (PatternSyntaxException ignored) {
                // reported by /mcguard selftest
            }
        }
        botNamePatterns = Collections.unmodifiableList(patterns);

        fairplayEnabled = c.getBoolean("client.fairplay.enabled", false);
        fairplayCodes = Collections.unmodifiableList(new ArrayList<>(c.getStringList("client.fairplay.codes")));
        packUrl = c.getString("client.resource-pack.url", "");
        packSha1 = c.getString("client.resource-pack.sha1", "");
        packPrompt = c.getString("client.resource-pack.prompt", "&7This server requires its resource pack.");
        packEnforce = c.getBoolean("client.resource-pack.enforce", false);
        packKickOnDecline = c.getBoolean("client.resource-pack.kick-on-decline", false);

        clientScan = c.getBoolean("client.scan.enabled", true);
        clientScanDelayTicks = Math.max(10L, c.getLong("client.scan.delay-ticks", 40L));
        clientRescanMinutes = Math.max(0, c.getInt("client.scan.rescan-minutes", 0));
        probeEnabled = c.getBoolean("client.probe.enabled", true);
        probeKeysPerLine = Math.max(1, Math.min(4, c.getInt("client.probe.keys-per-line", 3)));
        probeMaxRounds = Math.max(1, Math.min(20, c.getInt("client.probe.max-rounds", 6)));
        probeGapTicks = Math.max(2L, c.getLong("client.probe.round-gap-ticks", 10L));
        probeOnBlocked = c.getString("client.probe.on-blocked", "watch");
        probeOnShielded = c.getString("client.probe.on-shielded", "watch");
        probeOnTimeout = c.getString("client.probe.on-timeout", "info");
        brandMissingAction = c.getString("client.brand.missing-action", "info");
        brandMaxLength = Math.max(8, c.getInt("client.brand.max-length", 64));
        brandSpoofAction = c.getString("client.brand.spoof-action", "flag");
        maxChannels = Math.max(16, c.getInt("client.channels.max", 256));
        clientAutoWatch = c.getBoolean("client.auto-watch", true);
        clientKickMessage = c.getString("client.kick-message",
                "&cDisallowed client modification: &f{name}\n&7Remove it to play on this server.");
        Long cb = Durations.parse(c.getString("client.ban-duration", "30d"));
        clientBanMs = cb == null ? 30L * 86_400_000L : cb;

        freezeMessage = c.getString("freeze.message",
                "&c&lYou have been frozen by staff. &7Do not log out. &8Reason: &f{reason}");
        freezeReminderSeconds = Math.max(0, c.getInt("freeze.reminder-seconds", 5));
        freezeAllowedCommands = lowerList(c.getStringList("freeze.allowed-commands"));
        freezeQuitCommands = Collections.unmodifiableList(new ArrayList<>(c.getStringList("freeze.quit-commands")));
        muteMessage = c.getString("mute.message", "&cYou are muted for &f{time}&c. &8Reason: &7{reason}");
        muteBlockedCommands = lowerList(c.getStringList("mute.blocked-commands"));

        rolesEnabled = c.getBoolean("staff-roles.enabled", true);
        roleChatTags = c.getBoolean("staff-roles.chat-tags", true);
        roleStaffChatTags = c.getBoolean("staff-roles.staff-chat-tags", true);
        String fmt = c.getString("staff-roles.chat-format", "{tag} ");
        roleChatFormat = fmt == null || !fmt.contains("{tag}") ? "{tag} " : fmt;
        roleGrantAccess = c.getBoolean("staff-roles.grant-access", true);
        roleTabTags = c.getBoolean("staff-roles.tab-tags", true);
        roleJoinTags = c.getBoolean("staff-roles.join-tags", true);

        for (CheckType t : CheckType.values()) {
            checks.put(t, new CheckConfig(t, c.getConfigurationSection("checks." + t.id)));
        }
    }

    private static List<String> lowerList(List<String> in) {
        List<String> out = new ArrayList<>();
        for (String v : in) {
            if (v == null) continue;
            String t = v.trim().toLowerCase(Locale.ROOT);
            if (t.startsWith("/")) t = t.substring(1);
            if (!t.isEmpty()) out.add(t);
        }
        return Collections.unmodifiableList(out);
    }

    public static boolean defaultApplies(String target) {
        switch (target) {
            case "creative":
            case "spectator":
            case "bypass-permission":
                return false;
            default:
                return true;
        }
    }

    public CheckConfig check(CheckType t) {
        return checks.get(t);
    }

    /**
     * Combined tolerance multiplier for a check: global sensitivity level x mode
     * x per-check sensitivity. Smaller = stricter. Checks scale their buffers
     * and slack (never the physics limits themselves) by this.
     */
    public double sens(CheckType t) {
        return sensitivity * mode.factor * check(t).sensitivity;
    }
}
