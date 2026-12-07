package com.trendintelligence.tools;

/**
 * An expected tool failure (blocked URL, page timeout, ...). The message must be safe to show to
 * the AI: no stack traces, internal host names or secrets.
 */
public class ToolExecutionException extends RuntimeException {

    public ToolExecutionException(String message) {
        super(message);
    }

    public ToolExecutionException(String message, Throwable cause) {
        super(message, cause);
    }
}
