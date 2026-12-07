package com.trendintelligence.browser.session;

/**
 * Returned once, when a session is created.
 *
 * @param accessToken secret required in the X-Session-Token header for every call on this session.
 *                    It is not stored by the server (only its hash) and cannot be retrieved again.
 */
public record CreatedSessionResponse(String accessToken, SessionView session) {
}
