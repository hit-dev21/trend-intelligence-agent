package com.trendintelligence.usage;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryUsageTrackerTest {

    private static UsageRecord record(String operation, String model, Long input, Long cached, Long output,
            long durationMillis, boolean successful) {
        return new UsageRecord(Instant.parse("2026-12-07T10:00:00Z"), null, operation, "openai", model,
                input, cached, output, durationMillis, successful);
    }

    @Test
    void totalsAreGroupedByOperationProviderAndModel() {
        InMemoryUsageTracker tracker = new InMemoryUsageTracker();

        tracker.record(record("agent_research", "gpt-a", 1000L, 800L, 50L, 120, true));
        tracker.record(record("agent_research", "gpt-a", 1200L, 1000L, 70L, 130, true));
        tracker.record(record("agent_research", "gpt-a", null, null, null, 30_000, false));
        tracker.record(record("other_operation", "gpt-a", 10L, null, 5L, 10, true));

        assertThat(tracker.totals()).containsExactly(
                new UsageTotals("agent_research", "openai", "gpt-a", 3, 1, 2200, 1800, 120, 30_250),
                new UsageTotals("other_operation", "openai", "gpt-a", 1, 0, 10, 0, 5, 10));
    }

    @Test
    void numberOfGroupsIsBounded() {
        InMemoryUsageTracker tracker = new InMemoryUsageTracker();

        for (int i = 0; i < InMemoryUsageTracker.MAX_GROUPS + 50; i++) {
            tracker.record(record("op", "model-" + i, 1L, 0L, 1L, 1, true));
        }

        assertThat(tracker.totals()).hasSize(InMemoryUsageTracker.MAX_GROUPS + 1);
        assertThat(tracker.totals().getLast().model()).isEqualTo(InMemoryUsageTracker.OTHER_MODEL);
        assertThat(tracker.totals().getLast().calls()).isEqualTo(50);
    }

    @Test
    void missingContextBecomesAnonymous() {
        assertThat(record("op", "m", null, null, null, 0, true).context()).isEqualTo(UsageContext.ANONYMOUS);
    }
}
