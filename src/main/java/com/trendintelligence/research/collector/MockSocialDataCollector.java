package com.trendintelligence.research.collector;

import com.trendintelligence.research.ContentType;
import com.trendintelligence.research.EngagementMetrics;
import com.trendintelligence.research.ResearchRequest;
import com.trendintelligence.research.SocialContent;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * Development collector that returns fixed, made-up sample content. It makes no network requests.
 *
 * <p>Its platform is "mock" so its records can never be mistaken for real data. The sample set
 * deliberately contains messy text, missing fields, one repeated id and two different posts with the
 * same caption, so normalization and deduplication can be seen working end to end.
 *
 * <p>Enabled with {@code research.collectors.mock.enabled=true}.
 */
@Component
@ConditionalOnProperty(prefix = "research.collectors.mock", name = "enabled", havingValue = "true")
public class MockSocialDataCollector implements SocialDataCollector {

    public static final String ID = "mock";
    public static final String PLATFORM = "mock";

    private static final List<SocialContent> SAMPLES = List.of(
            new SocialContent(PLATFORM, "m-1001", "https://example.com/mock/posts/m-1001", "coffee_lab",
                    "Cold brew  tonic is   this summer's  #coffee trend", ContentType.IMAGE,
                    Instant.parse("2026-06-01T09:00:00Z"), new EngagementMetrics(1_520L, 87L, 40L, null)),
            new SocialContent(PLATFORM, "m-1002", "https://example.com/mock/posts/m-1002", "urban_runner",
                    "Morning 5k routine\n\n\n\nwith minimal running shoes", ContentType.VIDEO,
                    Instant.parse("2026-06-02T07:30:00Z"), new EngagementMetrics(980L, 45L, 12L, 15_300L)),
            new SocialContent(PLATFORM, "m-1003", "https://example.com/mock/posts/m-1003", "plant_corner",
                    "Low-light houseplants for small flats", ContentType.TEXT,
                    Instant.parse("2026-06-03T12:15:00Z"), new EngagementMetrics(310L, 22L, null, null)),
            // Same id as the first sample, seen again with newer counts: a duplicate.
            new SocialContent(PLATFORM, "m-1001", "https://example.com/mock/posts/m-1001", "coffee_lab",
                    "Cold brew tonic is this summer's #coffee trend", ContentType.IMAGE,
                    Instant.parse("2026-06-01T09:00:00Z"), new EngagementMetrics(1_610L, 90L, 41L, null)),
            // Same caption as the first sample but a different post: must not be merged.
            new SocialContent(PLATFORM, "m-1004", "https://example.com/mock/posts/m-1004", "brew_daily",
                    "Cold brew tonic is this summer's #coffee trend", ContentType.IMAGE,
                    Instant.parse("2026-06-04T10:00:00Z"), new EngagementMetrics(75L, 3L, 0L, null)),
            // A source that only gives an id and a caption.
            new SocialContent(PLATFORM, "m-1005", null, null,
                    "Matcha latte at home, no whisk needed", null, null, null));

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String platform() {
        return PLATFORM;
    }

    /** Samples whose caption or author contains any keyword (case-insensitive); all samples if none. */
    @Override
    public List<SocialContent> collect(ResearchRequest request) {
        if (request.keywords().isEmpty()) {
            return SAMPLES;
        }
        List<String> keywords = request.keywords().stream().map(k -> k.toLowerCase(Locale.ROOT)).toList();
        return SAMPLES.stream().filter(sample -> matches(sample, keywords)).toList();
    }

    private static boolean matches(SocialContent sample, List<String> keywords) {
        String text = ((sample.caption() == null ? "" : sample.caption()) + " "
                + (sample.author() == null ? "" : sample.author())).toLowerCase(Locale.ROOT);
        return keywords.stream().anyMatch(text::contains);
    }
}
