package com.trendintelligence.usage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Logs every model call and keeps running totals in memory (lost on restart). The number of
 * groups is capped, because the model name comes from the provider's response.
 */
@Component
public class InMemoryUsageTracker implements UsageTracker {

    private static final Logger log = LoggerFactory.getLogger(InMemoryUsageTracker.class);

    static final int MAX_GROUPS = 200;
    static final String OTHER_MODEL = "other";

    private record Group(String operation, String provider, String model) {
    }

    private final Map<Group, UsageTotals> totals = new LinkedHashMap<>();

    @Override
    public void record(UsageRecord record) {
        try {
            log.info("AI usage: operation={}, provider={}, model={}, inputTokens={}, cachedInputTokens={}, "
                            + "outputTokens={}, durationMs={}, successful={}",
                    record.operation(), record.provider(), record.model(), record.inputTokens(),
                    record.cachedInputTokens(), record.outputTokens(), record.durationMillis(), record.successful());
            add(record);
        } catch (RuntimeException e) {
            log.warn("Could not record AI usage", e);
        }
    }

    private synchronized void add(UsageRecord record) {
        Group group = new Group(record.operation(), record.provider(), record.model());
        if (!totals.containsKey(group) && totals.size() >= MAX_GROUPS) {
            group = new Group(record.operation(), record.provider(), OTHER_MODEL);
        }
        UsageTotals current = totals.get(group);
        if (current == null) {
            current = new UsageTotals(group.operation(), group.provider(), group.model(), 0, 0, 0, 0, 0, 0);
        }
        totals.put(group, new UsageTotals(group.operation(), group.provider(), group.model(),
                current.calls() + 1,
                current.failedCalls() + (record.successful() ? 0 : 1),
                current.inputTokens() + orZero(record.inputTokens()),
                current.cachedInputTokens() + orZero(record.cachedInputTokens()),
                current.outputTokens() + orZero(record.outputTokens()),
                current.totalDurationMillis() + record.durationMillis()));
    }

    @Override
    public synchronized List<UsageTotals> totals() {
        return List.copyOf(totals.values());
    }

    private static long orZero(Long value) {
        return value == null ? 0 : value;
    }
}
