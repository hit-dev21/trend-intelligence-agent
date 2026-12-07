package com.trendintelligence.agent.ai;

/**
 * The boundary to an AI model provider. A real implementation maps {@link AiRequest} to the
 * provider's API (messages plus tool definitions) and the provider's response back to an
 * {@link AiReply}, including any tool calls it requested.
 *
 * <p>Implementations must respect {@link AiRequest#timeout()} and report failures as
 * {@link AiClientException} with a message that is safe to show to API clients.
 */
@FunctionalInterface
public interface AiClient {

    AiReply complete(AiRequest request);
}
