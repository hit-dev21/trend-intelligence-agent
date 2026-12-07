package com.trendintelligence.research.collector;

import com.trendintelligence.research.ContentNormalizer;
import com.trendintelligence.research.ResearchRequest;
import com.trendintelligence.research.SocialContent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class MockSocialDataCollectorTest {

    private final MockSocialDataCollector collector = new MockSocialDataCollector();

    @Test
    void withoutKeywordsReturnsEverySample() {
        List<SocialContent> items = collector.collect(new ResearchRequest("anything", List.of(), Set.of(), 50));

        assertThat(items).hasSize(6);
        assertThat(items).allSatisfy(item -> assertThat(item.platform()).isEqualTo("mock"));
    }

    @Test
    void keywordsFilterCaptionAndAuthorCaseInsensitively() {
        List<SocialContent> coffee = collector.collect(new ResearchRequest("x", List.of("COFFEE"), Set.of(), 50));
        List<SocialContent> byAuthor = collector.collect(new ResearchRequest("x", List.of("urban_runner"), Set.of(), 50));
        List<SocialContent> none = collector.collect(new ResearchRequest("x", List.of("no-such-topic"), Set.of(), 50));

        assertThat(coffee).extracting(SocialContent::contentId).containsExactly("m-1001", "m-1001", "m-1004");
        assertThat(byAuthor).extracting(SocialContent::contentId).containsExactly("m-1002");
        assertThat(none).isEmpty();
    }

    @Test
    void sampleDataNormalizesToFiveUniqueRecords() {
        List<SocialContent> items = collector.collect(new ResearchRequest("x", List.of(), Set.of(), 50));

        ContentNormalizer.NormalizationResult result = new ContentNormalizer().normalizeAll(items);

        assertThat(result.contents()).extracting(SocialContent::contentId)
                .containsExactly("m-1001", "m-1002", "m-1003", "m-1004", "m-1005");
        assertThat(result.duplicatesRemoved()).isEqualTo(1);
        assertThat(result.contents().get(0).caption()).isEqualTo("Cold brew tonic is this summer's #coffee trend");
        assertThat(result.contents().get(1).caption()).isEqualTo("Morning 5k routine\n\nwith minimal running shoes");
    }
}
