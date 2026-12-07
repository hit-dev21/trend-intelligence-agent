package com.trendintelligence.agent.ai;

/**
 * The AI provider could not be used. The message is returned to API clients, so it must not
 * contain keys, provider error bodies or other internal details; put those in the cause.
 */
public class AiClientException extends RuntimeException {

    public AiClientException(String message) {
        super(message);
    }

    public AiClientException(String message, Throwable cause) {
        super(message, cause);
    }
}
