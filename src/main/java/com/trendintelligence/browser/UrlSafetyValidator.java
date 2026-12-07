package com.trendintelligence.browser;

import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * SSRF guard: allows only http/https URLs whose host resolves exclusively to public IP addresses.
 * Used for the URL the client sends and, through {@link NetworkGuard}, for every request the page makes.
 */
@Component
public class UrlSafetyValidator {

    /** Resolves a host name to its IP addresses; replaceable in tests. */
    @FunctionalInterface
    interface HostResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private static final Set<String> ALLOWED_SCHEMES = Set.of("http", "https");

    /** IPv4 ranges that are not publicly routable (RFC 6890 special-purpose registry and friends). */
    private static final List<Ipv4Range> BLOCKED_IPV4_RANGES = List.of(
            new Ipv4Range("0.0.0.0", 8),        // "this" network
            new Ipv4Range("10.0.0.0", 8),       // private
            new Ipv4Range("100.64.0.0", 10),    // carrier-grade NAT
            new Ipv4Range("127.0.0.0", 8),      // loopback
            new Ipv4Range("169.254.0.0", 16),   // link-local, incl. cloud metadata 169.254.169.254
            new Ipv4Range("172.16.0.0", 12),    // private
            new Ipv4Range("192.0.0.0", 24),     // IETF protocol assignments
            new Ipv4Range("192.0.2.0", 24),     // documentation
            new Ipv4Range("192.168.0.0", 16),   // private
            new Ipv4Range("198.18.0.0", 15),    // benchmarking
            new Ipv4Range("198.51.100.0", 24),  // documentation
            new Ipv4Range("203.0.113.0", 24),   // documentation
            new Ipv4Range("224.0.0.0", 4),      // multicast
            new Ipv4Range("240.0.0.0", 4));     // reserved, incl. broadcast

    private final HostResolver resolver;

    public UrlSafetyValidator() {
        this(InetAddress::getAllByName);
    }

    UrlSafetyValidator(HostResolver resolver) {
        this.resolver = resolver;
    }

    /**
     * Checks the URL and returns it parsed.
     *
     * @throws UrlNotAllowedException if the URL is malformed, not http/https, carries credentials,
     *                                cannot be resolved, or resolves to any non-public address
     */
    public URI validate(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new UrlNotAllowedException("URL is required");
        }
        URI uri;
        try {
            uri = new URI(rawUrl.strip());
        } catch (URISyntaxException e) {
            throw new UrlNotAllowedException("URL is malformed");
        }

        String scheme = uri.getScheme();
        if (scheme == null || !ALLOWED_SCHEMES.contains(scheme.toLowerCase(Locale.ROOT))) {
            throw new UrlNotAllowedException("Only http and https URLs are allowed");
        }
        if (uri.getRawUserInfo() != null) {
            throw new UrlNotAllowedException("URLs containing credentials are not allowed");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new UrlNotAllowedException("URL must contain a valid host");
        }

        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(host);
        } catch (UnknownHostException e) {
            throw new UrlNotAllowedException("URL host could not be resolved");
        }
        if (addresses == null || addresses.length == 0) {
            throw new UrlNotAllowedException("URL host could not be resolved");
        }
        // Every address must be public: a host with one public and one private record is rejected.
        for (InetAddress address : addresses) {
            if (!isPublic(address)) {
                throw new UrlNotAllowedException("URL points to a non-public address");
            }
        }
        return uri;
    }

    static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address) {
            return isPublicIpv4(bytes, 0);
        }
        // IPv6. IPv4-mapped addresses (::ffff:a.b.c.d) are already converted to Inet4Address by Java.
        if ((bytes[0] & 0xFE) == 0xFC) {
            return false; // fc00::/7 unique local
        }
        if (startsWithZeros(bytes, 12)) {
            return isPublicIpv4(bytes, 12); // ::a.b.c.d IPv4-compatible
        }
        if (bytes[0] == 0x00 && bytes[1] == 0x64 && (bytes[2] & 0xFF) == 0xFF && (bytes[3] & 0xFF) == 0x9B
                && startsWithZeros(bytes, 12, 4)) {
            return isPublicIpv4(bytes, 12); // 64:ff9b::/96 NAT64
        }
        if (bytes[0] == 0x20 && bytes[1] == 0x02) {
            return isPublicIpv4(bytes, 2); // 2002::/16 6to4 embeds an IPv4 address
        }
        return true;
    }

    private static boolean isPublicIpv4(byte[] bytes, int offset) {
        int value = ((bytes[offset] & 0xFF) << 24) | ((bytes[offset + 1] & 0xFF) << 16)
                | ((bytes[offset + 2] & 0xFF) << 8) | (bytes[offset + 3] & 0xFF);
        return BLOCKED_IPV4_RANGES.stream().noneMatch(range -> range.contains(value));
    }

    private static boolean startsWithZeros(byte[] bytes, int length) {
        return startsWithZeros(bytes, length, 0);
    }

    private static boolean startsWithZeros(byte[] bytes, int end, int start) {
        for (int i = start; i < end; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return true;
    }

    private record Ipv4Range(int network, int mask) {

        Ipv4Range(String network, int prefixLength) {
            this(toInt(network), prefixLength == 0 ? 0 : -1 << (32 - prefixLength));
        }

        boolean contains(int address) {
            return (address & mask) == (network & mask);
        }

        private static int toInt(String dotted) {
            String[] parts = dotted.split("\\.");
            return (Integer.parseInt(parts[0]) << 24) | (Integer.parseInt(parts[1]) << 16)
                    | (Integer.parseInt(parts[2]) << 8) | Integer.parseInt(parts[3]);
        }
    }
}
