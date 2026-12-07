package com.trendintelligence.browser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UrlSafetyValidatorTest {

    private static InetAddress ip(String literal) {
        try {
            return InetAddress.getByName(literal); // literals are parsed, not looked up in DNS
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** Resolves every host to one public address, so tests never touch real DNS. */
    private final UrlSafetyValidator publicDns =
            new UrlSafetyValidator(host -> new InetAddress[] {ip("93.184.215.14")});

    @Test
    void acceptsPublicHttpsAndHttpUrls() {
        assertThat(publicDns.validate("https://example.com/path?q=1")).isEqualTo(URI.create("https://example.com/path?q=1"));
        assertThat(publicDns.validate("  http://example.com  ")).isEqualTo(URI.create("http://example.com"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "file:///etc/passwd",
            "javascript:alert(1)",
            "ftp://example.com/file",
            "data:text/html,<h1>hi</h1>",
            "gopher://example.com",
            "ws://example.com/socket",
            "chrome://settings"})
    void rejectsUnsupportedSchemes(String url) {
        assertThatThrownBy(() -> publicDns.validate(url)).isInstanceOf(UrlNotAllowedException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"not a url", "example.com", "http://", "http:///path", "http://exa mple.com", "   "})
    void rejectsMalformedUrls(String url) {
        assertThatThrownBy(() -> publicDns.validate(url)).isInstanceOf(UrlNotAllowedException.class);
    }

    @Test
    void rejectsNull() {
        assertThatThrownBy(() -> publicDns.validate(null)).isInstanceOf(UrlNotAllowedException.class);
    }

    @Test
    void rejectsEmbeddedCredentials() {
        assertThatThrownBy(() -> publicDns.validate("https://user:secret@example.com"))
                .isInstanceOf(UrlNotAllowedException.class)
                .hasMessageContaining("credentials");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://127.0.0.1/",
            "http://127.0.0.1:8080/api/health",
            "http://localhost/",
            "http://10.1.2.3/",
            "http://172.16.0.1/",
            "http://172.31.255.255/",
            "http://192.168.1.1/",
            "http://169.254.169.254/latest/meta-data/",
            "http://0.0.0.0/",
            "http://100.64.0.1/",
            "http://224.0.0.1/",
            "http://255.255.255.255/",
            "http://[::1]/",
            "http://[::]/",
            "http://[fc00::1]/",
            "http://[fd12:3456::1]/",
            "http://[fe80::1]/",
            "http://[::ffff:127.0.0.1]/",
            "http://[::ffff:169.254.169.254]/",
            "http://[64:ff9b::a00:1]/",
            "http://[2002:7f00:1::]/"})
    void rejectsNonPublicAddresses(String url) {
        // Real resolver: IP literals and "localhost" are answered locally without a DNS query.
        assertThatThrownBy(() -> new UrlSafetyValidator().validate(url))
                .isInstanceOf(UrlNotAllowedException.class);
    }

    @Test
    void rejectsHostNameThatResolvesToPrivateAddress() {
        UrlSafetyValidator validator = new UrlSafetyValidator(host -> new InetAddress[] {ip("10.0.0.5")});

        assertThatThrownBy(() -> validator.validate("https://internal.attacker.example"))
                .isInstanceOf(UrlNotAllowedException.class)
                .hasMessageContaining("non-public");
    }

    @Test
    void rejectsHostWhenAnyResolvedAddressIsPrivate() {
        UrlSafetyValidator validator = new UrlSafetyValidator(
                host -> new InetAddress[] {ip("93.184.215.14"), ip("127.0.0.1")});

        assertThatThrownBy(() -> validator.validate("https://mixed.example"))
                .isInstanceOf(UrlNotAllowedException.class);
    }

    @Test
    void rejectsUnresolvableHost() {
        UrlSafetyValidator validator = new UrlSafetyValidator(host -> {
            throw new UnknownHostException(host);
        });

        assertThatThrownBy(() -> validator.validate("https://no-such-host.example"))
                .isInstanceOf(UrlNotAllowedException.class)
                .hasMessageContaining("could not be resolved");
    }

    @Test
    void publicAddressesAreAllowed() {
        assertThat(UrlSafetyValidator.isPublic(ip("93.184.215.14"))).isTrue();
        assertThat(UrlSafetyValidator.isPublic(ip("8.8.8.8"))).isTrue();
        assertThat(UrlSafetyValidator.isPublic(ip("2606:4700:4700::1111"))).isTrue();
        assertThat(UrlSafetyValidator.isPublic(ip("172.32.0.1"))).isTrue(); // just outside 172.16.0.0/12
    }
}
