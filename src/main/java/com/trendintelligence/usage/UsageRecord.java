package com.trendintelligence.usage;

import java.time.Instant;
import java.util.Objects;

/**
 * One model call, for cost tracking. Token counts are null when the provider did not report them
 * (for example when the call failed). Never contains prompts, answers or credentials.
 *
 * @param operation         what the call was for, e.g. "agent_research"
 * @param inputTokens       prompt tokens billed, including cached ones
 * @param cachedInputTokens part of the input served from the provider's prompt cache (cheaper)
 * @param outputTokens      completion tokens billed
 */
public record UsageRecord(
        Instant timestamp,
        UsageContext context,
        String operation,
        String provider,
        String model,
        Long inputTokens,
        Long cachedInputTokens,
        Long outputTokens,
        long durationMillis,
        boolean successful) {

    public UsageRecord {
        Objects.requireNonNull(timestamp, "timestamp");
        context = context == null ? UsageContext.ANONYMOUS : context;
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(model, "model");
    }
}
