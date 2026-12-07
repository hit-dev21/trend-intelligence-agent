package com.trendintelligence.browser.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ApprovedSitesTest {

    private final ApprovedSites sites = new ApprovedSites(List.of(" Example.com ", ".partner.org.", ""));

    @ParameterizedTest
    @ValueSource(strings = {
            "https://example.com/",
            "https://www.example.com/path?q=1",
            "http://EXAMPLE.COM:8443/login",
            "https://example.com./",
            "https://login.partner.org/"})
    void approvesConfiguredDomainsAndTheirSubDomains(String url) {
        assertThat(sites.isApprovedUrl(url)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://example.com.evil.net/",
            "https://notexample.com/",
            "https://evil.net/?next=https://example.com/",
            "https://example.com@evil.net/",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "about:blank",
            "not a url"})
    void rejectsEverythingElse(String url) {
        assertThat(sites.isApprovedUrl(url)).isFalse();
    }

    @Test
    void nullIsNotApproved() {
        assertThat(sites.isApprovedUrl(null)).isFalse();
    }

    @Test
    void blankConfigurationIsEmpty() {
        assertThat(new ApprovedSites(List.of(" ", "")).isEmpty()).isTrue();
        assertThat(sites.isEmpty()).isFalse();
    }
}
