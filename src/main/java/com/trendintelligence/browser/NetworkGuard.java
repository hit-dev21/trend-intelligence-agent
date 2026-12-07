package com.trendintelligence.browser;

import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.Request;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.TimeoutError;
import com.microsoft.playwright.WebSocketRoute;

import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.DoubleSupplier;
import java.util.function.Predicate;

/**
 * Checks every network request one browser session makes, not just the first URL.
 *
 * <p>Playwright route handlers are not called for redirects that the browser follows on its own,
 * so this guard performs each request itself ({@link Route#fetch}) with redirects disabled and
 * checks every redirect target before anything is sent to it:
 * <ul>
 *   <li>a main-page redirect is aborted and remembered; {@link BrowserService} then navigates to the
 *       checked target, which passes through this guard again;</li>
 *   <li>a redirect of a page resource (script, stylesheet, XHR) is followed here, hop by hop.</li>
 * </ul>
 *
 * <p>Optionally, a top-level navigation policy restricts which URLs a whole page (main page or
 * pop-up) may show, for example only approved sites; sub-frames and resources are only SSRF-checked.
 *
 * <p>One instance per browser session; Playwright calls it on the thread that drives that session.
 */
public final class NetworkGuard {

    public static final int MAX_REDIRECTS = 5;

    /** Not needed to read text; blocking them saves bandwidth and time. */
    private static final Set<String> SKIPPED_RESOURCE_TYPES = Set.of("image", "media", "font");

    private final UrlSafetyValidator validator;
    private final Page page;
    private final DoubleSupplier requestTimeoutMillis;
    private final Predicate<String> topLevelNavigationPolicy;
    private final Map<String, Boolean> originDecisions = new HashMap<>();

    private String pendingMainFrameRedirect;
    private boolean mainFrameBlocked;
    private boolean mainFrameTimedOut;

    /** One-shot inspection: every request shares one deadline; any public site may be shown. */
    NetworkGuard(UrlSafetyValidator validator, Page page, long deadlineNanos) {
        this(validator, page, () -> (deadlineNanos - System.nanoTime()) / 1_000_000.0, url -> true);
    }

    /**
     * @param requestTimeoutMillis     time limit for each request, asked for anew every time
     * @param topLevelNavigationPolicy extra rule for URLs a whole page may navigate to
     */
    public NetworkGuard(UrlSafetyValidator validator, Page page, DoubleSupplier requestTimeoutMillis,
            Predicate<String> topLevelNavigationPolicy) {
        this.validator = validator;
        this.page = page;
        this.requestTimeoutMillis = requestTimeoutMillis;
        this.topLevelNavigationPolicy = topLevelNavigationPolicy;
    }

    public void install(BrowserContext context) {
        context.route("**", this::handle);
        // WebSockets are not needed and are not covered by route(); close them without connecting.
        context.routeWebSocket("**", WebSocketRoute::close);
    }

    /** Clears the main-page state before each navigation attempt. */
    public void resetMainFrameState() {
        pendingMainFrameRedirect = null;
        mainFrameBlocked = false;
        mainFrameTimedOut = false;
    }

    public String pendingMainFrameRedirect() {
        return pendingMainFrameRedirect;
    }

    public boolean mainFrameBlocked() {
        return mainFrameBlocked;
    }

    public boolean mainFrameTimedOut() {
        return mainFrameTimedOut;
    }

    /** Milliseconds a request may still take, never negative. */
    public double remainingMillis() {
        return Math.max(0, requestTimeoutMillis.getAsDouble());
    }

    private void handle(Route route) {
        Request request = route.request();
        if (SKIPPED_RESOURCE_TYPES.contains(request.resourceType())) {
            abortQuietly(route, "blockedbyclient");
            return;
        }
        boolean mainFrame = false;
        try {
            boolean navigation = request.isNavigationRequest();
            mainFrame = navigation && request.frame() == page.mainFrame();
            boolean topLevel = navigation && request.frame().parentFrame() == null;
            String url = request.url();
            for (int hop = 0; ; hop++) {
                if (!isAllowed(url) || (topLevel && !topLevelNavigationPolicy.test(url))) {
                    mainFrameBlocked |= mainFrame;
                    abortQuietly(route, "blockedbyclient");
                    return;
                }
                APIResponse response = route.fetch(new Route.FetchOptions()
                        .setUrl(url)
                        .setMaxRedirects(0)
                        .setTimeout(Math.max(1, remainingMillis())));
                String location = response.headers().get("location");
                if (!isRedirect(response.status()) || location == null) {
                    route.fulfill(new Route.FulfillOptions().setResponse(response));
                    return;
                }
                String target = resolve(url, location);
                if (target == null || !isAllowed(target) || (topLevel && !topLevelNavigationPolicy.test(target))) {
                    mainFrameBlocked |= mainFrame;
                    abortQuietly(route, "blockedbyclient");
                    return;
                }
                if (mainFrame) {
                    // Let BrowserService navigate to the checked target so the page URL is correct.
                    pendingMainFrameRedirect = target;
                    abortQuietly(route, "aborted");
                    return;
                }
                if (!"GET".equals(request.method()) || hop >= MAX_REDIRECTS) {
                    abortQuietly(route, "failed");
                    return;
                }
                url = target;
            }
        } catch (TimeoutError e) {
            mainFrameTimedOut |= mainFrame;
            abortQuietly(route, "timedout");
        } catch (PlaywrightException e) {
            abortQuietly(route, "failed");
        }
    }

    private boolean isAllowed(String url) {
        String origin = originOf(url);
        if (origin == null) {
            return false;
        }
        return originDecisions.computeIfAbsent(origin, key -> {
            try {
                validator.validate(key);
                return true;
            } catch (UrlNotAllowedException e) {
                return false;
            }
        });
    }

    /** "scheme://authority/" of an http(s) URL as Chromium formats it, or null for anything else. */
    public static String originOf(String url) {
        int schemeEnd = url.indexOf("://");
        if (schemeEnd <= 0) {
            return null;
        }
        String scheme = url.substring(0, schemeEnd);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return null;
        }
        int authorityStart = schemeEnd + 3;
        int authorityEnd = authorityStart;
        while (authorityEnd < url.length() && "/?#".indexOf(url.charAt(authorityEnd)) < 0) {
            authorityEnd++;
        }
        if (authorityEnd == authorityStart) {
            return null;
        }
        return url.substring(0, authorityEnd) + "/";
    }

    private static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private static String resolve(String base, String location) {
        try {
            return URI.create(base).resolve(location.strip()).toString();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static void abortQuietly(Route route, String errorCode) {
        try {
            route.abort(errorCode);
        } catch (PlaywrightException ignored) {
            // The page or context is already closing; nothing left to abort.
        }
    }
}
