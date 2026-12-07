package com.trendintelligence.usage;

import java.util.List;

/**
 * Receives one {@link UsageRecord} per model call.
 *
 * <p>Kept deliberately small so implementations can change without touching callers: today an
 * in-memory tracker; later a persistent one, and a budget check per {@link UsageContext} (user or
 * tenant) can be added in front of the model call without changing this interface's users.
 */
public interface UsageTracker {

    /** Must not throw: a tracking problem must never fail the call being tracked. */
    void record(UsageRecord record);

    /** Totals so far, grouped by operation, provider and model. */
    List<UsageTotals> totals();
}
