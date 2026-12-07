package com.trendintelligence.research;

/**
 * Engagement counts as reported by the source. A null value means the source did not provide it,
 * which is different from zero.
 */
public record EngagementMetrics(Long likes, Long comments, Long shares, Long views) {

    public static final EngagementMetrics NONE = new EngagementMetrics(null, null, null, null);
}
