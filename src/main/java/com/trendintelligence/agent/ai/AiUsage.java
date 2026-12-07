package com.trendintelligence.agent.ai;

/**
 * Token usage of one model call as reported by the provider; a null count was not reported.
 *
 * @param model             the model that actually answered (may include a version suffix)
 * @param inputTokens       prompt tokens, including cached ones
 * @param cachedInputTokens part of the prompt served from the provider's prompt cache
 * @param outputTokens      completion tokens
 */
public record AiUsage(String model, Long inputTokens, Long cachedInputTokens, Long outputTokens) {
}
