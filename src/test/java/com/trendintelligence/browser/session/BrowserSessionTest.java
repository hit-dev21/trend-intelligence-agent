package com.trendintelligence.browser.session;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.trendintelligence.browser.BrowserException;
import com.trendintelligence.browser.UrlNotAllowedException;
import com.trendintelligence.browser.UrlSafetyValidator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Drives a real headless Chromium session against local test servers (no internet).
 * Requires the Playwright Chromium build: ./gradlew installPlaywrightBrowsers
 */
class BrowserSessionTest {

    /** The approved site. */
    private HttpServer site;
    /** A public-looking site that passes the SSRF check but is not on the approved list. */
    private HttpServer other;
    private final AtomicInteger otherHits = new AtomicInteger();
    private ExecutorService executor;
    private String siteOrigin;
    private String otherOrigin;
    private final CountDownLatch closed = new CountDownLatch(1);
    private BrowserSession session;

    @BeforeEach
    void startServers() throws IOException {
        executor = Executors.newCachedThreadPool();
        other = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        other.createContext("/", exchange -> {
            otherHits.incrementAndGet();
            respond(exchange, 200, "<html><body>other site</body></html>", null);
        });
        other.setExecutor(executor);
        other.start();
        otherOrigin = "http://localhost:" + other.getAddress().getPort();

        site = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        site.createContext("/page", exchange -> respond(exchange, 200,
                "<html lang=\"en\"><head><title>Session Page</title>"
                        + "<meta name=\"description\" content=\"A test page\"></head>"
                        + "<body><p>Visible text</p></body></html>", null));
        // A login answered with a redirect that sets the session cookie (GET and form POST variants).
        site.createContext("/login", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Set-Cookie", "sid=secret-session; Path=/; HttpOnly");
            exchange.getResponseHeaders().add("Location", "/account");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        // Stands in for the operator submitting a login form in the window.
        site.createContext("/login-form", exchange -> respond(exchange, 200,
                "<html><body><form id=\"f\" method=\"post\" action=\"/login\">"
                        + "<input name=\"user\" value=\"demo\"></form>"
                        + "<script>setTimeout(() => document.getElementById('f').submit(), 300);</script>"
                        + "</body></html>", null));
        site.createContext("/account", exchange -> {
            String cookie = exchange.getRequestHeaders().getFirst("Cookie");
            respond(exchange, 200, "<html><head><title>Account</title></head><body>cookie="
                    + (cookie == null ? "none" : cookie) + "</body></html>", null);
        });
        site.createContext("/slow", exchange -> {
            try {
                Thread.sleep(4_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, 200, "<html><body>too late</body></html>", null);
        });
        site.createContext("/redirect-unapproved", exchange -> {
            exchange.getResponseHeaders().add("Location", otherOrigin + "/landing");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        site.setExecutor(executor);
        site.start();
        siteOrigin = "http://127.0.0.1:" + site.getAddress().getPort();
    }

    @AfterEach
    void stopEverything() throws InterruptedException {
        if (session != null) {
            session.complete();
            assertThat(closed.await(10, TimeUnit.SECONDS)).as("browser closed").isTrue();
        }
        site.stop(0);
        other.stop(0);
        executor.shutdownNow();
    }

    private BrowserSession newSession() {
        return newSession(Duration.ofSeconds(15));
    }

    private BrowserSession newSession(Duration operationTimeout) {
        BrowserSessionProperties properties = new BrowserSessionProperties(true, true, 1,
                Duration.ofMinutes(1), Duration.ofMinutes(5), operationTimeout, Duration.ofMinutes(1),
                20_000, List.of("127.0.0.1"));
        UrlSafetyValidator validator = new AllowListValidator(Set.of(siteOrigin, otherOrigin));
        session = new BrowserSession("test-session-id", new byte[32], properties, validator,
                new ApprovedSites(properties.allowedDomains()), closed::countDown);
        return session;
    }

    @Test
    void handOverResumeAndComplete() throws InterruptedException {
        BrowserSession s = newSession();

        SessionView started = s.begin(siteOrigin + "/page", true);
        assertThat(started.state()).isEqualTo(SessionState.WAITING_FOR_HUMAN);
        assertThat(started.title()).isEqualTo("Session Page");

        assertThatThrownBy(s::extract).isInstanceOf(SessionStateException.class);
        byte[] png = s.screenshot();
        assertThat(png).startsWith((byte) 0x89, (byte) 'P', (byte) 'N', (byte) 'G');

        PageExtraction page = s.resume();
        assertThat(page.title()).isEqualTo("Session Page");
        assertThat(page.content()).isEqualTo("Visible text");
        assertThat(page.description()).isEqualTo("A test page");
        assertThat(page.language()).isEqualTo("en");
        assertThat(s.view().state()).isEqualTo(SessionState.RUNNING);

        assertThat(s.handOverToHuman().state()).isEqualTo(SessionState.WAITING_FOR_HUMAN);
        assertThat(s.resume().url()).isEqualTo(siteOrigin + "/page");

        assertThat(s.complete().state()).isEqualTo(SessionState.COMPLETED);
        assertThat(closed.await(10, TimeUnit.SECONDS)).isTrue();
        assertThatThrownBy(s::extract).isInstanceOf(SessionStateException.class);
        session = null;
    }

    @Test
    void cookieSetOnAGetRedirectIsKept() {
        BrowserSession s = newSession();
        s.begin(siteOrigin + "/login", false);

        PageExtraction page = s.extract();

        assertThat(page.url()).isEqualTo(siteOrigin + "/account");
        assertThat(page.content()).isEqualTo("cookie=sid=secret-session");
    }

    @Test
    void cookieSetOnAFormPostRedirectIsKept() throws InterruptedException {
        BrowserSession s = newSession();
        s.begin(siteOrigin + "/login-form", true);

        // The page submits the form by itself, like an operator would; the worker follows the redirect.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!(siteOrigin + "/account").equals(s.view().currentUrl()) && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }
        PageExtraction page = s.resume();

        assertThat(page.url()).isEqualTo(siteOrigin + "/account");
        assertThat(page.content()).isEqualTo("cookie=sid=secret-session");
    }

    @Test
    void redirectToASiteThatIsNotApprovedIsBlocked() {
        BrowserSession s = newSession();
        s.begin(siteOrigin + "/page", false);

        assertThatThrownBy(() -> s.navigate(siteOrigin + "/redirect-unapproved"))
                .isInstanceOf(UrlNotAllowedException.class);

        assertThat(otherHits).hasValue(0);
        assertThat(s.view().state()).isEqualTo(SessionState.RUNNING);
    }

    @Test
    void slowPageTimesOutAndTheSessionStaysUsable() {
        BrowserSession s = newSession(Duration.ofSeconds(1));
        s.begin(siteOrigin + "/page", false);

        assertThatThrownBy(() -> s.navigate(siteOrigin + "/slow"))
                .isInstanceOfSatisfying(BrowserException.class,
                        e -> assertThat(e.reason()).isEqualTo(BrowserException.Reason.TIMEOUT));

        assertThat(s.view().state()).isEqualTo(SessionState.RUNNING);
        assertThat(s.navigate(siteOrigin + "/page").title()).isEqualTo("Session Page");
    }

    private static void respond(HttpExchange exchange, int status, String body, String type) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", type == null ? "text/html; charset=utf-8" : type);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    /** Treats the local test servers as public sites; everything else gets the real SSRF checks. */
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
}
