package com.trendintelligence.research;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class ContentNormalizerTest {

    private final ContentNormalizer normalizer = new ContentNormalizer();

    private static SocialContent content(String platform, String id, String caption) {
        return new SocialContent(platform, id, null, null, caption, null, null, null);
    }

    // ---- Normalization ----

    @Test
    void cleansTextAndKeepsMetadata() {
        Instant published = Instant.parse("2026-06-01T09:00:00Z");
        SocialContent raw = new SocialContent(" Mock ", " p-1 ", " https://example.com/p/1 ", "  Jane \t Doe\n",
                "  Hello\u0000   world \r\n\r\n\r\n\r\nSecond\tline  ", ContentType.VIDEO, published,
                new EngagementMetrics(10L, 2L, 0L, 300L));

        SocialContent result = normalizer.normalize(raw).orElseThrow();

        assertThat(result.platform()).isEqualTo("mock");
        assertThat(result.contentId()).isEqualTo("p-1");
        assertThat(result.url()).isEqualTo("https://example.com/p/1");
        assertThat(result.author()).isEqualTo("Jane Doe");
        assertThat(result.caption()).isEqualTo("Hello world\n\nSecond line");
        assertThat(result.contentType()).isEqualTo(ContentType.VIDEO);
        assertThat(result.publishedAt()).isEqualTo(published);
        assertThat(result.engagement()).isEqualTo(new EngagementMetrics(10L, 2L, 0L, 300L));
    }

    @Test
    void appliesUnicodeNormalizationAndRemovesBidiOverrides() {
        // "e" + combining acute accent becomes the single character "é"; U+202E would reverse the text shown.
        SocialContent raw = content("mock", "p-1", "Café ‮gnirts‬ ok");

        assertThat(normalizer.normalize(raw).orElseThrow().caption()).isEqualTo("Café gnirts ok");
    }

    @Test
    void missingOptionalFieldsStayNull() {
        SocialContent result = normalizer.normalize(content("mock", "p-1", null)).orElseThrow();

        assertThat(result.url()).isNull();
        assertThat(result.author()).isNull();
        assertThat(result.caption()).isNull();
        assertThat(result.publishedAt()).isNull();
        assertThat(result.contentType()).isEqualTo(ContentType.UNKNOWN);
        assertThat(result.engagement()).isEqualTo(EngagementMetrics.NONE);
    }

    @Test
    void blankTextBecomesNull() {
        SocialContent raw = new SocialContent("mock", "p-1", "   ", " \t ", "\n \u0007 \n", null, null, null);

        SocialContent result = normalizer.normalize(raw).orElseThrow();

        assertThat(result.url()).isNull();
        assertThat(result.author()).isNull();
        assertThat(result.caption()).isNull();
    }

    @Test
    void longCaptionIsCutWithoutSplittingAnEmoji() {
        String caption = "a".repeat(ContentNormalizer.MAX_CAPTION_LENGTH - 1) + "😀 tail";

        String result = normalizer.normalize(content("mock", "p-1", caption)).orElseThrow().caption();

        assertThat(result).hasSize(ContentNormalizer.MAX_CAPTION_LENGTH - 1);
        assertThat(Character.isHighSurrogate(result.charAt(result.length() - 1))).isFalse();
    }

    @Test
    void unsafeOrInvalidUrlsAreDropped() {
        for (String url : List.of("javascript:alert(1)", "file:///etc/passwd", "ftp://example.com/x",
                "https://user:pass@example.com/", "/relative/path", "https://exa mple.com/",
                "https://example.com/" + "x".repeat(ContentNormalizer.MAX_URL_LENGTH))) {
            SocialContent raw = new SocialContent("mock", "p-1", url, null, null, null, null, null);
            assertThat(normalizer.normalize(raw).orElseThrow().url()).as(url).isNull();
        }
    }

    @Test
    void negativeMetricsAreTreatedAsUnknown() {
        SocialContent raw = new SocialContent("mock", "p-1", null, null, null, null, null,
                new EngagementMetrics(-1L, 5L, null, Long.MIN_VALUE));

        assertThat(normalizer.normalize(raw).orElseThrow().engagement())
                .isEqualTo(new EngagementMetrics(null, 5L, null, null));
    }

    @Test
    void recordsWithoutAUsablePlatformOrIdAreRejected() {
        assertThat(normalizer.normalize(null)).isEmpty();
        assertThat(normalizer.normalize(content(null, "p-1", "x"))).isEmpty();
        assertThat(normalizer.normalize(content("  ", "p-1", "x"))).isEmpty();
        assertThat(normalizer.normalize(content("bad platform!", "p-1", "x"))).isEmpty();
        assertThat(normalizer.normalize(content("mock", null, "x"))).isEmpty();
        assertThat(normalizer.normalize(content("mock", "   ", "x"))).isEmpty();
        assertThat(normalizer.normalize(content("mock", "p\u00001", "x"))).isEmpty();
        assertThat(normalizer.normalize(content("mock", "p‮1", "x"))).isEmpty();
        // Too long: rejected rather than cut, because a cut id could collide with another id.
        assertThat(normalizer.normalize(content("mock", "x".repeat(ContentNormalizer.MAX_CONTENT_ID_LENGTH + 1), "x")))
                .isEmpty();
    }

    // ---- Deduplication ----

    @Test
    void samePlatformAndIdIsADuplicateAndTheFirstIsKept() {
        ContentNormalizer.NormalizationResult result = normalizer.normalizeAll(List.of(
                content("mock", "p-1", "first"),
                content("mock", "p-2", "other"),
                content("MOCK", " p-1 ", "second copy")));

        assertThat(result.contents()).extracting(SocialContent::contentId, SocialContent::caption)
                .containsExactly(tuple("p-1", "first"),
                        tuple("p-2", "other"));
        assertThat(result.duplicatesRemoved()).isEqualTo(1);
        assertThat(result.invalidRemoved()).isZero();
    }

    @Test
    void sameIdOnDifferentPlatformsIsNotMerged() {
        ContentNormalizer.NormalizationResult result = normalizer.normalizeAll(List.of(
                content("alpha", "123", "a"),
                content("beta", "123", "b")));

        assertThat(result.contents()).hasSize(2);
        assertThat(result.duplicatesRemoved()).isZero();
    }

    @Test
    void sameCaptionOrUrlWithDifferentIdsIsNotMerged() {
        String url = "https://example.com/shared-link";
        ContentNormalizer.NormalizationResult result = normalizer.normalizeAll(List.of(
                new SocialContent("mock", "p-1", url, "a", "Same text", null, null, null),
                new SocialContent("mock", "p-2", url, "b", "Same text", null, null, null)));

        assertThat(result.contents()).extracting(SocialContent::contentId).containsExactly("p-1", "p-2");
        assertThat(result.duplicatesRemoved()).isZero();
    }

    @Test
    void idsThatDifferOnlyInCaseAreDifferentContent() {
        ContentNormalizer.NormalizationResult result = normalizer.normalizeAll(List.of(
                content("mock", "AbC", "x"),
                content("mock", "abc", "y")));

        assertThat(result.contents()).extracting(SocialContent::contentId).containsExactly("AbC", "abc");
    }

    @Test
    void invalidRecordsAreCountedAndDropped() {
        ContentNormalizer.NormalizationResult result = normalizer.normalizeAll(Arrays.asList(
                content("mock", "p-1", "ok"),
                null,
                content("mock", null, "no id")));

        assertThat(result.contents()).extracting(SocialContent::contentId).containsExactly("p-1");
        assertThat(result.invalidRemoved()).isEqualTo(2);
    }
}
