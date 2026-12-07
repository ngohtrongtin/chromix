package io.github.chromix.core;

import okhttp3.Dns;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** DNS guard blocking SSRF to loopback, RFC 1918, link-local, metadata, and DNS-rebinding targets. */
public final class SafeNetworkDns implements Dns {
    public static final SafeNetworkDns PUBLIC_ONLY = new SafeNetworkDns(false);
    public static final SafeNetworkDns NO_DNS_REBINDING = new SafeNetworkDns(true);

    private final boolean allowDirectPrivateLiteral;

    private SafeNetworkDns(boolean allowDirectPrivateLiteral) {
        this.allowDirectPrivateLiteral = allowDirectPrivateLiteral;
    }

    @Override
    public List<InetAddress> lookup(String hostname) throws UnknownHostException {
        if (hostname == null || hostname.isEmpty()) {
            throw new UnknownHostException("Empty host");
        }
        List<InetAddress> resolved = Dns.SYSTEM.lookup(hostname);
        return filterAddresses(hostname, resolved, allowDirectPrivateLiteral);
    }

    public static List<InetAddress> filterAddresses(
            String hostname,
            List<InetAddress> resolved,
            boolean allowDirectPrivateLiteral) throws UnknownHostException {
        if (resolved == null || resolved.isEmpty()) {
            throw new UnknownHostException("No addresses resolved for " + hostname);
        }
        boolean direct = allowDirectPrivateLiteral && isDirectLoopbackOrIpLiteral(hostname);
        List<InetAddress> allowed = new ArrayList<>(resolved.size());
        for (InetAddress addr : resolved) {
            if (isBlockedAddress(addr) && !direct) {
                throw new UnknownHostException("Blocked non-public address for " + hostname);
            }
            allowed.add(addr);
        }
        return allowed;
    }

    public static boolean isPrivateOrLoopbackHost(String host) {
        if (host == null || host.isEmpty()) return false;
        String h = stripBracketsAndDot(host).toLowerCase(Locale.ROOT);
        if (h.equals("localhost") || h.endsWith(".localhost") || h.endsWith(".local")) {
            return true;
        }
        if (isIpLiteral(h)) {
            try {
                return isBlockedAddress(InetAddress.getByName(h));
            } catch (UnknownHostException ignored) {
                return true;
            }
        }
        return false;
    }

    public static boolean isDirectLoopbackOrIpLiteral(String host) {
        if (host == null || host.isEmpty()) return false;
        String h = stripBracketsAndDot(host).toLowerCase(Locale.ROOT);
        return h.equals("localhost") || h.endsWith(".localhost") || isIpLiteral(h);
    }

    public static boolean isBlockedAddress(InetAddress address) {
        if (address == null) return true;
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] raw = address.getAddress();
        if (raw.length == 4) {
            return isBlockedIpv4(raw);
        }
        if (raw.length == 16) {
            // IPv4-mapped IPv6 (::ffff:a.b.c.d) or IPv4-compatible IPv6 (::a.b.c.d)
            if (hasIpv4Prefix(raw, false) || hasIpv4Prefix(raw, true)) {
                byte[] v4 = new byte[]{raw[12], raw[13], raw[14], raw[15]};
                if (isBlockedIpv4(v4)) return true;
                try {
                    InetAddress mapped = InetAddress.getByAddress(v4);
                    if (mapped instanceof Inet4Address && isBlockedAddress(mapped)) return true;
                } catch (UnknownHostException ignored) {
                    return true;
                }
            }
            // Unique Local IPv6 Unicast (fc00::/7)
            return (raw[0] & 0xFE) == 0xFC;
        }
        return false;
    }

    private static boolean hasIpv4Prefix(byte[] b, boolean mapped) {
        for (int i = 0; i < 10; i++) {
            if (b[i] != 0) return false;
        }
        if (mapped) {
            return b[10] == (byte) 0xFF && b[11] == (byte) 0xFF;
        }
        return b[10] == 0 && b[11] == 0;
    }

    private static boolean isBlockedIpv4(byte[] b) {
        int b0 = b[0] & 0xFF;
        int b1 = b[1] & 0xFF;
        int b2 = b[2] & 0xFF;
        if (b0 == 0 || b0 == 10 || b0 == 127) return true;
        if (b0 == 100 && b1 >= 64 && b1 <= 127) return true;   // CGNAT 100.64.0.0/10
        if (b0 == 169 && b1 == 254) return true;                // Link-local / metadata
        if (b0 == 172 && b1 >= 16 && b1 <= 31) return true;     // RFC 1918
        if (b0 == 192 && b1 == 0 && b2 == 0) return true;       // 192.0.0.0/24
        if (b0 == 192 && b1 == 168) return true;                // RFC 1918
        if (b0 == 198 && (b1 == 18 || b1 == 19)) return true;   // Benchmarking 198.18.0.0/15
        return b0 >= 224;                                       // Multicast & reserved
    }

    private static String stripBracketsAndDot(String host) {
        String h = host.trim();
        if (h.startsWith("[") && h.endsWith("]") && h.length() > 2) {
            h = h.substring(1, h.length() - 1);
        }
        while (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        return h;
    }

    private static boolean isIpLiteral(String host) {
        if (host.contains(":")) return true;
        return host.matches("(?:\\d{1,3}\\.){3}\\d{1,3}") || host.matches("(?:0x[0-9a-f]+|\\d+)(?:\\.(?:0x[0-9a-f]+|\\d+))*");
    }
}
