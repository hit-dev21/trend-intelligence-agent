package com.trendintelligence.browser.session;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.TimeoutError;
import com.microsoft.playwright.options.ScreenshotType;
import com.microsoft.playwright.options.ServiceWorkerPolicy;
import com.microsoft.playwright.options.WaitUntilState;
import com.trendintelligence.browser.BrowserException;
import com.trendintelligence.browser.NetworkGuard;
import com.trendintelligence.browser.UrlNotAllowedException;
import com.trendintelligence.browser.UrlSafetyValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One long-lived browser (Playwright driver, Chromium, context and page) shared by several API calls.
 *
 * <p>Threading: Playwright objects may only be used from the thread that created them, and Playwright
 * only processes browser events (including {@link NetworkGuard} checks) while that thread is calling
 * into it. Each session therefore owns one worker thread. API threads hand operations to it through
 * {@link #tasks} and wait for the result; between operations the worker keeps calling
 * {@code page.waitForTimeout} so the page stays responsive while the operator uses the window.
 *
 * <p>Fields marked "worker only" are touched exclusively by the worker thread. State shown to API
 * callers is guarded by {@code this}.
 */
final class BrowserSession {

    private static final Logger log = LoggerFactory.getLogger(BrowserSession.class);

    private static final double PUMP_MILLIS = 100;
    private static final long IDLE_POLL_MILLIS = 200;
    /** Extra wait beyond the operation timeout, so Playwright's own timeout normally fires first. */
    private static final long RESULT_GRACE_MILLIS = 5_000;
    private static final int MAX_TITLE_LENGTH = 500;
    private static final int MAX_DESCRIPTION_LENGTH = 1_000;
    private static final int MAX_LANGUAGE_LENGTH = 35;

    /** Browsers are installed ahead of time, never downloaded during a request. */
    private static final Playwright.CreateOptions CREATE_OPTIONS = new Playwright.CreateOptions()
            .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1"));

    private static final Browser.NewContextOptions CONTEXT_OPTIONS = new Browser.NewContextOptions()
            .setAcceptDownloads(false)
            // Service workers could serve requests that bypass NetworkGuard.
            .setServiceWorkers(ServiceWorkerPolicy.BLOCK);

    /** Returns at most max characters of visible text plus basic metadata, computed in the page. */
    private static final String EXTRACT_SCRIPT = """
            max => {
              const description = document.querySelector('meta[name="description"]');
              return {
                text: (document.body ? document.body.innerText : '').slice(0, max),
                description: description && description.content ? String(description.content) : '',
                language: document.documentElement.lang || ''
              };
            }""";

    private final String id;
    private final byte[] tokenHash;
    private final BrowserSessionProperties properties;
    private final UrlSafetyValidator urlValidator;
    private final ApprovedSites approvedSites;
    private final Runnable onClosed;
    private final Instant createdAt;
    private final Thread worker;
    private final BlockingQueue<FutureTask<?>> tasks = new LinkedBlockingQueue<>();
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile boolean closeRequested;

    // Guarded by this
    private SessionState state = SessionState.CREATED;
    private Instant lastActivityAt;
    private Instant endedAt;
    private String failureReason;
    private String currentUrl;
    private String title;

    // Worker only
    private Playwright playwright;
    private Browser browser;
    private BrowserContext context;
    private Page page;
    private NetworkGuard guard;

    /**
     * @param onClosed runs exactly once on the worker thread after the browser has been closed
     */
    BrowserSession(String id, byte[] tokenHash, BrowserSessionProperties properties,
            UrlSafetyValidator urlValidator, ApprovedSites approvedSites, Runnable onClosed) {
        this.id = id;
        this.tokenHash = tokenHash.clone();
        this.properties = properties;
        this.urlValidator = urlValidator;
        this.approvedSites = approvedSites;
        this.onClosed = onClosed;
        this.createdAt = Instant.now();
        this.lastActivityAt = createdAt;
        this.worker = Thread.ofPlatform()
                .name("browser-session-" + shortId())
                .daemon(true)
                .unstarted(this::runWorker);
    }

    String id() {
        return id;
    }

    /** First characters of the id, enough to correlate log lines. */
    String shortId() {
        return id.substring(0, Math.min(8, id.length()));
    }

    /** Constant-time comparison, so response timing does not reveal how much of a token matched. */
    boolean tokenMatches(byte[] candidateHash) {
        return MessageDigest.isEqual(tokenHash, candidateHash);
    }

    // ---- Operations called from API threads ----

    /** Starts the worker, launches the browser and opens the first page. */
    SessionView begin(String url, boolean startWithHuman) {
        worker.start();
        return execute(() -> {
            requireState(SessionState.CREATED);
            setState(SessionState.RUNNING);
            try {
                launch();
                navigateTo(url);
                refreshPageInfo();
            } catch (RuntimeException e) {
                fail(startFailureReason(e), e);
                throw e;
            }
            setState(startWithHuman ? SessionState.WAITING_FOR_HUMAN : SessionState.RUNNING);
            return view();
        });
    }

    SessionView navigate(String url) {
        return execute(() -> {
            requireState(SessionState.RUNNING);
            navigateTo(url);
            refreshPageInfo();
            return view();
        });
    }

    /** Pauses automation so the operator can log in or complete a verification in the window. */
    SessionView handOverToHuman() {
        return execute(() -> {
            requireState(SessionState.RUNNING);
            setState(SessionState.WAITING_FOR_HUMAN);
            return view();
        });
    }

    /** The operator approves continuing: automation takes over again and reads the current page. */
    PageExtraction resume() {
        return execute(() -> {
            requireState(SessionState.WAITING_FOR_HUMAN);
            setState(SessionState.RUNNING);
            return extractPage();
        });
    }

    PageExtraction extract() {
        return execute(() -> {
            requireState(SessionState.RUNNING);
            return extractPage();
        });
    }

    /** PNG of the visible part of the page; allowed while running or waiting for the operator. */
    byte[] screenshot() {
        return execute(() -> {
            requireState(SessionState.RUNNING, SessionState.WAITING_FOR_HUMAN);
            return page.screenshot(new Page.ScreenshotOptions().setType(ScreenshotType.PNG));
        });
    }

    /** Ends the session at the client's request; the worker then closes the browser. */
    SessionView complete() {
        close(SessionState.COMPLETED, null);
        return view();
    }

    void expire() {
        close(SessionState.EXPIRED, "The session expired");
    }

    /** Used when the client never received the session (start failed or timed out). */
    void abandon() {
        close(SessionState.FAILED, "The session could not be started");
    }

    /** Waits (bounded) for the worker to close the browser; used at application shutdown. */
    void awaitClosed(Duration timeout) {
        try {
            worker.join(timeout);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---- State, guarded by this ----

    synchronized SessionView view() {
        return new SessionView(id, state, currentUrl, title, createdAt, lastActivityAt, expiresAt(), failureReason);
    }

    synchronized void touch() {
        lastActivityAt = Instant.now();
    }

    synchronized boolean shouldExpire(Instant now) {
        return !state.terminal() && now.isAfter(expiresAt());
    }

    synchronized boolean canBeRemoved(Instant now) {
        return state.terminal() && endedAt != null && now.isAfter(endedAt.plus(properties.terminalRetention()));
    }

    private synchronized Instant expiresAt() {
        if (state.terminal()) {
            return null;
        }
        Instant idleExpiry = lastActivityAt.plus(properties.idleTimeout());
        Instant lifetimeExpiry = createdAt.plus(properties.maxLifetime());
        return idleExpiry.isBefore(lifetimeExpiry) ? idleExpiry : lifetimeExpiry;
    }

    private synchronized void requireState(SessionState... allowed) {
        if (state.terminal()) {
            throw new SessionStateException("The session has ended (" + state + ")");
        }
        if (!Arrays.asList(allowed).contains(state)) {
            throw new SessionStateException("This action is not allowed while the session is " + state);
        }
    }

    private synchronized void setState(SessionState newState) {
        if (state.terminal()) {
            throw new SessionStateException("The session has ended (" + state + ")");
        }
        state = newState;
    }

    private synchronized void setPageInfo(String url, String pageTitle) {
        currentUrl = url;
        title = pageTitle;
    }

    private synchronized void setCurrentUrl(String url) {
        currentUrl = url;
    }

    /** Moves to a terminal state once; later calls are ignored. Returns true if this call ended it. */
    private synchronized boolean close(SessionState terminalState, String reason) {
        if (state.terminal()) {
            return false;
        }
        state = terminalState;
        failureReason = reason;
        endedAt = Instant.now();
        closeRequested = true;
        log.info("Browser session {} ended: {}", shortId(), terminalState);
        return true;
    }

    private void fail(String reason, Throwable cause) {
        if (close(SessionState.FAILED, reason)) {
            log.warn("Browser session {} failed: {}", shortId(), reason, cause);
        }
    }

    // ---- Hand-off between API threads and the worker ----

    /**
     * Runs the work on the worker thread and waits for it. One operation at a time per session; a
     * second concurrent call is rejected rather than queued, so a slow page cannot pile up requests.
     */
    private <T> T execute(Callable<T> work) {
        if (!busy.compareAndSet(false, true)) {
            throw new SessionStateException("Another operation is already running in this session");
        }
        FutureTask<T> task = new FutureTask<>(() -> {
            try {
                return work.call();
            } catch (PlaywrightException e) {
                if (browserGone()) {
                    fail("The browser was closed or crashed", e);
                    throw new SessionStateException("The session has ended (FAILED)");
                }
                // The session stays usable; report a safe reason instead of Playwright's details.
                throw new BrowserException(e instanceof TimeoutError
                        ? BrowserException.Reason.TIMEOUT
                        : BrowserException.Reason.PAGE_LOAD_FAILED, e);
            } finally {
                busy.set(false);
                touch();
            }
        });
        if (closeRequested) {
            busy.set(false);
            throw new SessionStateException("The session has ended");
        }
        tasks.add(task);
        if (closeRequested) {
            task.cancel(false); // the worker may already have drained the queue
        }
        try {
            return task.get(properties.operationTimeout().toMillis() + RESULT_GRACE_MILLIS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // The operation keeps running on the worker until Playwright's own timeout stops it.
            throw new BrowserException(BrowserException.Reason.TIMEOUT, e);
        } catch (CancellationException e) {
            throw new SessionStateException("The session has ended");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SessionStateException("The request was interrupted");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException("Browser session operation failed", cause);
        }
    }

    // ---- Worker thread ----

    private void runWorker() {
        try {
            while (!closeRequested) {
                FutureTask<?> task = page == null
                        ? tasks.poll(IDLE_POLL_MILLIS, TimeUnit.MILLISECONDS)
                        : tasks.poll();
                if (task != null) {
                    task.run();
                } else if (page != null) {
                    pumpEvents();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            fail("The browser session stopped unexpectedly", e);
        } finally {
            // Make sure the state is terminal (and closeRequested is set) before draining the queue.
            fail("The browser session stopped unexpectedly", null);
            closeBrowser();
            FutureTask<?> leftover;
            while ((leftover = tasks.poll()) != null) {
                leftover.cancel(false);
            }
            onClosed.run();
        }
    }

    /**
     * Lets Playwright process browser events while no operation is running, so requests from the
     * operator's manual browsing are checked and answered instead of hanging.
     */
    private void pumpEvents() {
        try {
            page.waitForTimeout(PUMP_MILLIS);
            followOperatorRedirect();
            setCurrentUrl(page.url());
        } catch (PlaywrightException e) {
            if (browserGone()) {
                fail("The browser window was closed", e);
            } else {
                log.debug("Browser session {}: event processing error: {}", shortId(), e.getMessage());
            }
        }
    }

    /**
     * NetworkGuard aborts main-page redirects and records the checked target (see its Javadoc).
     * During manual browsing (e.g. a login form answering 302) nobody else follows it, so do it here.
     */
    private void followOperatorRedirect() {
        String redirect = guard.pendingMainFrameRedirect();
        if (redirect == null) {
            return;
        }
        try {
            navigateTo(redirect);
            refreshPageInfo();
        } catch (RuntimeException e) {
            guard.resetMainFrameState();
            log.debug("Browser session {}: could not follow a redirect: {}", shortId(), e.getMessage());
        }
    }

    private void launch() {
        try {
            playwright = Playwright.create(CREATE_OPTIONS);
            browser = playwright.chromium().launch(new BrowserType.LaunchOptions()
                    .setHeadless(properties.headless())
                    // Stop WebRTC from opening direct UDP connections, which page routing cannot see.
                    .setArgs(List.of("--force-webrtc-ip-handling-policy=disable_non_proxied_udp")));
        } catch (PlaywrightException e) {
            log.error("Could not start a browser for session {}; is Chromium installed and, for a visible "
                    + "window, is a display available?", shortId(), e);
            throw new BrowserException(BrowserException.Reason.BROWSER_UNAVAILABLE, e);
        }
        context = browser.newContext(CONTEXT_OPTIONS);
        double timeoutMillis = properties.operationTimeout().toMillis();
        context.setDefaultTimeout(timeoutMillis);
        context.setDefaultNavigationTimeout(timeoutMillis);
        page = context.newPage();
        // Whole pages (main page and pop-ups) may only show approved sites; everything is SSRF-checked.
        guard = new NetworkGuard(urlValidator, page, () -> timeoutMillis, approvedSites::isApprovedUrl);
        guard.install(context);
    }

    /** Navigates, following main-page redirects only after NetworkGuard has checked each target. */
    private void navigateTo(String url) {
        long deadlineNanos = System.nanoTime() + properties.operationTimeout().toNanos();
        String target = url;
        for (int hop = 0; ; hop++) {
            double remaining = (deadlineNanos - System.nanoTime()) / 1_000_000.0;
            if (remaining <= 0) {
                throw new BrowserException(BrowserException.Reason.TIMEOUT);
            }
            guard.resetMainFrameState();
            try {
                page.navigate(target, new Page.NavigateOptions()
                        .setWaitUntil(WaitUntilState.DOMCONTENTLOADED)
                        .setTimeout(remaining));
                return;
            } catch (TimeoutError e) {
                throw new BrowserException(BrowserException.Reason.TIMEOUT, e);
            } catch (PlaywrightException e) {
                if (browserGone()) {
                    throw e; // handled by execute(): the session fails
                }
                if (guard.mainFrameBlocked()) {
                    throw new UrlNotAllowedException("The page redirected to an address that is not allowed");
                }
                if (guard.mainFrameTimedOut()) {
                    throw new BrowserException(BrowserException.Reason.TIMEOUT, e);
                }
                String redirect = guard.pendingMainFrameRedirect();
                if (redirect == null || hop >= NetworkGuard.MAX_REDIRECTS) {
                    throw new BrowserException(BrowserException.Reason.PAGE_LOAD_FAILED, e);
                }
                target = redirect;
            }
        }
    }

    private PageExtraction extractPage() {
        String url = page.url();
        if (!approvedSites.isApprovedUrl(url)) {
            throw new UrlNotAllowedException("The current page is not on an approved site");
        }
        int maxLength = properties.maxContentLength();
        Object raw = page.evaluate(EXTRACT_SCRIPT, maxLength + 1);
        if (!(raw instanceof Map<?, ?> data)) {
            throw new BrowserException(BrowserException.Reason.PAGE_LOAD_FAILED);
        }
        String text = asString(data.get("text"));
        boolean truncated = text.length() > maxLength;
        String pageTitle = cut(page.title(), MAX_TITLE_LENGTH);
        setPageInfo(url, pageTitle);
        return new PageExtraction(
                pageTitle,
                url,
                cut(asString(data.get("description")), MAX_DESCRIPTION_LENGTH).strip(),
                cut(asString(data.get("language")), MAX_LANGUAGE_LENGTH).strip(),
                (truncated ? cut(text, maxLength) : text).strip(),
                truncated);
    }

    private void refreshPageInfo() {
        setPageInfo(page.url(), cut(page.title(), MAX_TITLE_LENGTH));
    }

    private boolean browserGone() {
        return page == null || page.isClosed() || browser == null || !browser.isConnected();
    }

    private void closeBrowser() {
        closeQuietly(context);
        closeQuietly(browser);
        closeQuietly(playwright);
        page = null;
        context = null;
        browser = null;
        playwright = null;
    }

    private void closeQuietly(AutoCloseable resource) {
        if (resource == null) {
            return;
        }
        try {
            resource.close();
        } catch (Exception e) {
            log.debug("Browser session {}: error while closing: {}", shortId(), e.getMessage());
        }
    }

    private static String startFailureReason(RuntimeException e) {
        if (e instanceof BrowserException browserException) {
            return browserException.reason().clientMessage();
        }
        if (e instanceof UrlNotAllowedException) {
            return e.getMessage();
        }
        return "The browser session could not be started";
    }

    private static String asString(Object value) {
        return value == null ? "" : value.toString();
    }

    /** Cuts to at most maxLength chars without splitting a surrogate pair (e.g. an emoji). */
    private static String cut(String value, int maxLength) {
        if (value.length() <= maxLength) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(maxLength - 1)) ? maxLength - 1 : maxLength;
        return value.substring(0, end);
    }
}
