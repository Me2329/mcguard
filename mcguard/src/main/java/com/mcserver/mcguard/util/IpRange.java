package com.mcserver.mcguard.util;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * An IPv4/IPv6 address or CIDR block ("1.2.3.4", "10.0.0.0/8", "2001:db8::/32").
 * Parsing never performs DNS lookups: only literal addresses are accepted.
 */
public final class IpRange {

    private final byte[] network;
    private final int prefix;
    private final String text;

    private IpRange(byte[] network, int prefix, String text) {
        this.network = network;
        this.prefix = prefix;
        this.text = text;
    }

    /** @return the parsed range, or {@code null} when the text is not a literal IP/CIDR. */
    /**
     * True for loopback and wildcard addresses (127.x, ::1, 0.0.0.0, ::). Behind a
     * proxy without IP forwarding every player shows up with one of these, so
     * they must never be IP-banned, firewalled or counted per address.
     */
    public static boolean isShared(String ip) {
        if (ip == null) return false;
        String v = ip.trim().toLowerCase(java.util.Locale.ROOT);
        if (v.startsWith("/")) v = v.substring(1);
        int pct = v.indexOf('%');
        if (pct >= 0) v = v.substring(0, pct);
        if (v.startsWith("[") && v.endsWith("]")) v = v.substring(1, v.length() - 1);
        if (v.startsWith("::ffff:")) v = v.substring(7);
        return v.startsWith("127.") || v.equals("0.0.0.0") || v.equals("::1") || v.equals("::")
                || v.equals("0:0:0:0:0:0:0:1") || v.equals("0:0:0:0:0:0:0:0") || v.equals("localhost");
    }

    public static IpRange parse(String input) {
        if (input == null) return null;
        String s = input.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return null;
        String addr = s;
        int prefix = -1;
        int slash = s.indexOf('/');
        if (slash >= 0) {
            addr = s.substring(0, slash);
            try {
                prefix = Integer.parseInt(s.substring(slash + 1));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (!isLiteral(addr)) return null;
        byte[] bytes;
        try {
            bytes = InetAddress.getByName(addr).getAddress();
        } catch (UnknownHostException | SecurityException e) {
            return null;
        }
        int max = bytes.length * 8;
        if (prefix < 0) prefix = max;
        if (prefix > max) return null;
        byte[] masked = mask(bytes, prefix);
        String text = prefix == max ? addr : addr + "/" + prefix;
        return new IpRange(masked, prefix, text);
    }

    /** Literal IPv4 (digits and dots) or IPv6 (hex, colons, optional dots). */
    private static boolean isLiteral(String s) {
        if (s.isEmpty()) return false;
        boolean colon = s.indexOf(':') >= 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = Character.isDigit(c) || c == '.' || (colon && (c == ':' || (c >= 'a' && c <= 'f')));
            if (!ok) return false;
        }
        if (!colon) {
            String[] parts = s.split("\\.", -1);
            if (parts.length != 4) return false;
            for (String p : parts) {
                if (p.isEmpty() || p.length() > 3) return false;
                int v = Integer.parseInt(p);
                if (v > 255) return false;
            }
        }
        return true;
    }

    private static byte[] mask(byte[] bytes, int prefix) {
        byte[] out = bytes.clone();
        for (int i = 0; i < out.length; i++) {
            int bitsHere = Math.max(0, Math.min(8, prefix - i * 8));
            int m = bitsHere == 0 ? 0 : (0xFF << (8 - bitsHere)) & 0xFF;
            out[i] = (byte) (out[i] & m);
        }
        return out;
    }

    public boolean contains(InetAddress address) {
        if (address == null) return false;
        byte[] a = address.getAddress();
        if (a.length != network.length) return false;
        byte[] masked = mask(a, prefix);
        return java.util.Arrays.equals(masked, network);
    }

    /** True when the range includes 127.0.0.1 / ::1 (what players behind a non-forwarding proxy appear as). */
    public boolean coversLoopback() {
        byte[] probe = new byte[network.length];
        if (network.length == 4) {
            probe[0] = 127;
            probe[3] = 1;
        } else {
            probe[probe.length - 1] = 1;
        }
        return java.util.Arrays.equals(mask(probe, prefix), network);
    }

    public boolean isSingleAddress() {
        return prefix == network.length * 8;
    }

    public String text() {
        return text;
    }

    @Override
    public String toString() {
        return text;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof IpRange)) return false;
        IpRange other = (IpRange) o;
        return prefix == other.prefix && java.util.Arrays.equals(network, other.network);
    }

    @Override
    public int hashCode() {
        return 31 * java.util.Arrays.hashCode(network) + prefix;
    }
}
