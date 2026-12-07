package com.trendintelligence.research.collector;

/**
 * An expected collector failure (source unavailable, quota reached, ...). The message is shown in
 * the research result, so it must be safe: no stack traces, internal host names, tokens or secrets.
 */
public class CollectorException extends RuntimeException {

    public CollectorException(String message) {
        super(message);
    }

    public CollectorException(String message, Throwable cause) {
        super(message, cause);
    }
}
