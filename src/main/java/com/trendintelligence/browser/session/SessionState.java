package com.trendintelligence.browser.session;

public enum SessionState {
    /** Registered; the browser is starting. */
    CREATED,
    /** Automation is in control; navigate and extract are allowed. */
    RUNNING,
    /** Automation is paused; the operator is using the browser window (login, verification). */
    WAITING_FOR_HUMAN,
    /** Closed by the client. */
    COMPLETED,
    /** The browser could not start, crashed or was closed. */
    FAILED,
    /** Closed because of the idle timeout or the maximum lifetime. */
    EXPIRED;

    public boolean terminal() {
        return this == COMPLETED || this == FAILED || this == EXPIRED;
    }
}
