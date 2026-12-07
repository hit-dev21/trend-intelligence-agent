package com.trendintelligence.research;

import java.time.Instant;

/**
 * One piece of social content in a platform-independent form.
 *
 * <p>Collectors fill in what their source offers; every field except {@code platform} and
 * {@code contentId} is optional and null when unknown. Records coming out of
 * {@link ContentNormalizer} always have a platform and a content id and contain cleaned text.
 *
 * @param platform    source platform, lower-case (for example "mock")
 * @param contentId   the platform's own id for the content; case is preserved
 * @param url         public http(s) link to the content
 * @param publishedAt when the content was published, if known
 */
public record SocialContent(
        String platform,
        String contentId,
        String url,
        String author,
        String caption,
        ContentType contentType,
        Instant publishedAt,
        EngagementMetrics engagement) {

    public SocialContent {
        contentType = contentType == null ? ContentType.UNKNOWN : contentType;
        engagement = engagement == null ? EngagementMetrics.NONE : engagement;
    }

    public ContentKey key() {
        return new ContentKey(platform, contentId);
    }
}
