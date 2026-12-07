package com.trendintelligence.browser.session;

import com.trendintelligence.browser.BrowserException;
import com.trendintelligence.browser.UrlNotAllowedException;
import com.trendintelligence.browser.UrlSafetyValidator;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Creates, finds, limits and cleans up {@link BrowserSession}s. Sessions live in memory only; they
 * are lost on restart (their browsers are closed at shutdown).
 *
 * <p>Access control: a session is reachable only with its id and its access token. Ids and tokens
 * come from {@link SecureRandom}; only a SHA-256 hash of the token is kept. A wrong token and an
 * unknown id give the same {@link SessionNotFoundException}.
 */
@Service
@ConditionalOnProperty(prefix = "browser.sessions", name = "enabled", havingValue = "true")
public class BrowserSessionManager {

    private static final Logger log = LoggerFactory.getLogger(BrowserSessionManager.class);

    private static final int ID_BYTES = 16;     // 128 bits
    private static final int TOKEN_BYTES = 32;  // 256 bits
    private static final int MAX_ID_LENGTH = 64;
    private static final int MAX_TOKEN_LENGTH = 128;
    private static final long SWEEP_INTERVAL_SECONDS = 15;
    private static final Duration SHUTDOWN_WAIT = Duration.ofSeconds(5);

    private final BrowserSessionProperties properties;
    private final UrlSafetyValidator urlValidator;
    private final ApprovedSites approvedSites;
    private final Semaphore slots;
    private final Map<String, BrowserSession> sessions = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final ScheduledExecutorService sweeper = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "browser-session-sweeper");
        thread.setDaemon(true);
        return thread;
    });

    public BrowserSessionManager(BrowserSessionProperties properties, UrlSafetyValidator urlValidator) {
        this.properties = properties;
        this.urlValidator = urlValidator;
        this.approvedSites = new ApprovedSites(properties.allowedDomains());
        if (approvedSites.isEmpty()) {
            throw new IllegalStateException(
                    "browser.sessions.allowed-domains must list at least one domain when browser sessions are enabled");
        }
        this.slots = new Semaphore(properties.maxSessions());
    }

    @PostConstruct
    void startSweeper() {
        sweeper.scheduleWithFixedDelay(this::sweep, SWEEP_INTERVAL_SECONDS, SWEEP_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    public CreatedSessionResponse create(String url, boolean startWithHuman) {
        String approvedUrl = checkApproved(url);
        if (!slots.tryAcquire()) {
            throw new BrowserException(BrowserException.Reason.BUSY);
        }
        String id = randomToken(ID_BYTES);
        String token = randomToken(TOKEN_BYTES);
        BrowserSession session;
        try {
            session = new BrowserSession(id, sha256(token), properties, urlValidator, approvedSites,
                    this::releaseSlot);
        } catch (RuntimeException e) {
            slots.release();
            throw e;
        }
        sessions.put(id, session);
        try {
            SessionView view = session.begin(approvedUrl, startWithHuman);
            log.info("Browser session {} started in state {}", session.shortId(), view.state());
            return new CreatedSessionResponse(token, view);
        } catch (RuntimeException e) {
            // The client never got the token, so nobody could use or close this session: end it now.
            session.abandon();
            sessions.remove(id);
            throw e;
        }
    }

    public SessionView status(String id, String token) {
        return authorize(id, token).view();
    }

    public SessionView navigate(String id, String token, String url) {
        BrowserSession session = authorize(id, token);
        return session.navigate(checkApproved(url));
    }

    public SessionView handOverToHuman(String id, String token) {
        return authorize(id, token).handOverToHuman();
    }

    public PageExtraction resume(String id, String token) {
        return authorize(id, token).resume();
    }

    public PageExtraction extract(String id, String token) {
        return authorize(id, token).extract();
    }

    public byte[] screenshot(String id, String token) {
        return authorize(id, token).screenshot();
    }

    public SessionView complete(String id, String token) {
        return authorize(id, token).complete();
    }

    /** SSRF checks plus the approved-site allowlist; returns the normalised URL. */
    private String checkApproved(String url) {
        URI uri = urlValidator.validate(url);
        String normalized = uri.toString();
        if (!approvedSites.isApprovedUrl(normalized)) {
            throw new UrlNotAllowedException("This site is not on the approved list");
        }
        return normalized;
    }

    private BrowserSession authorize(String id, String token) {
        if (id == null || token == null || id.length() > MAX_ID_LENGTH || token.length() > MAX_TOKEN_LENGTH) {
            throw new SessionNotFoundException();
        }
        byte[] candidateHash = sha256(token);
        BrowserSession session = sessions.get(id);
        if (session == null || !session.tokenMatches(candidateHash)) {
            throw new SessionNotFoundException();
        }
        session.touch();
        return session;
    }

    /** Expires idle or too-old sessions and forgets ended ones after the retention period. */
    void sweep() {
        try {
            Instant now = Instant.now();
            for (BrowserSession session : sessions.values()) {
                if (session.shouldExpire(now)) {
                    session.expire();
                } else if (session.canBeRemoved(now)) {
                    sessions.remove(session.id());
                }
            }
        } catch (RuntimeException e) {
            // An exception would silently stop the scheduled task, so log and carry on.
            log.error("Browser session sweep failed", e);
        }
    }

    private void releaseSlot() {
        slots.release();
    }

    @PreDestroy
    void shutdown() {
        sweeper.shutdownNow();
        List<BrowserSession> open = List.copyOf(sessions.values());
        open.forEach(BrowserSession::expire);
        open.forEach(session -> session.awaitClosed(SHUTDOWN_WAIT));
        sessions.clear();
    }

    private String randomToken(int bytes) {
        byte[] value = new byte[bytes];
        random.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e); // required in every JVM
        }
    }
}
