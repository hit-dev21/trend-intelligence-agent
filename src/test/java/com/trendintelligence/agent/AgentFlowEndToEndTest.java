package com.trendintelligence.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trendintelligence.agent.ai.AiClient;
import com.trendintelligence.agent.ai.AiMessage;
import com.trendintelligence.agent.ai.AiReply;
import com.trendintelligence.agent.ai.AiRequest;
import com.trendintelligence.agent.ai.AiUsage;
import com.trendintelligence.tools.SocialResearchTool;
import com.trendintelligence.tools.ToolCall;
import com.trendintelligence.tools.ToolDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Full agent flow through the real application: REST endpoint → AgentOrchestrator → ToolExecutor
 * → SocialResearchTool → ResearchExecutor → MockSocialDataCollector, with a scripted fake in place
 * of OpenAI. No network request is made and no API credits are used.
 */
@SpringBootTest(properties = {"openai.api-key=", "research.collectors.mock.enabled=true"})
@AutoConfigureMockMvc
class AgentFlowEndToEndTest {

    /** Plays the AI: researches, repeats the same call once, then answers from the tool result. */
    static final class ScriptedOpenAiStandIn implements AiClient {
        final List<AiRequest> requests = new CopyOnWriteArrayList<>();

        @Override
        public AiReply complete(AiRequest request) {
            requests.add(request);
            ToolCall research = new ToolCall(null, SocialResearchTool.NAME,
                    Map.of("objective", "Summer drink trends", "keywords", "coffee", "platforms", "mock"));
            AiUsage usage = new AiUsage("gpt-fake", 900L, 512L, 30L);
            return switch (requests.size()) {
                case 1 -> new AiReply(null, List.of(research), usage);
                case 2 -> new AiReply("Checking again", List.of(research), usage);
                default -> new AiReply("Cold brew tonic is the leading coffee trend.", List.of(), usage);
            };
        }
    }

    @TestConfiguration
    static class FakeAiConfiguration {
        @Bean
        @Primary
        ScriptedOpenAiStandIn scriptedOpenAiStandIn() {
            return new ScriptedOpenAiStandIn();
        }
    }

    @Autowired
    MockMvc mockMvc;
    @Autowired
    ScriptedOpenAiStandIn ai;
    @Autowired
    ObjectMapper objectMapper;

    @Test
    void researchObjectiveRunsThroughToolsAndMockCollector() throws Exception {
        mockMvc.perform(post("/api/agent/research")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"objective\":\"What is trending in summer drinks?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.answer").value("Cold brew tonic is the leading coffee trend."))
                .andExpect(jsonPath("$.iterations").value(3))
                .andExpect(jsonPath("$.toolCalls[0].toolName").value("social_research"))
                .andExpect(jsonPath("$.toolCalls[0].status").value("SUCCESS"))
                .andExpect(jsonPath("$.toolCalls[1].status").value("DUPLICATE"))
                .andExpect(jsonPath("$.usage.aiCalls").value(3))
                .andExpect(jsonPath("$.usage.inputTokens").value(2_700))
                .andExpect(jsonPath("$.usage.cachedInputTokens").value(1_536))
                .andExpect(jsonPath("$.usage.outputTokens").value(90));

        assertThat(ai.requests).hasSize(3);
        AiRequest first = ai.requests.getFirst();
        assertThat(first.tools()).extracting(ToolDefinition::name).contains("social_research", "browser_inspect");
        assertThat(first.messages().get(1).content()).isEqualTo("What is trending in summer drinks?");

        // Stable prefix for prompt caching: same system message and tools on every call.
        assertThat(ai.requests).allSatisfy(request -> {
            assertThat(request.messages().getFirst()).isEqualTo(first.messages().getFirst());
            assertThat(request.tools()).isEqualTo(first.tools());
        });

        // What the AI received: normalized, deduplicated mock content in compact form.
        AiMessage toolResult = ai.requests.get(1).messages().getLast();
        assertThat(toolResult.role()).isEqualTo(AiMessage.Role.TOOL);
        JsonNode research = objectMapper.readTree(toolResult.content());
        assertThat(research.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(research.get("contents")).extracting(node -> node.get("contentId").asText())
                .containsExactly("m-1001", "m-1004");
        assertThat(research.get("duplicatesRemoved").asInt()).isEqualTo(1);
        assertThat(research.at("/contents/0/caption").asText())
                .isEqualTo("Cold brew tonic is this summer's #coffee trend");

        // The repeated call was answered with a pointer, not the same content again.
        AiMessage repeated = ai.requests.get(2).messages().getLast();
        assertThat(repeated.content()).startsWith("Same tool and arguments as call call_1_1");
    }
}
