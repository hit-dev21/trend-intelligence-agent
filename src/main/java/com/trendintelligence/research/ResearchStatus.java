package com.trendintelligence.research;

/** Lifecycle of a {@link ResearchTask}. */
public enum ResearchStatus {
    PENDING,
    RUNNING,
    /** Every collector that was asked succeeded. */
    COMPLETED,
    /** At least one collector succeeded and at least one failed or timed out. */
    PARTIALLY_COMPLETED,
    /** No collector succeeded (or none matched the request). */
    FAILED;

    public boolean terminal() {
        return this == COMPLETED || this == PARTIALLY_COMPLETED || this == FAILED;
    }
}
