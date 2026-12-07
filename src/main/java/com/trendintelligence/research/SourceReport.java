package com.trendintelligence.research;

/**
 * What one collector did during a research task.
 *
 * @param itemsCollected records the collector returned (before normalization and deduplication)
 * @param message        short safe explanation when the collector failed, timed out or was limited
 */
public record SourceReport(
        String collectorId,
        String platform,
        Status status,
        int itemsCollected,
        String message,
        long durationMillis) {

    public enum Status {
        SUCCESS,
        FAILED,
        TIMED_OUT
    }
}
