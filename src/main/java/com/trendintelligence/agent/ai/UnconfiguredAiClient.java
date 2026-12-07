package com.trendintelligence.agent.ai;

/**
 * Fallback used when no AI provider is configured (no {@code OPENAI_API_KEY}): every call fails
 * with a clear message, so the application starts and the agent endpoint answers 503 instead of
 * pretending to work. Chosen by {@link AiClientConfiguration}.
 */
public class UnconfiguredAiClient implements AiClient {

    @Override
    public AiReply complete(AiRequest request) {
        throw new AiClientException("No AI provider is configured yet");
    }
}
