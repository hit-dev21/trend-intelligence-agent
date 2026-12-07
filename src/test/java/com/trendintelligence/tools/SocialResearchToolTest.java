package com.trendintelligence.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trendintelligence.research.ContentType;
import com.trendintelligence.research.EngagementMetrics;
import com.trendintelligence.research.ResearchExecutor;
import com.trendintelligence.research.ResearchRequest;
import com.trendintelligence.research.ResearchResult;
import com.trendintelligence.research.ResearchStatus;
import com.trendintelligence.research.ResearchTask;
import com.trendintelligence.research.SocialContent;
import com.trendintelligence.research.SourceReport;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** Uses a mocked ResearchExecutor: no collector runs. */
class SocialResearchToolTest {

    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final ResearchExecutor researchExecutor = mock(ResearchExecutor.class);
    private final ObjectMapper objectMapper = new ObjectMapper();

    private SocialResearchTool tool(int maxResults, int maxCaptionLength, int maxResponseLength) {
        return new SocialResearchTool(researchExecutor, objectMapper,
                new SocialResearchToolProperties(maxResults, maxCaptionLength, maxResponseLength));
    }

    private SocialResearchTool tool() {
        return tool(20, 500, 6_000);
    }

    private static ResearchResult result(List<SocialContent> contents, int duplicatesRemoved, boolean truncated) {
        ResearchTask task = ResearchTask.create("coffee trends", NOW).start().finish(ResearchStatus.COMPLETED, NOW);
        return new ResearchResult(task, contents,
                List.of(new SourceReport("mock", "mock", SourceReport.Status.SUCCESS, contents.size(), null, 3)),
                0, duplicatesRemoved, truncated);
    }

    @Test
    void definitionRequiresOnlyTheObjective() {
        ToolDefinition definition = tool().definition();
        assertThat(definition.name()).isEqualTo("social_research");
        assertThat(definition.parameter("objective")).hasValueSatisfying(p -> assertThat(p.required()).isTrue());
        assertThat(definition.parameter("keywords")).hasValueSatisfying(p -> assertThat(p.required()).isFalse());
        assertThat(definition.parameter("platforms")).hasValueSatisfying(p -> assertThat(p.required()).isFalse());
    }

    @Test
    void buildsAStructuredRequestAndReturnsCompactJson() throws Exception {
        given(researchExecutor.execute(any())).willReturn(result(List.of(
                new SocialContent("mock", "m-1", "https://example.com/m-1", "coffee_lab", "Cold brew",
                        ContentType.IMAGE, Instant.parse("2026-06-01T09:00:00Z"),
                        new EngagementMetrics(10L, null, null, null)),
                new SocialContent("mock", "m-2", null, null, null, null, null, null)), 1, false));

        String json = tool(7, 500, 6_000).execute(Map.of("objective", "coffee trends",
                "keywords", " cold brew, ,matcha ", "platforms", "Mock"));

        ArgumentCaptor<ResearchRequest> request = ArgumentCaptor.forClass(ResearchRequest.class);
        verify(researchExecutor).execute(request.capture());
        assertThat(request.getValue().keywords()).containsExactly("cold brew", "matcha");
        assertThat(request.getValue().platforms()).containsExactly("mock");
        assertThat(request.getValue().maxResults()).isEqualTo(7);

        JsonNode root = objectMapper.readTree(json);
        assertThat(root.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(root.get("duplicatesRemoved").asInt()).isEqualTo(1);
        assertThat(root.has("task")).isFalse();
        assertThat(root.has("moreResultsAvailable")).isFalse();
        JsonNode first = root.at("/contents/0");
        assertThat(first.get("caption").asText()).isEqualTo("Cold brew");
        assertThat(first.get("contentType").asText()).isEqualTo("IMAGE");
        assertThat(first.get("publishedAt").asText()).isEqualTo("2026-06-01T09:00:00Z");
        assertThat(first.at("/engagement/likes").asLong()).isEqualTo(10);
        assertThat(first.get("engagement").has("comments")).isFalse();
        JsonNode second = root.at("/contents/1");
        assertThat(second.size()).as("only platform and contentId").isEqualTo(2);
        assertThat(root.at("/sources/0/collectorId").asText()).isEqualTo("mock");
        assertThat(root.at("/sources/0").has("message")).isFalse();
    }

    @Test
    void longCaptionsAreCut() throws Exception {
        given(researchExecutor.execute(any())).willReturn(result(List.of(
                new SocialContent("mock", "m-1", null, null, "x".repeat(300), null, null, null)), 0, true));

        JsonNode root = objectMapper.readTree(tool(20, 100, 6_000).execute(Map.of("objective", "x")));

        assertThat(root.at("/contents/0/caption").asText()).isEqualTo("x".repeat(100) + "…");
        assertThat(root.get("moreResultsAvailable").asBoolean()).isTrue();
    }

    @Test
    void recordsThatDoNotFitTheLengthBudgetAreLeftOut() throws Exception {
        List<SocialContent> many = IntStream.range(0, 30)
                .mapToObj(i -> new SocialContent("mock", "m-" + i, null, null, "caption " + "y".repeat(80), null,
                        null, null))
                .toList();
        given(researchExecutor.execute(any())).willReturn(result(many, 0, false));

        String json = tool(30, 500, 1_000).execute(Map.of("objective", "x"));

        assertThat(json.length()).isLessThanOrEqualTo(1_000);
        JsonNode root = objectMapper.readTree(json);
        int kept = root.get("contents").size();
        assertThat(kept).isPositive().isLessThan(30);
        assertThat(root.get("omittedForLength").asInt()).isEqualTo(30 - kept);
        assertThat(root.at("/contents/0/contentId").asText()).isEqualTo("m-0");
    }

    @Test
    void invalidArgumentsBecomeASafeToolError() {
        String tooManyKeywords = String.join(",", "a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k");

        assertThatThrownBy(() -> tool().execute(Map.of("objective", "x", "keywords", tooManyKeywords)))
                .isInstanceOf(ToolExecutionException.class)
                .hasMessageContaining("keywords");
        verifyNoInteractions(researchExecutor);
    }
}
