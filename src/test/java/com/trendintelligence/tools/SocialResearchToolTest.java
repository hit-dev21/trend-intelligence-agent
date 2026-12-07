package com.trendintelligence.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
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
    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final SocialResearchTool tool = new SocialResearchTool(researchExecutor, objectMapper);

    @Test
    void definitionRequiresOnlyTheObjective() {
        assertThat(tool.definition().name()).isEqualTo("social_research");
        assertThat(tool.definition().parameter("objective")).hasValueSatisfying(p -> assertThat(p.required()).isTrue());
        assertThat(tool.definition().parameter("keywords")).hasValueSatisfying(p -> assertThat(p.required()).isFalse());
        assertThat(tool.definition().parameter("platforms")).hasValueSatisfying(p -> assertThat(p.required()).isFalse());
    }

    @Test
    void buildsAStructuredRequestAndReturnsTheResultAsJson() {
        ResearchTask task = ResearchTask.create("coffee trends", NOW).start().finish(ResearchStatus.COMPLETED, NOW);
        given(researchExecutor.execute(any())).willReturn(new ResearchResult(task,
                List.of(new SocialContent("mock", "m-1", null, "coffee_lab", "Cold brew", null, null, null)),
                List.of(new SourceReport("mock", "mock", SourceReport.Status.SUCCESS, 1, null, 3)),
                0, 0, false));

        String json = tool.execute(Map.of("objective", "coffee trends", "keywords", " cold brew, ,matcha ",
                "platforms", "Mock"));

        ArgumentCaptor<ResearchRequest> request = ArgumentCaptor.forClass(ResearchRequest.class);
        verify(researchExecutor).execute(request.capture());
        assertThat(request.getValue().keywords()).containsExactly("cold brew", "matcha");
        assertThat(request.getValue().platforms()).containsExactly("mock");
        assertThat(request.getValue().maxResults()).isEqualTo(SocialResearchTool.MAX_RESULTS);
        assertThat(json).contains("\"status\":\"COMPLETED\"", "\"contentId\":\"m-1\"", "\"caption\":\"Cold brew\"",
                "\"collectorId\":\"mock\"", "\"completedAt\":\"2026-12-07T10:00:00Z\"");
    }

    @Test
    void invalidArgumentsBecomeASafeToolError() {
        String tooManyKeywords = String.join(",", "a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k");

        assertThatThrownBy(() -> tool.execute(Map.of("objective", "x", "keywords", tooManyKeywords)))
                .isInstanceOf(ToolExecutionException.class)
                .hasMessageContaining("keywords");
        verifyNoInteractions(researchExecutor);
    }
}
