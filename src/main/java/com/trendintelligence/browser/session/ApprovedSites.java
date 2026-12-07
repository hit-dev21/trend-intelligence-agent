package com.trendintelligence.browser.session;

import com.trendintelligence.browser.NetworkGuard;

import java.net.URI;
import java.util.List;
import java.util.Locale;

/**
 * The configured allowlist of sites a session may show. "example.com" approves example.com and
 * any sub-domain such as www.example.com, but not example.com.evil.net or notexample.com.
 */
final class ApprovedSites {

    private final List<String> domains;

    ApprovedSites(List<String> configuredDomains) {
        this.domains = configuredDomains.stream()
                .map(domain -> domain.strip().toLowerCase(Locale.ROOT))
                .map(domain -> domain.startsWith(".") ? domain.substring(1) : domain)
                .map(ApprovedSites::withoutTrailingDot)
                .filter(domain -> !domain.isEmpty())
                .distinct()
                .toList();
    }

    boolean isEmpty() {
        return domains.isEmpty();
    }

    /** True for http(s) URLs whose host is an approved domain or a sub-domain of one. */
    boolean isApprovedUrl(String url) {
        if (url == null) {
            return false;
        }
        String origin = NetworkGuard.originOf(url);
        if (origin == null) {
            return false;
        }
        String host;
        try {
            host = URI.create(origin).getHost();
        } catch (IllegalArgumentException e) {
            return false;
        }
        return host != null && isApprovedHost(host);
    }

    boolean isApprovedHost(String host) {
        String normalized = withoutTrailingDot(host.toLowerCase(Locale.ROOT));
        return domains.stream().anyMatch(domain -> normalized.equals(domain) || normalized.endsWith("." + domain));
    }

    private static String withoutTrailingDot(String value) {
        return value.endsWith(".") ? value.substring(0, value.length() - 1) : value;
    }
}
