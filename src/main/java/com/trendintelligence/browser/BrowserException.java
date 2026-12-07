package com.trendintelligence.browser;

import org.springframework.http.HttpStatus;

/**
 * A browser inspection failed for a reason other than a rejected URL.
 * The reason decides the HTTP status and the safe message sent to the client;
 * the technical cause is kept for logging only.
 */
public class BrowserException extends RuntimeException {

    public enum Reason {
        BUSY(HttpStatus.SERVICE_UNAVAILABLE, "Too many pages are being inspected right now; try again shortly"),
        BROWSER_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "The browser is not available"),
        TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "The page did not load within the time limit"),
        PAGE_LOAD_FAILED(HttpStatus.BAD_GATEWAY, "The page could not be loaded");

        private final HttpStatus status;
        private final String clientMessage;

        Reason(HttpStatus status, String clientMessage) {
            this.status = status;
            this.clientMessage = clientMessage;
        }

        public HttpStatus status() {
            return status;
        }

        public String clientMessage() {
            return clientMessage;
        }
    }

    private final Reason reason;

    public BrowserException(Reason reason) {
        this(reason, null);
    }

    public BrowserException(Reason reason, Throwable cause) {
        super(reason.clientMessage(), cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
