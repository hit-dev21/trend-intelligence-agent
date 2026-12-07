package com.trendintelligence.browser;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.TimeoutError;
import com.microsoft.playwright.options.LoadState;
import com.microsoft.playwright.options.ServiceWorkerPolicy;
import com.microsoft.playwright.options.WaitUntilState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

/**
 * Opens a public web page in headless Chromium and extracts its title, final URL and visible text.
 *
 * <p>Lifecycle: one Playwright driver, browser and context per inspection, all closed in
 * try-with-resources. Playwright objects are not thread-safe, so a fresh, private browser per
 * request is the simplest correct choice; a semaphore caps how many run at once.
 */
@Service
public class BrowserService {

    private static final Logger log = LoggerFactory.getLogger(BrowserService.class);

    private static final int MAX_TITLE_LENGTH = 500;
    private static final double LOAD_EVENT_WAIT_MILLIS = 5_000;

    /** Browsers are installed ahead of time (./gradlew installPlaywrightBrowsers), never during a request. */
    private static final Playwright.CreateOptions CREATE_OPTIONS = new Playwright.CreateOptions()
            .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1"));

    private static final BrowserType.LaunchOptions LAUNCH_OPTIONS = new BrowserType.LaunchOptions()
            .setHeadless(true)
            // Stop WebRTC from opening direct UDP connections, which page routing cannot see.
            .setArgs(List.of("--force-webrtc-ip-handling-policy=disable_non_proxied_udp"));

    private static final Browser.NewContextOptions CONTEXT_OPTIONS = new Browser.NewContextOptions()
            .setAcceptDownloads(false)
            // Service workers could serve requests that bypass our route handler.
            .setServiceWorkers(ServiceWorkerPolicy.BLOCK);

    /** Returns at most maxLength + 1 characters, so we can tell whether the text was cut. */
    private static final String VISIBLE_TEXT_SCRIPT =
            "max => (document.body ? document.body.innerText : '').slice(0, max)";

    private final UrlSafetyValidator urlValidator;
    private final BrowserProperties properties;
    private final Semaphore sessions;

    public BrowserService(UrlSafetyValidator urlValidator, BrowserProperties properties) {
        this.urlValidator = urlValidator;
        this.properties = properties;
        this.sessions = new Semaphore(properties.maxConcurrentSessions());
    }

    public BrowserResponse inspect(String rawUrl) {
        // Reject bad URLs before spending anything on a browser.
        URI uri = urlValidator.validate(rawUrl);
        if (!sessions.tryAcquire()) {
            throw new BrowserException(BrowserException.Reason.BUSY);
        }
        try {
            return inspectInBrowser(uri);
        } finally {
            sessions.release();
        }
    }

    private BrowserResponse inspectInBrowser(URI uri) {
        long deadlineNanos = System.nanoTime() + properties.navigationTimeout().toNanos();
        try (Playwright playwright = startPlaywright();
             Browser browser = launchBrowser(playwright);
             BrowserContext context = browser.newContext(CONTEXT_OPTIONS)) {

            Page page = context.newPage();
            // Only our page is read; close any pop-up the site opens.
            context.onPage(other -> {
                if (other != page) {
                    other.close();
                }
            });
            NetworkGuard guard = new NetworkGuard(urlValidator, page, deadlineNanos);
            guard.install(context);

            Response response = navigate(page, guard, uri.toString());
            waitForLoadEvent(page, guard);
            return extract(page, response);
        } catch (TimeoutError e) {
            throw new BrowserException(BrowserException.Reason.TIMEOUT, e);
        } catch (PlaywrightException e) {
            throw new BrowserException(BrowserException.Reason.PAGE_LOAD_FAILED, e);
        }
    }

    /** Navigates, following main-page redirects only after NetworkGuard has checked each target. */
    private Response navigate(Page page, NetworkGuard guard, String url) {
        String target = url;
        for (int hop = 0; ; hop++) {
            double remaining = guard.remainingMillis();
            if (remaining <= 0) {
                throw new BrowserException(BrowserException.Reason.TIMEOUT);
            }
            guard.resetMainFrameState();
            try {
                return page.navigate(target, new Page.NavigateOptions()
                        .setWaitUntil(WaitUntilState.DOMCONTENTLOADED)
                        .setTimeout(remaining));
            } catch (TimeoutError e) {
                throw e;
            } catch (PlaywrightException e) {
                if (guard.mainFrameBlocked()) {
                    throw new UrlNotAllowedException("The page redirected to an address that is not allowed");
                }
                if (guard.mainFrameTimedOut()) {
                    throw new BrowserException(BrowserException.Reason.TIMEOUT, e);
                }
                String redirect = guard.pendingMainFrameRedirect();
                if (redirect == null) {
                    throw e;
                }
                if (hop >= NetworkGuard.MAX_REDIRECTS) {
                    throw new BrowserException(BrowserException.Reason.PAGE_LOAD_FAILED, e);
                }
                target = redirect;
            }
        }
    }

    /** Best effort: give scripts and styles a moment to finish, but use what we have if they do not. */
    private void waitForLoadEvent(Page page, NetworkGuard guard) {
        double wait = Math.min(LOAD_EVENT_WAIT_MILLIS, guard.remainingMillis());
        if (wait <= 0) {
            return;
        }
        try {
            page.waitForLoadState(LoadState.LOAD, new Page.WaitForLoadStateOptions().setTimeout(wait));
        } catch (TimeoutError e) {
            log.debug("Load event did not fire in time for {}; extracting what is available", page.url());
        }
    }

    private BrowserResponse extract(Page page, Response response) {
        int maxLength = properties.maxContentLength();
        String text = (String) page.evaluate(VISIBLE_TEXT_SCRIPT, maxLength + 1);
        boolean truncated = text.length() > maxLength;
        String content = truncated ? cut(text, maxLength) : text;
        return new BrowserResponse(
                cut(page.title(), MAX_TITLE_LENGTH),
                page.url(),
                response == null ? null : response.status(),
                content.strip(),
                truncated);
    }

    /** Cuts to at most maxLength chars without splitting a surrogate pair (e.g. an emoji). */
    private static String cut(String value, int maxLength) {
        if (value.length() <= maxLength) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(maxLength - 1)) ? maxLength - 1 : maxLength;
        return value.substring(0, end);
    }

    private static Playwright startPlaywright() {
        try {
            return Playwright.create(CREATE_OPTIONS);
        } catch (PlaywrightException e) {
            log.error("Could not start the Playwright driver", e);
            throw new BrowserException(BrowserException.Reason.BROWSER_UNAVAILABLE, e);
        }
    }

    private static Browser launchBrowser(Playwright playwright) {
        try {
            return playwright.chromium().launch(LAUNCH_OPTIONS);
        } catch (PlaywrightException e) {
            log.error("Could not launch Chromium; run ./gradlew installPlaywrightBrowsers", e);
            throw new BrowserException(BrowserException.Reason.BROWSER_UNAVAILABLE, e);
        }
    }
}
