package com.mcserver.mcguard.network;

import com.mcserver.mcguard.McGuardTestBase;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Live bot-attack / DDoS detection at the login stage. */
class AttackMonitorTest extends McGuardTestBase {

    private static InetAddress addr(String ip) {
        try {
            return InetAddress.getByName(ip);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    private AttackMonitor.Decision login(String ip, String name, boolean known) {
        return plugin.attack().onPreLogin(addr(ip), ip, name, UUID.randomUUID(), known, false, known ? 80 : 55);
    }

    @Test
    void joinFloodSwitchesToAttackModeMidAttack() {
        String[] names = {"Kestrel", "Marlow", "Quinby", "Thorne", "Wyatt", "Lorcan", "Bramble", "Cedric",
                "Dashel", "Everly", "Fenwick", "Gideon", "Harlow", "Ignatius", "Jasper", "Kipling", "Leander", "Mercer"};
        for (int i = 0; i < names.length; i++) {
            assertTrue(login("203.0.113." + (i + 1), names[i], false).allowed, "before the attack is detected");
        }
        ticks(25); // the monitor evaluates once per second
        assertEquals(AttackMonitor.State.ATTACK, plugin.attack().state());
        assertNotNull(plugin.attack().current());

        AttackMonitor.Decision stranger = login("198.51.100.7", "Newcomer", false);
        assertFalse(stranger.allowed, "unknown players are refused while under attack");
        AttackMonitor.Decision regular = login("198.51.100.8", "Regular", true);
        assertTrue(regular.allowed, "known players still get in: " + regular.reason);
        assertTrue(plugin.attack().current().refused.get() >= 1);

        assertTrue(console("mcguard attack end"));
        assertEquals(AttackMonitor.State.CALM, plugin.attack().state());
        assertEquals(0, plugin.errors());
    }

    @Test
    void floodFromOneAddressIsFirewalled() {
        String ip = "203.0.113.50";
        for (int i = 0; i < 6; i++) login(ip, "Alt" + i + "x", false);
        assertNotNull(plugin.firewall().match(addr(ip)), "the flooding address is blocked");
        assertFalse(login(ip, "AnotherAlt", false).allowed);
    }

    @Test
    void proxyLoopbackAddressIsNeverRateLimited() {
        String ip = "127.0.0.1";
        for (int i = 0; i < 10; i++) {
            AttackMonitor.Decision d = login(ip, "Proxied" + i, false);
            assertTrue(d.allowed, "player " + i + " behind the proxy: " + d.reason);
        }
        assertNull(plugin.firewall().match(addr(ip)));
    }

    @Test
    void configuredBotNamesAreRefused() {
        assertFalse(login("203.0.113.9", "MCSTORM_1234", false).allowed);
        assertFalse(login("203.0.113.10", "bot_88231", false).allowed);
        assertTrue(login("203.0.113.11", "Botanist", false).allowed);
    }

    @Test
    void lockdownOnlyAdmitsKnownPlayers() {
        assertTrue(console("mcguard lockdown on"));
        assertFalse(login("203.0.113.20", "Visitor", false).allowed);
        assertTrue(login("203.0.113.21", "Veteran", true).allowed);
        assertTrue(console("mcguard lockdown off"));
        assertTrue(login("203.0.113.22", "Visitor2", false).allowed);
    }

    @Test
    void simulatedAttackIsDetected() {
        assertTrue(console("mcguard attack simulate 40"));
        ticks(25);
        assertEquals(AttackMonitor.State.ATTACK, plugin.attack().state());
    }
}
