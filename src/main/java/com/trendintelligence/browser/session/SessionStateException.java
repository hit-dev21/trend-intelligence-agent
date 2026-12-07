package com.trendintelligence.browser.session;

/**
 * The action is not possible in the session's current state (wrong state, already ended, or another
 * operation is running). The message is safe to return to the client.
 */
public class SessionStateException extends RuntimeException {

    public SessionStateException(String message) {
        super(message);
    }
}
