package com.mcserver.mcguard.client;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.compat.paper.TranslationProbe;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.ClientProfile;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.data.PlayerRecord;
import com.mcserver.mcguard.platform.Compat;
import com.mcserver.mcguard.util.Msg;
import com.mcserver.mcguard.util.Text;
import com.mcserver.mcguard.violation.AlertService;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The join-time client scan: brand, plugin channels and the translation /
 * keybind probe are checked against {@link Signatures}, so hacked clients
 * and single cheat mods are found when the player joins, before they do
 * anything. Live checks keep running afterwards and catch what hides here.
 *
 * Signals:
 * <ul>
 *   <li><b>brand</b> - cheat client brands, missing, oversized or spoofed brands
 *       (brand says vanilla while a mod loader is loaded);</li>
 *   <li><b>channels</b> - plugin channels registered by mods (also mid-session);</li>
 *   <li><b>probe</b> - translation keys and keybinds only a mod defines. A
 *       client that answers with the raw key instead of the fallback, or does
 *       not resolve even the vanilla control key, runs a detection hider.</li>
 * </ul>
 */
public final class ClientIntel {

    private final McGuardPlugin plugin;
    private final Signatures signatures;
    private volatile TranslationProbe probe;

    public ClientIntel(McGuardPlugin plugin, Signatures signatures) {
        this.plugin = plugin;
        this.signatures = signatures;
    }

    public void setProbe(TranslationProbe probe) {
        this.probe = probe;
    }

    public boolean probeSupported() {
        return probe != null;
    }

    public Signatures signatures() {
        return signatures;
    }

    // ================================================================== lifecycle

    /** PlayerJoinEvent (after the player's data exists). */
    public void onJoin(Player p, PlayerData d) {
        Settings s = plugin.settings();
        if (!s.enabled) return;
        String brand = Compat.brand(p);
        if (brand != null) onBrand(p, brand, "api");
        try {
            for (String ch : p.getListeningPluginChannels()) onChannel(p, ch);
        } catch (Throwable ignored) {
            // channel list unavailable on this server
        }
        if (s.fairplayEnabled && !d.bedrock) {
            plugin.scheduler().entityLater(p, () -> sendFairplay(p, d), 20L);
        }
        if (!s.packUrl.isEmpty() && !d.bedrock) {
            plugin.scheduler().entityLater(p, () -> sendPack(p, d), 10L);
        }
        if (s.clientScan && !d.bedrock) {
            plugin.scheduler().entityLater(p, () -> scan(p, d, null), s.clientScanDelayTicks);
        }
    }

    public void onQuit(Player p, PlayerData d) {
        TranslationProbe tp = probe;
        if (tp != null) tp.clear(p.getUniqueId());
        PlayerRecord r = plugin.records().cached(d.uuid);
        if (r == null) return;
        ClientProfile c = d.client;
        synchronized (r) {
            if (c.brand != null) r.brands.add(Text.clip(c.brand, 64));
            for (Map.Entry<String, String> e : c.mods.entrySet()) r.mods.put(e.getKey(), e.getValue());
            r.dirty = true;
        }
    }

    private void sendFairplay(Player p, PlayerData d) {
        if (!p.isOnline()) return;
        for (String code : plugin.settings().fairplayCodes) {
            if (code != null && !code.isEmpty()) p.sendMessage(Text.color(code));
        }
        d.client.fairplaySent = true;
    }

    private static byte[] sha1(String hex) {
        if (hex == null) return null;
        String h = hex.trim();
        if (h.length() != 40) return null;
        byte[] out = new byte[20];
        for (int i = 0; i < 20; i++) {
            int hi = Character.digit(h.charAt(i * 2), 16);
            int lo = Character.digit(h.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) return null;
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private void sendPack(Player p, PlayerData d) {
        if (!p.isOnline()) return;
        Settings s = plugin.settings();
        try {
            p.setResourcePack(s.packUrl, sha1(s.packSha1), Text.color(s.packPrompt), s.packEnforce);
            d.client.packStatus = "sent";
            d.client.packTime = System.currentTimeMillis();
        } catch (Throwable t) {
            d.client.packStatus = "error";
        }
    }

    /** PlayerResourcePackStatusEvent. */
    public void onPackStatus(Player p, String status) {
        PlayerData d = plugin.players().get(p.getUniqueId());
        if (d == null) return;
        String st = status.toLowerCase(Locale.ROOT);
        d.client.packStatus = st;
        d.client.packTime = System.currentTimeMillis();
        Settings s = plugin.settings();
        if (s.packKickOnDecline && (st.equals("declined") || st.equals("failed_download") || st.equals("invalid_url"))) {
            plugin.punishments().kick(p, "&cThis server requires its resource pack.", "resource pack " + st, "McGuard");
        }
    }

    // ================================================================== brand and channels

    /** The client's brand arrived (Paper API or the minecraft:brand channel). */
    public void onBrand(Player p, String brand, String source) {
        PlayerData d = plugin.players().get(p.getUniqueId());
        if (d == null || brand == null) return;
        ClientProfile c = d.client;
        String clean = brand.replaceAll("\\p{Cntrl}", "?");
        boolean changed = c.brand != null && !c.brand.equals(clean);
        c.brand = clean;
        c.brandSource = source;
        c.brandTime = System.currentTimeMillis();
        Settings s = plugin.settings();
        if (clean.length() > s.brandMaxLength || !clean.equals(brand)) {
            act(p, d, CheckType.EXPLOIT, Signatures.Action.parse(s.brandSpoofAction, Signatures.Action.FLAG), "Malformed brand",
                    "brand of " + brand.length() + " characters", false);
        }
        if (changed) {
            act(p, d, CheckType.CLIENTBRAND, Signatures.Action.parse(s.brandSpoofAction, Signatures.Action.FLAG), "Brand changed",
                    "brand changed mid-session to '" + Text.clip(clean, 40) + "'", false);
        }
        for (Signatures.Signature sig : signatures.byBrand(clean)) {
            match(p, d, sig, CheckType.CLIENTBRAND, "brand '" + Text.clip(clean, 40) + "'");
        }
    }

    /** A plugin channel was registered (at join or later). */
    public void onChannel(Player p, String channel) {
        PlayerData d = plugin.players().get(p.getUniqueId());
        if (d == null || channel == null) return;
        ClientProfile c = d.client;
        if (!c.channels.add(channel)) return;
        c.registeredChannelCount++;
        Settings s = plugin.settings();
        if (c.registeredChannelCount == s.maxChannels + 1) {
            act(p, d, CheckType.EXPLOIT, Signatures.Action.KICK, "Channel flood",
                    "registered more than " + s.maxChannels + " plugin channels", false);
            return;
        }
        for (Signatures.Signature sig : signatures.byChannel(channel)) {
            match(p, d, sig, CheckType.CLIENTMODS, "channel " + channel);
        }
    }

    // ================================================================== scan

    /**
     * Full scan: evaluates the brand and runs the translation probe. When
     * {@code requester} is set (manual scan) the result is reported to them.
     */
    public void scan(Player p, PlayerData d, CommandSender requester) {
        if (!p.isOnline()) return;
        ClientProfile c = d.client;
        Settings s = plugin.settings();
        String brand = c.brand;
        if (brand == null) brand = Compat.brand(p);
        if (brand != null && c.brand == null) onBrand(p, brand, "api");
        if (!c.brandChecked) {
            c.brandChecked = true;
            if (c.brand == null) {
                act(p, d, CheckType.CLIENTBRAND, Signatures.Action.parse(s.brandMissingAction, Signatures.Action.INFO),
                        "No brand", "the client sent no brand", false);
            } else {
                spoofCheck(p, d);
            }
        }
        TranslationProbe tp = probe;
        if (!s.probeEnabled || tp == null) {
            if (tp == null) c.probe = ClientProfile.ProbeState.UNSUPPORTED;
            if (requester != null) report(requester, d);
            return;
        }
        if (c.probe == ClientProfile.ProbeState.PENDING) {
            if (requester != null) Msg.error(requester, "A probe of " + d.name + " is already running.");
            return;
        }
        List<String> entries = signatures.probeEntries();
        c.probe = ClientProfile.ProbeState.PENDING;
        c.probeResults.clear();
        c.probeRounds = 0;
        round(p, d, entries, 0, requester, 0);
    }

    private void spoofCheck(Player p, PlayerData d) {
        ClientProfile c = d.client;
        String brand = c.brand == null ? "" : c.brand.toLowerCase(Locale.ROOT);
        if (!brand.equals("vanilla")) return;
        String loader = null;
        if (c.mods.containsKey(name("fabric"))) loader = "Fabric";
        else if (c.mods.containsKey(name("forge")) || c.mods.containsKey(name("neoforge"))) loader = "Forge";
        if (loader == null) return;
        c.spoofSuspected = true;
        c.spoofReason = "brand says vanilla but " + loader + " is loaded";
        act(p, d, CheckType.CLIENTBRAND, Signatures.Action.parse(plugin.settings().brandSpoofAction, Signatures.Action.FLAG),
                "Spoofed brand", c.spoofReason, false);
    }

    private String name(String id) {
        Signatures.Signature s = signatures.get(id);
        return s == null ? id : s.name;
    }

    private void round(Player p, PlayerData d, List<String> entries, int from, CommandSender requester, int attempt) {
        if (!p.isOnline()) return;
        Settings s = plugin.settings();
        ClientProfile c = d.client;
        TranslationProbe tp = probe;
        if (tp == null) return;
        int perRound = s.probeKeysPerLine * 4 - 1;
        if (from >= entries.size() || c.probeRounds >= s.probeMaxRounds) {
            finish(p, d, requester);
            return;
        }
        // the probe opens a sign editor, which would close a container the player is using
        if (d.inv.containerOpen || p.isDead() || p.isSleeping()) {
            if (attempt < 30) plugin.scheduler().entityLater(p, () -> round(p, d, entries, from, requester, attempt + 1), 40L);
            else finish(p, d, requester);
            return;
        }
        List<String> keys = new ArrayList<>(entries.subList(from, Math.min(entries.size(), from + perRound)));
        boolean sent = tp.send(p, keys, s.probeKeysPerLine, (pl, result) -> {
            c.probeRounds++;
            int next = from + keys.size();
            if (!evaluate(pl, d, keys, result)) {
                finish(pl, d, requester);
                return;
            }
            plugin.scheduler().entityLater(pl, () -> round(pl, d, entries, next, requester, 0), s.probeGapTicks);
        });
        if (!sent) {
            if (attempt < 10) plugin.scheduler().entityLater(p, () -> round(p, d, entries, from, requester, attempt + 1), 20L);
            else finish(p, d, requester);
        }
    }

    /** @return true to continue with the next round */
    private boolean evaluate(Player p, PlayerData d, List<String> keys, Map<String, String> result) {
        ClientProfile c = d.client;
        Settings s = plugin.settings();
        if (result.isEmpty()) {
            c.probe = ClientProfile.ProbeState.TIMEOUT;
            act(p, d, CheckType.CLIENTMODS, Signatures.Action.parse(s.probeOnTimeout, Signatures.Action.INFO),
                    "Probe ignored", "the client did not answer the sign probe (lag, or a sign-blocking mod)", false);
            return false;
        }
        String latency = result.get("#latency-ms");
        if (latency != null) {
            try {
                c.probeLatencyMs = Long.parseLong(latency);
            } catch (NumberFormatException ignored) {
                // keep the old value
            }
        }
        String control = result.get(TranslationProbe.CONTROL_KEY);
        if (control == null || control.isEmpty()) {
            c.probe = ClientProfile.ProbeState.BLOCKED;
            act(p, d, CheckType.CLIENTMODS, Signatures.Action.parse(s.probeOnBlocked, Signatures.Action.WATCH),
                    "Detection blocker", "the client refuses to translate even vanilla keys (probe blocked)", false);
            return false;
        }
        if (control.equals(TranslationProbe.CONTROL_KEY)) {
            c.probe = ClientProfile.ProbeState.SHIELDED;
            act(p, d, CheckType.CLIENTMODS, Signatures.Action.parse(s.probeOnShielded, Signatures.Action.WATCH),
                    "Translation shield", "the client echoes raw keys instead of translating them", false);
            return false;
        }
        int echoed = 0;
        for (String key : keys) {
            String value = result.get(key);
            c.probeResults.put(key, value == null ? "-" : Text.clip(value, 48));
            if (value == null) continue;
            if (value.equals(key)) {
                echoed++;
                continue;
            }
            for (Signatures.Signature sig : signatures.byProbe(key)) {
                String how = key.startsWith(Signatures.KEYBIND_PREFIX)
                        ? "keybind " + key.substring(Signatures.KEYBIND_PREFIX.length()) + " (" + Text.clip(value, 24) + ")"
                        : "translation " + key;
                match(p, d, sig, CheckType.CLIENTMODS, how);
            }
        }
        if (echoed > 0) {
            c.probe = ClientProfile.ProbeState.SHIELDED;
            act(p, d, CheckType.CLIENTMODS, Signatures.Action.parse(s.probeOnShielded, Signatures.Action.WATCH),
                    "Translation shield", "the client echoed " + echoed + " mod keys back raw instead of the fallback", false);
        }
        return true;
    }

    private void finish(Player p, PlayerData d, CommandSender requester) {
        ClientProfile c = d.client;
        if (c.probe == ClientProfile.ProbeState.PENDING) c.probe = ClientProfile.ProbeState.DONE;
        spoofCheck(p, d);
        if (requester != null) report(requester, d);
    }

    // ================================================================== matches and actions

    private void match(Player p, PlayerData d, Signatures.Signature sig, CheckType check, String how) {
        ClientProfile c = d.client;
        if (c.mods.putIfAbsent(sig.name, how) != null) return;
        if (sig.isCheat()) c.cheatSignals++;
        PlayerRecord r = plugin.records().cached(d.uuid);
        if (r != null) {
            synchronized (r) {
                r.mods.put(sig.name, how);
                r.dirty = true;
            }
        }
        act(p, d, check, sig.action, sig.name, how, sig.isCheat());
    }

    /**
     * Applies a signature action.
     *
     * @param what  short name of what was found (signature name)
     * @param how   how it was found
     */
    private void act(Player p, PlayerData d, CheckType check, Signatures.Action action, String what, String how, boolean cheat) {
        if (action == Signatures.Action.ALLOW) return;
        boolean enforce = plugin.violations().active(p, d, check);
        String line = "&e" + d.name + " &7client: &f" + what + " &8(" + Text.sanitize(how, 80) + ")";
        switch (action) {
            case INFO:
                plugin.alerts().staff(line, AlertService.PERM_ALERTS);
                return;
            case WATCH:
                plugin.alerts().staff(line + " &d[watching]", AlertService.PERM_ALERTS);
                if (plugin.settings().clientAutoWatch) plugin.staff().watch(d.uuid, d.name);
                return;
            default:
                break;
        }
        if (!enforce) {
            plugin.alerts().staff(line + " &8[exempt]", AlertService.PERM_ALERTS);
            return;
        }
        plugin.violations().flag(p, d, check, cheat ? 3.0 : 1.5, what + " - " + how);
        Settings s = plugin.settings();
        if (s.clientAutoWatch) plugin.staff().watch(d.uuid, d.name);
        if (action != Signatures.Action.KICK && action != Signatures.Action.BAN) return;
        // automatic punishments follow the same rules as check punishments
        String verb = action == Signatures.Action.BAN ? "banned" : "kicked";
        if (!s.mode.punishes) {
            plugin.alerts().staff("&e" + d.name + " &7would be " + verb + " for &f" + Text.sanitize(what, 40) + " &8(observe mode)",
                    AlertService.PERM_ALERTS);
            return;
        }
        if (action == Signatures.Action.BAN && s.autoban) {
            plugin.punishments().ban("McGuard", d.uuid, d.name, null, s.clientBanMs, "client: " + what, false);
            return;
        }
        if (s.autokick) {
            plugin.punishments().kick(p, s.clientKickMessage.replace("{name}", Text.sanitize(what, 40)), "client: " + what, "McGuard");
            if (action == Signatures.Action.BAN) {
                plugin.alerts().staff("&7" + d.name + " was kicked instead of banned &8(autoban is off)", AlertService.PERM_ALERTS);
            }
        } else {
            plugin.alerts().staff("&e" + d.name + " &7would be " + verb + " for &f" + Text.sanitize(what, 40) + " &8(auto"
                    + (action == Signatures.Action.BAN ? "ban" : "kick") + " is off)", AlertService.PERM_ALERTS);
        }
    }

    // ================================================================== reporting

    /** Sends a client report to {@code to}. */
    public void report(CommandSender to, PlayerData d) {
        ClientProfile c = d.client;
        Msg.header(to, "Client of " + d.name);
        // Values are client-controlled: sanitise them and colour only our own text.
        Msg.kv(to, "Brand", c.brand == null ? Text.color("&cnone")
                : Text.sanitize(c.brand, 64) + (c.brandSource == null ? "" : Text.color(" &8(" + c.brandSource + ")")));
        Msg.kv(to, "Bedrock", Text.yesNo(d.bedrock));
        Msg.kv(to, "Channels", c.channels.size() + (c.channels.isEmpty() ? ""
                : Text.color(" &8") + Text.sanitize(Text.clip(String.join(", ", c.channels), 160), 170)));
        Msg.kv(to, "Probe", c.probe.name().toLowerCase(Locale.ROOT) + Text.color(" &8(") + c.probeRounds + " rounds"
                + (c.probeLatencyMs >= 0 ? ", " + c.probeLatencyMs + " ms" : "") + ")");
        Msg.kv(to, "Spoof", c.spoofSuspected ? Text.color("&c") + Text.sanitize(c.spoofReason, 120) : Text.color("&anone"));
        Msg.kv(to, "Resource pack", c.packStatus);
        Msg.kv(to, "Hack-client signals", c.cheatSignals);
        if (c.mods.isEmpty()) {
            Msg.kv(to, "Detected", Text.color("&anothing"));
        } else {
            for (Map.Entry<String, String> e : c.mods.entrySet()) {
                Signatures.Signature sig = null;
                for (Signatures.Signature s : signatures.all()) {
                    if (s.name.equals(e.getKey())) sig = s;
                }
                String color = sig != null && sig.isCheat() ? "&c" : "&e";
                to.sendMessage(Text.color(" &8- " + color) + Text.sanitize(e.getKey(), 60) + Text.color(" &8- &7")
                        + Text.sanitize(e.getValue(), 120)
                        + (sig == null ? "" : Text.color(" &8[" + sig.category + ", " + sig.action.id() + "]")));
            }
        }
    }

    /** Online players with at least one cheat signature. */
    public List<String> flagged() {
        List<String> out = new ArrayList<>();
        for (PlayerData d : plugin.players().all()) {
            if (d.client.cheatSignals > 0 || d.client.spoofSuspected
                    || d.client.probe == ClientProfile.ProbeState.SHIELDED
                    || d.client.probe == ClientProfile.ProbeState.BLOCKED) {
                out.add(d.name);
            }
        }
        return out;
    }

    /** Re-scans every online player (used by /mcguard client scanall and the rescan timer). */
    public int scanAll(CommandSender requester) {
        int n = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerData d = plugin.players().get(p.getUniqueId());
            if (d == null || d.bedrock) continue;
            UUID id = p.getUniqueId();
            plugin.scheduler().entity(p, () -> {
                Player now = Bukkit.getPlayer(id);
                if (now != null) scan(now, d, null);
            });
            n++;
        }
        if (requester != null) Msg.ok(requester, "Scanning " + n + " players.");
        return n;
    }
}
