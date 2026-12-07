package com.trendintelligence.browser.session;

/**
 * The session does not exist, or the access token does not match it. Both cases look the same to
 * the caller, so session ids cannot be discovered by probing.
 */
public class SessionNotFoundException extends RuntimeException {

    public SessionNotFoundException() {
        super("Session not found");
    }
}
