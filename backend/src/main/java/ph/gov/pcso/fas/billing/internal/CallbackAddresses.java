package ph.gov.pcso.fas.billing.internal;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Pattern;

/**
 * The per-gateway allow-list of callback addresses (TOR 1.21): a comma-separated list of IPv4 or IPv6 addresses or CIDR
 * ranges, e.g. {@code 203.0.113.0/24, 2001:db8::/32}. Only literal addresses are compared (never a DNS lookup).
 */
final class CallbackAddresses {

    private static final Pattern LITERAL = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}|[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*");

    private CallbackAddresses() {
    }

    static boolean allowed(String remote, String list) {
        if (remote == null || list == null) {
            return false;
        }
        var address = parse(remote.trim());
        if (address == null) {
            return false;
        }
        for (var entry : list.split(",")) {
            var e = entry.trim();
            if (e.isEmpty()) {
                continue;
            }
            var slash = e.indexOf('/');
            var net = parse(slash < 0 ? e : e.substring(0, slash));
            if (net == null || net.length != address.length) {
                continue;
            }
            int bits;
            try {
                bits = slash < 0 ? net.length * 8 : Integer.parseInt(e.substring(slash + 1));
            } catch (NumberFormatException ex) {
                continue;
            }
            if (bits < 0 || bits > net.length * 8) {
                continue;
            }
            if (prefixMatches(address, net, bits)) {
                return true;
            }
        }
        return false;
    }

    private static boolean prefixMatches(byte[] a, byte[] net, int bits) {
        int full = bits / 8;
        for (int i = 0; i < full; i++) {
            if (a[i] != net[i]) {
                return false;
            }
        }
        int rest = bits % 8;
        if (rest == 0) {
            return true;
        }
        int mask = (0xFF << (8 - rest)) & 0xFF;
        return (a[full] & mask) == (net[full] & mask);
    }

    private static boolean isV4Mapped(byte[] b) {
        for (int i = 0; i < 10; i++) {
            if (b[i] != 0) {
                return false;
            }
        }
        return b[10] == (byte) 0xFF && b[11] == (byte) 0xFF;
    }

    /** The address bytes of a literal IP address; IPv4-mapped IPv6 addresses compare as IPv4. Null if not a literal. */
    private static byte[] parse(String s) {
        if (s.isEmpty() || !LITERAL.matcher(s).matches()) {
            return null;
        }
        try {
            var bytes = InetAddress.getByName(s).getAddress();
            if (bytes.length == 16 && isV4Mapped(bytes)) {
                return java.util.Arrays.copyOfRange(bytes, 12, 16);
            }
            return bytes;
        } catch (UnknownHostException e) {
            return null;
        }
    }
}
