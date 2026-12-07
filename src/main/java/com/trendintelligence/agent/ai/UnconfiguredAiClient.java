package com.trendintelligence.agent.ai;

import org.springframework.stereotype.Component;

/**
 * Placeholder until a real provider is integrated: every call fails with a clear message, so the
 * application starts and the agent endpoint answers 503 instead of pretending to work.
 * Replace this bean with a provider-backed {@link AiClient} in the AI integration milestone.
 */
@Component
public class UnconfiguredAiClient implements AiClient {

    @Override
    public AiReply complete(AiRequest request) {
        throw new AiClientException("No AI provider is configured yet");
    }
}
