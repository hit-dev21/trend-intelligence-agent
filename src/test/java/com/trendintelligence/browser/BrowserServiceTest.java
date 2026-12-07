package com.trendintelligence.browser;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Drives a real headless Chromium against local test servers (no internet, no third-party sites).
 * Requires the Playwright Chromium build: ./gradlew installPlaywrightBrowsers
 */
class BrowserServiceTest {

    /** Stands in for "a permitted public site": a local server the validator is told to allow. */
    private HttpServer site;
    /** Stands in for an internal service that must never be reached. */
    private HttpServer internal;
    private final AtomicInteger internalHits = new AtomicInteger();
    private ExecutorService executor;
    private String siteOrigin;
    private String internalOrigin;

    @BeforeEach
    void startServers() throws IOException {
        executor = Executors.newCachedThreadPool();
        internal = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        internal.createContext("/", exchange -> {
            internalHits.incrementAndGet();
            respond(exchange, 200, "text/plain", "internal secret");
        });
        internal.setExecutor(executor);
        internal.start();
        internalOrigin = "http://localhost:" + internal.getAddress().getPort();

        site = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        site.createContext("/page", exchange -> respond(exchange, 200, "text/html",
                "<html><head><title>Test Page</title></head><body><h1>Hello</h1><p>Visible text</p>"
                        + "<p style=\"display:none\">Hidden text</p></body></html>"));
        site.createContext("/long", exchange -> respond(exchange, 200, "text/html",
                "<html><body>" + "x".repeat(5_000) + "</body></html>"));
        site.createContext("/redirect", exchange -> redirect(exchange, "/page"));
        site.createContext("/redirect-internal", exchange -> redirect(exchange, internalOrigin + "/secret"));
        site.createContext("/fetch-internal", exchange -> respond(exchange, 200, "text/html",
                "<html><head><title>Fetcher</title></head><body>loaded"
                        + "<script>fetch('" + internalOrigin + "/secret').catch(() => {});</script>"
                        + "<script src=\"" + internalOrigin + "/x.js\"></script></body></html>"));
        site.createContext("/slow", exchange -> {
            try {
                Thread.sleep(4_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, 200, "text/html", "<html><body>too late</body></html>");
        });
        site.setExecutor(executor);
        site.start();
        siteOrigin = "http://127.0.0.1:" + site.getAddress().getPort();
    }

    @AfterEach
    void stopServers() {
        site.stop(0);
        internal.stop(0);
        executor.shutdownNow();
    }

    private BrowserService service(Duration timeout, int maxContentLength, String... allowedOrigins) {
        return new BrowserService(new AllowListValidator(Set.of(allowedOrigins)),
                new BrowserProperties(timeout, maxContentLength, 2));
    }

    private BrowserService service() {
        return service(Duration.ofSeconds(15), 20_000, siteOrigin);
    }

    @Test
    void extractsTitleFinalUrlAndVisibleText() {
        BrowserResponse response = service().inspect(siteOrigin + "/page");

        assertThat(response.title()).isEqualTo("Test Page");
        assertThat(response.url()).isEqualTo(siteOrigin + "/page");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.content()).contains("Hello", "Visible text").doesNotContain("Hidden text");
        assertThat(response.truncated()).isFalse();
    }

    @Test
    void followsRedirectToAnAllowedAddressAndReportsFinalUrl() {
        BrowserResponse response = service().inspect(siteOrigin + "/redirect");

        assertThat(response.url()).isEqualTo(siteOrigin + "/page");
        assertThat(response.title()).isEqualTo("Test Page");
    }

    @Test
    void blocksRedirectToANonPublicAddress() {
        assertThatThrownBy(() -> service().inspect(siteOrigin + "/redirect-internal"))
                .isInstanceOf(UrlNotAllowedException.class);
        assertThat(internalHits).hasValue(0);
    }

    @Test
    void blocksRequestsThePageMakesToNonPublicAddresses() {
        BrowserResponse response = service().inspect(siteOrigin + "/fetch-internal");

        assertThat(response.title()).isEqualTo("Fetcher");
        assertThat(internalHits).hasValue(0);
    }

    @Test
    void truncatesLongContent() {
        BrowserResponse response = service(Duration.ofSeconds(15), 1_000, siteOrigin).inspect(siteOrigin + "/long");

        assertThat(response.content()).hasSize(1_000);
        assertThat(response.truncated()).isTrue();
    }

    @Test
    void slowPageFailsWithTimeout() {
        BrowserService service = service(Duration.ofSeconds(1), 20_000, siteOrigin);

        assertThatThrownBy(() -> service.inspect(siteOrigin + "/slow"))
                .isInstanceOfSatisfying(BrowserException.class,
                        e -> assertThat(e.reason()).isEqualTo(BrowserException.Reason.TIMEOUT));
    }

    @Test
    void unreachableServerFailsWithPageLoadFailed() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        String closedOrigin = "http://127.0.0.1:" + closedPort;

        assertThatThrownBy(() -> service(Duration.ofSeconds(10), 20_000, closedOrigin).inspect(closedOrigin + "/"))
                .isInstanceOfSatisfying(BrowserException.class,
                        e -> assertThat(e.reason()).isEqualTo(BrowserException.Reason.PAGE_LOAD_FAILED));
    }

    @Test
    void disallowedUrlIsRejectedWithoutStartingABrowser() {
        assertThatThrownBy(() -> service().inspect("file:///etc/passwd"))
                .isInstanceOf(UrlNotAllowedException.class);
        assertThatThrownBy(() -> service().inspect(internalOrigin + "/secret"))
                .isInstanceOf(UrlNotAllowedException.class);
        assertThat(internalHits).hasValue(0);
    }

    /** Real validator, except that the given local test origins count as public. */
    private static final class AllowListValidator extends UrlSafetyValidator {
        private final Set<String> allowedOrigins;

        AllowListValidator(Set<String> allowedOrigins) {
            this.allowedOrigins = allowedOrigins;
        }

        @Override
        public URI validate(String rawUrl) {
            URI uri = URI.create(rawUrl);
            String origin = uri.getScheme() + "://" + uri.getHost() + ":" + uri.getPort();
            if (allowedOrigins.contains(origin)) {
                return uri;
            }
            return super.validate(rawUrl);
        }
    }

    private static void redirect(HttpExchange exchange, String location) throws IOException {
        exchange.getResponseHeaders().add("Location", location);
        exchange.sendResponseHeaders(302, -1);
        exchange.close();
    }

    private static void respond(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", contentType + "; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
