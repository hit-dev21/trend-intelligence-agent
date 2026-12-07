package com.trendintelligence.usage;

/** Summed usage for one operation, provider and model. Unknown token counts are not added. */
public record UsageTotals(
        String operation,
        String provider,
        String model,
        long calls,
        long failedCalls,
        long inputTokens,
        long cachedInputTokens,
        long outputTokens,
        long totalDurationMillis) {
}
