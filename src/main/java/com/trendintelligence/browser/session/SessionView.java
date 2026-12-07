package com.trendintelligence.browser.session;

import java.time.Instant;

/**
 * The public state of a session. Never contains the access token.
 *
 * @param expiresAt     when the session will expire if nothing happens; null once it has ended
 * @param failureReason a safe explanation for FAILED and EXPIRED sessions, otherwise null
 */
public record SessionView(
        String sessionId,
        SessionState state,
        String currentUrl,
        String title,
        Instant createdAt,
        Instant lastActivityAt,
        Instant expiresAt,
        String failureReason) {
}
