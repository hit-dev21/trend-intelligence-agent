package com.trendintelligence.browser;

/**
 * The URL is malformed, uses a forbidden scheme, or points to a non-public address.
 * Messages are fixed, safe texts that can be returned to the client.
 */
public class UrlNotAllowedException extends RuntimeException {

    public UrlNotAllowedException(String message) {
        super(message);
    }
}
