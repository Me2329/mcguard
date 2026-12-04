package com.mcserver.mcguard.network;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.data.PlayerRecord;
import com.mcserver.mcguard.data.Trust;
import com.mcserver.mcguard.util.Durations;
import com.mcserver.mcguard.util.IpRange;
import com.mcserver.mcguard.util.Text;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.server.ServerListPingEvent;

import java.net.InetAddress;
import java.util.UUID;

/**
 * First line of defence, on the async login thread: firewall, bans, attack
 * mode, lockdown, per-IP limits. Runs at LOWEST so floods are refused before
 * other plugins spend any work on them.
 */
public final class LoginGuard implements Listener {

    private final McGuardPlugin plugin;

    public LoginGuard(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        if (e.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        InetAddress address = e.getAddress();
        String ip = address == null ? "?" : address.getHostAddress();
        String name = e.getName();
        UUID uuid = e.getUniqueId();

        Firewall.Rule rule = address == null ? null : plugin.firewall().match(address);
        if (rule != null) {
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED,
                    Text.color("&cConnection refused.\n&7" + (rule.reason.isEmpty() ? "Your address is blocked." : rule.reason)));
            return;
        }
        // a loopback address is the proxy, shared by everyone: never match IP bans on it
        BanStore.Ban ban = plugin.bans().find(uuid, name, IpRange.isShared(ip) ? null : ip);
        if (ban != null) {
            long now = System.currentTimeMillis();
            String msg = Text.color(plugin.settings().banMessage)
                    .replace("{reason}", Text.sanitize(ban.reason, 200))
                    .replace("{expires}", ban.expires == Durations.PERMANENT ? "never" : Durations.format(ban.expires - now))
                    .replace("{by}", Text.sanitize(ban.by, 48));
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, msg);
            return;
        }
        boolean known = plugin.records().known(uuid);
        PlayerRecord record = known ? plugin.records().loadOrCreate(uuid, name) : null;
        boolean verified = false;
        int trust = 55;
        if (record != null) {
            synchronized (record) {
                verified = record.verified;
            }
            trust = Trust.compute(null, record, System.currentTimeMillis());
        }
        AttackMonitor.Decision decision = plugin.attack().onPreLogin(address, ip, name, uuid, known, verified, trust);
        if (!decision.allowed) {
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Text.color(decision.message));
            if (plugin.settings().debug) plugin.getLogger().info("Refused " + name + " (" + ip + "): " + decision.reason);
            return;
        }
        if (record == null) plugin.records().loadOrCreate(uuid, name);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPing(ServerListPingEvent e) {
        plugin.attack().onPing(e.getAddress());
    }
}
