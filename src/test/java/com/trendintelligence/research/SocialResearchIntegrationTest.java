package com.trendintelligence.research;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trendintelligence.research.collector.CollectorRegistry;
import com.trendintelligence.research.collector.MockSocialDataCollector;
import com.trendintelligence.tools.SocialResearchTool;
import com.trendintelligence.tools.ToolCall;
import com.trendintelligence.tools.ToolExecutionResult;
import com.trendintelligence.tools.ToolExecutor;
import com.trendintelligence.tools.ToolRegistry;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs social research through the real Spring wiring: ToolRegistry, ToolExecutor, SocialResearchTool,
 * ResearchExecutor, ContentNormalizer and the mock collector. No network access is involved.
 */
class SocialResearchIntegrationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private static JsonNode run(ToolExecutor toolExecutor, ObjectMapper objectMapper, Map<String, Object> arguments)
            throws Exception {
        ToolExecutionResult result = toolExecutor.execute(
                new ToolCall("call-1", SocialResearchTool.NAME, arguments), TIMEOUT);
        assertThat(result.status()).as(result.content()).isEqualTo(ToolExecutionResult.Status.SUCCESS);
        return objectMapper.readTree(result.content());
    }

    private static List<String> contentIds(JsonNode json) {
        List<String> ids = new ArrayList<>();
        json.get("contents").forEach(item -> ids.add(item.get("contentId").asText()));
        return ids;
    }

    @Nested
    @SpringBootTest(properties = "research.collectors.mock.enabled=true")
    class MockCollectorEnabled {

        @Autowired
        ToolRegistry toolRegistry;
        @Autowired
        ToolExecutor toolExecutor;
        @Autowired
        CollectorRegistry collectorRegistry;
        @Autowired
        ObjectMapper objectMapper;

        @Test
        void toolAndCollectorAreRegistered() {
            assertThat(toolRegistry.names()).contains(SocialResearchTool.NAME, "browser_inspect");
            assertThat(collectorRegistry.find(MockSocialDataCollector.ID)).isPresent();
        }

        @Test
        void returnsNormalizedDeduplicatedSampleData() throws Exception {
            JsonNode json = run(toolExecutor, objectMapper, Map.of("objective", "Summer drink trends"));

            assertThat(json.at("/status").asText()).isEqualTo("COMPLETED");
            // Compact output for the AI: no task id, objective or timestamps of the task.
            assertThat(json.has("task")).isFalse();
            assertThat(contentIds(json)).containsExactly("m-1001", "m-1002", "m-1003", "m-1004", "m-1005");
            assertThat(json.get("duplicatesRemoved").asInt()).isEqualTo(1);
            assertThat(json.at("/contents/0/caption").asText())
                    .isEqualTo("Cold brew tonic is this summer's #coffee trend");
            assertThat(json.at("/contents/0/publishedAt").asText()).isEqualTo("2026-06-01T09:00:00Z");
            // Fields without a value are left out instead of being sent as null.
            assertThat(json.at("/contents/4").has("url")).isFalse();
            assertThat(json.at("/contents/4").has("contentType")).isFalse();
            assertThat(json.at("/contents/4").has("engagement")).isFalse();
            assertThat(json.at("/contents/1/engagement/views").asLong()).isEqualTo(15_300L);
            assertThat(json.at("/contents/0/engagement").has("views")).isFalse();
            assertThat(json.at("/sources/0/collectorId").asText()).isEqualTo("mock");
            assertThat(json.at("/sources/0/status").asText()).isEqualTo("SUCCESS");
            assertThat(json.at("/sources/0/itemsCollected").asInt()).isEqualTo(6);
        }

        @Test
        void keywordsAndPlatformFilterAreApplied() throws Exception {
            JsonNode coffee = run(toolExecutor, objectMapper,
                    Map.of("objective", "Coffee", "keywords", "coffee", "platforms", "MOCK"));
            JsonNode otherPlatform = run(toolExecutor, objectMapper,
                    Map.of("objective", "Coffee", "platforms", "someplatform"));

            assertThat(contentIds(coffee)).containsExactly("m-1001", "m-1004");
            assertThat(otherPlatform.at("/status").asText()).isEqualTo("FAILED");
            assertThat(otherPlatform.get("sources")).isEmpty();
            assertThat(otherPlatform.get("contents")).isEmpty();
        }

        @Test
        void invalidArgumentsAreRejectedByTheToolPipeline() {
            ToolExecutionResult missing = toolExecutor.execute(
                    new ToolCall("call-2", SocialResearchTool.NAME, Map.of("keywords", "coffee")), TIMEOUT);
            ToolExecutionResult notAString = toolExecutor.execute(
                    new ToolCall("call-3", SocialResearchTool.NAME, Map.of("objective", 42)), TIMEOUT);

            assertThat(missing.status()).isEqualTo(ToolExecutionResult.Status.INVALID_REQUEST);
            assertThat(notAString.status()).isEqualTo(ToolExecutionResult.Status.INVALID_REQUEST);
        }
    }

    @Nested
    @SpringBootTest(properties = "research.collectors.mock.enabled=false")
    class MockCollectorDisabled {

        @Autowired
        ApplicationContext context;
        @Autowired
        CollectorRegistry collectorRegistry;
        @Autowired
        ToolExecutor toolExecutor;
        @Autowired
        ObjectMapper objectMapper;

        @Test
        void mockCollectorIsNotCreatedAndResearchFindsNothing() throws Exception {
            assertThat(context.getBeansOfType(MockSocialDataCollector.class)).isEmpty();
            assertThat(collectorRegistry.all()).isEmpty();

            JsonNode json = run(toolExecutor, objectMapper, Map.of("objective", "Anything"));

            assertThat(json.at("/status").asText()).isEqualTo("FAILED");
            assertThat(json.get("contents")).isEmpty();
            assertThat(json.get("sources")).isEmpty();
        }
    }
}
