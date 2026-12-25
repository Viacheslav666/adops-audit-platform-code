package ru.adops.domain.http.transport;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/** Raw DNS A/AAAA bytes; preserves mapped IPv6 rather than InetAddress's IPv4 coercion. */
public final class PublicAddress {
    private final byte[] bytes;
    public PublicAddress(byte[] bytes) {
        if (bytes == null || (bytes.length != 4 && bytes.length != 16))
            throw new IllegalArgumentException("Expected raw A or AAAA bytes");
        this.bytes = bytes.clone();
    }
    public byte[] bytes() { return bytes.clone(); }
    @Override public boolean equals(Object other) { return other instanceof PublicAddress a && Arrays.equals(bytes, a.bytes); }
    @Override public int hashCode() { return Arrays.hashCode(bytes); }
    @Override public String toString() { return HexFormat.of().formatHex(bytes); }

    /**
     * Conservative allow-list by address class. Blocks all special-purpose ranges listed here,
     * including globally reachable assignments in these ranges. No network lookups.
     */
    public boolean isPublic() {
        int a = u(0), b = u(1), c = u(2);
        if (bytes.length == 4) {
            return !(a == 0 || a == 10 || a == 127 || a >= 224 ||
                (a == 100 && b >= 64 && b <= 127) ||
                (a == 168 && b == 63 && c == 129 && u(3) == 16) || (a == 169 && b == 254) || (a == 172 && b >= 16 && b <= 31) ||
                (a == 192 && b == 0 && (c == 0 || c == 2)) ||
                (a == 192 && b == 31 && c == 196) || (a == 192 && b == 52 && c == 193) ||
                (a == 192 && b == 88 && c == 99) || (a == 192 && b == 168) ||
                (a == 192 && b == 175 && c == 48) ||
                (a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100))) ||
                (a == 203 && b == 0 && c == 113));
        }
        // Only 2000::/3 unicast; includes neither mapped/compatible/NAT64 nor ULA/link-local.
        if ((a & 0xe0) != 0x20) return false;
        // IETF protocol assignments, documentation, 6to4, documentation 3fff::/20.
        if ((a == 0x20 && b == 1 && (c < 2 || (c == 0x0d && u(3) == 0xb8))) ||
            (a == 0x20 && b == 2) ||
            (a == 0x3f && b == 0xff && (c & 0xf0) == 0)) return false;
        return true;
    }
    private int u(int i) { return bytes[i] & 0xff; }

    /** All requested DNS answers must be public, bounded, and nonempty. No fallback or second DNS call. */
    public static PublicAddress choose(List<PublicAddress> all, int maxAnswers) {
        if (all == null || all.isEmpty() || all.size() > maxAnswers || all.stream().anyMatch(a -> a == null || !a.isPublic()))
            throw new IllegalArgumentException("DNS answers not acceptable");
        return all.getFirst();
    }
}
