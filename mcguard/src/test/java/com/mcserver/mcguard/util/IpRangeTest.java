package com.mcserver.mcguard.util;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IpRangeTest {

    private static InetAddress addr(String ip) throws UnknownHostException {
        return InetAddress.getByName(ip);
    }

    @Test
    void loopbackAndWildcardAreShared() {
        assertTrue(IpRange.isShared("127.0.0.1"));
        assertTrue(IpRange.isShared("127.4.5.6"));
        assertTrue(IpRange.isShared("/127.0.0.1"));
        assertTrue(IpRange.isShared("::1"));
        assertTrue(IpRange.isShared("0:0:0:0:0:0:0:1"));
        assertTrue(IpRange.isShared("0.0.0.0"));
        assertFalse(IpRange.isShared("203.0.113.5"));
        assertFalse(IpRange.isShared("10.0.0.1"));
        assertFalse(IpRange.isShared(null));
    }

    @Test
    void cidrRangesMatch() throws UnknownHostException {
        IpRange r = IpRange.parse("10.1.0.0/16");
        assertNotNull(r);
        assertTrue(r.contains(addr("10.1.200.3")));
        assertFalse(r.contains(addr("10.2.0.1")));
        IpRange single = IpRange.parse("203.0.113.7");
        assertNotNull(single);
        assertTrue(single.contains(addr("203.0.113.7")));
        assertFalse(single.contains(addr("203.0.113.8")));
        IpRange v6 = IpRange.parse("2001:db8::/32");
        assertNotNull(v6);
        assertTrue(v6.contains(addr("2001:db8:1::5")));
    }

    @Test
    void rangesThatWouldBlockAProxyAreRecognised() {
        assertTrue(IpRange.parse("127.0.0.1").coversLoopback());
        assertTrue(IpRange.parse("127.0.0.0/8").coversLoopback());
        assertTrue(IpRange.parse("0.0.0.0/0").coversLoopback());
        assertTrue(IpRange.parse("::1").coversLoopback());
        assertFalse(IpRange.parse("10.0.0.0/8").coversLoopback());
    }

    @Test
    void rejectsHostnamesAndGarbage() {
        assertNull(IpRange.parse("example.com"));
        assertNull(IpRange.parse("300.1.1.1"));
        assertNull(IpRange.parse("1.2.3.4/40"));
        assertNull(IpRange.parse(""));
    }
}
