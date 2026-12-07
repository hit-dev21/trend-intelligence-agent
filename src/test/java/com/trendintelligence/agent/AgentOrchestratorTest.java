package com.trendintelligence.agent;

import com.trendintelligence.agent.ai.AiClient;
import com.trendintelligence.agent.ai.AiClientException;
import com.trendintelligence.agent.ai.AiMessage;
import com.trendintelligence.agent.ai.AiReply;
import com.trendintelligence.agent.ai.AiRequest;
import com.trendintelligence.agent.ai.AiUsage;
import com.trendintelligence.tools.FakeTool;
import com.trendintelligence.tools.ToolCall;
import com.trendintelligence.tools.ToolDefinition;
import com.trendintelligence.tools.ToolExecutionException;
import com.trendintelligence.tools.ToolExecutionResult;
import com.trendintelligence.tools.ToolExecutor;
import com.trendintelligence.tools.ToolRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Drives the loop with a scripted AI and a fake tool; no AI provider, browser or network is used. */
class AgentOrchestratorTest {

    private final FakeTool search = new FakeTool("search", args -> "results for " + args.get("query"));
    private final ToolRegistry registry = new ToolRegistry(List.of(search));
    private final ToolExecutor executor = new ToolExecutor(registry);

    /**
     * Replies in order; when the script runs out it keeps requesting the search tool, each time with a
     * new query (an identical repeated call would be answered as a duplicate instead of being run).
     */
    private static final class ScriptedAi implements AiClient {
        private final Deque<AiReply> replies;
        private final List<AiRequest> requests = new ArrayList<>();

        ScriptedAi(AiReply... replies) {
            this.replies = new ArrayDeque<>(Arrays.asList(replies));
        }

        @Override
        public AiReply complete(AiRequest request) {
            requests.add(request);
            AiReply next = replies.poll();
            return next != null ? next : toolCall("again", "search", "more " + requests.size());
        }
    }

    private static AiReply toolCall(String id, String tool, String query) {
        return new AiReply(null, List.of(new ToolCall(id, tool, Map.of("query", query))));
    }

    private AgentOrchestrator orchestrator(AiClient ai, int maxIterations, int maxToolCalls) {
        return orchestrator(ai, maxIterations, maxToolCalls, 8_000);
    }

    private AgentOrchestrator orchestrator(AiClient ai, int maxIterations, int maxToolCalls, int maxToolResultLength) {
        AgentProperties properties = new AgentProperties(maxIterations, maxToolCalls, Duration.ofSeconds(30),
                Duration.ofSeconds(5), maxToolResultLength);
        return new AgentOrchestrator(ai, registry, executor, properties);
    }

    @Test
    void finalAnswerWithoutToolCallsCompletesImmediately() {
        ScriptedAi ai = new ScriptedAi(AiReply.finalAnswer("Nothing to research"));

        AgentResponse response = orchestrator(ai, 5, 5).run("Find gym trends");

        assertThat(response.status()).isEqualTo(AgentResponse.Status.COMPLETED);
        assertThat(response.answer()).isEqualTo("Nothing to research");
        assertThat(response.iterations()).isEqualTo(1);
        assertThat(response.toolCalls()).isEmpty();

        AiRequest first = ai.requests.getFirst();
        assertThat(first.messages()).extracting(AiMessage::role)
                .containsExactly(AiMessage.Role.SYSTEM, AiMessage.Role.USER);
        assertThat(first.messages().get(1).content()).isEqualTo("Find gym trends");
        assertThat(first.tools()).extracting(ToolDefinition::name).containsExactly("search");
    }

    @Test
    void toolResultIsSentBackToTheAiBeforeItAnswers() {
        ScriptedAi ai = new ScriptedAi(toolCall("c1", "search", "gyms"), AiReply.finalAnswer("Done"));

        AgentResponse response = orchestrator(ai, 5, 5).run("Find gym trends");

        assertThat(response.status()).isEqualTo(AgentResponse.Status.COMPLETED);
        assertThat(response.answer()).isEqualTo("Done");
        assertThat(response.iterations()).isEqualTo(2);
        assertThat(response.toolCalls()).singleElement()
                .satisfies(s -> assertThat(s.status()).isEqualTo(ToolExecutionResult.Status.SUCCESS));
        assertThat(search.calls()).containsExactly(Map.of("query", "gyms"));

        AiMessage toolMessage = ai.requests.get(1).messages().getLast();
        assertThat(toolMessage.role()).isEqualTo(AiMessage.Role.TOOL);
        assertThat(toolMessage.toolCallId()).isEqualTo("c1");
        assertThat(toolMessage.content()).isEqualTo("results for gyms");
    }

    @Test
    void stopsAtTheIterationLimit() {
        ScriptedAi ai = new ScriptedAi(); // never gives a final answer

        AgentResponse response = orchestrator(ai, 3, 10).run("Loop forever");

        assertThat(response.status()).isEqualTo(AgentResponse.Status.ITERATION_LIMIT_REACHED);
        assertThat(response.iterations()).isEqualTo(3);
        assertThat(ai.requests).hasSize(3);
        assertThat(search.calls()).hasSize(3);
    }

    @Test
    void toolCallsBeyondTheLimitAreAnsweredButNotRun() {
        AiReply twoCalls = new AiReply(null, List.of(
                new ToolCall("c1", "search", Map.of("query", "one")),
                new ToolCall("c2", "search", Map.of("query", "two"))));
        ScriptedAi ai = new ScriptedAi(twoCalls, AiReply.finalAnswer("Done"));

        AgentResponse response = orchestrator(ai, 5, 1).run("Research");

        assertThat(response.toolCalls()).extracting(AgentResponse.ToolCallSummary::status)
                .containsExactly(ToolExecutionResult.Status.SUCCESS, ToolExecutionResult.Status.REJECTED);
        assertThat(search.calls()).hasSize(1);
        List<AiMessage> secondRequest = ai.requests.get(1).messages();
        assertThat(secondRequest.getLast().toolCallId()).isEqualTo("c2");
        assertThat(secondRequest.getLast().content()).startsWith("ERROR (REJECTED)");
    }

    @Test
    void unknownToolIsReportedToTheAiAndTheLoopContinues() {
        ScriptedAi ai = new ScriptedAi(toolCall("c1", "delete_files", "x"), AiReply.finalAnswer("Recovered"));

        AgentResponse response = orchestrator(ai, 5, 5).run("Research");

        assertThat(response.status()).isEqualTo(AgentResponse.Status.COMPLETED);
        assertThat(response.toolCalls()).singleElement()
                .satisfies(s -> assertThat(s.status()).isEqualTo(ToolExecutionResult.Status.INVALID_REQUEST));
        assertThat(ai.requests.get(1).messages().getLast().content()).startsWith("ERROR (INVALID_REQUEST)");
    }

    @Test
    void toolCallsWithoutIdsGetGeneratedIds() {
        ScriptedAi ai = new ScriptedAi(toolCall(null, "search", "gyms"), AiReply.finalAnswer("Done"));

        orchestrator(ai, 5, 5).run("Research");

        List<AiMessage> secondRequest = ai.requests.get(1).messages();
        AiMessage assistant = secondRequest.get(secondRequest.size() - 2);
        AiMessage toolResult = secondRequest.getLast();
        assertThat(assistant.toolCalls().getFirst().id()).isEqualTo("call_1_1");
        assertThat(toolResult.toolCallId()).isEqualTo("call_1_1");
    }

    @Test
    void aiProviderFailurePropagates() {
        AiClient failing = request -> {
            throw new AiClientException("No AI provider is configured yet");
        };

        assertThatThrownBy(() -> orchestrator(failing, 5, 5).run("Research"))
                .isInstanceOf(AiClientException.class)
                .hasMessage("No AI provider is configured yet");
    }

    @Test
    void identicalCallIsNotRunTwiceAndPointsToTheEarlierResult() {
        ScriptedAi ai = new ScriptedAi(toolCall("c1", "search", "gyms"), toolCall("c2", "search", "gyms"),
                AiReply.finalAnswer("Done"));

        AgentResponse response = orchestrator(ai, 5, 5).run("Research");

        assertThat(search.calls()).hasSize(1);
        assertThat(response.toolCalls()).extracting(AgentResponse.ToolCallSummary::status)
                .containsExactly(ToolExecutionResult.Status.SUCCESS, ToolExecutionResult.Status.DUPLICATE);
        AiMessage duplicate = ai.requests.get(2).messages().getLast();
        assertThat(duplicate.toolCallId()).isEqualTo("c2");
        assertThat(duplicate.content()).contains("call c1").doesNotStartWith("ERROR");
    }

    @Test
    void failedCallMayBeRetried() {
        FakeTool flaky = new FakeTool("flaky", new Function<>() {
            private int calls;

            @Override
            public String apply(Map<String, String> args) {
                if (calls++ == 0) {
                    throw new ToolExecutionException("temporary failure");
                }
                return "ok";
            }
        });
        ToolRegistry flakyRegistry = new ToolRegistry(List.of(flaky));
        ScriptedAi ai = new ScriptedAi(toolCall("c1", "flaky", "x"), toolCall("c2", "flaky", "x"),
                AiReply.finalAnswer("Done"));
        AgentOrchestrator orchestrator = new AgentOrchestrator(ai, flakyRegistry, new ToolExecutor(flakyRegistry),
                new AgentProperties(5, 5, Duration.ofSeconds(30), Duration.ofSeconds(5), 8_000));

        AgentResponse response = orchestrator.run("Research");

        assertThat(flaky.calls()).hasSize(2);
        assertThat(response.toolCalls()).extracting(AgentResponse.ToolCallSummary::status)
                .containsExactly(ToolExecutionResult.Status.FAILED, ToolExecutionResult.Status.SUCCESS);
    }

    @Test
    void longToolResultsAreCutBeforeTheyReachTheAi() {
        FakeTool big = new FakeTool("big", args -> "x".repeat(5_000));
        ToolRegistry bigRegistry = new ToolRegistry(List.of(big));
        ScriptedAi ai = new ScriptedAi(toolCall("c1", "big", "x"), AiReply.finalAnswer("Done"));
        AgentOrchestrator orchestrator = new AgentOrchestrator(ai, bigRegistry, new ToolExecutor(bigRegistry),
                new AgentProperties(5, 5, Duration.ofSeconds(30), Duration.ofSeconds(5), 1_000));

        orchestrator.run("Research");

        String sent = ai.requests.get(1).messages().getLast().content();
        assertThat(sent).startsWith("x".repeat(1_000))
                .endsWith("[truncated: the result was longer than 1000 characters]")
                .hasSizeLessThan(1_100);
    }

    @Test
    void usageIsSummedAndEveryCallIsTaggedWithTheOperation() {
        ScriptedAi ai = new ScriptedAi(
                new AiReply(null, List.of(new ToolCall("c1", "search", Map.of("query", "gyms"))),
                        new AiUsage("gpt-test", 1_000L, 0L, 40L)),
                new AiReply("Done", List.of(), new AiUsage("gpt-test", 1_100L, 1_024L, 60L)));

        AgentResponse response = orchestrator(ai, 5, 5).run("Research");

        assertThat(response.usage()).isEqualTo(new AgentResponse.Usage(2, 2_100, 1_024, 100));
        assertThat(ai.requests).allSatisfy(request -> {
            assertThat(request.operation()).isEqualTo(AgentOrchestrator.OPERATION);
            assertThat(request.tools()).extracting(ToolDefinition::name).containsExactly("search");
            assertThat(request.messages().getFirst().content()).isEqualTo(AgentOrchestrator.SYSTEM_PROMPT);
        });
    }

    @Test
    void repliesWithoutUsageCountAsCallsWithZeroTokens() {
        ScriptedAi ai = new ScriptedAi(AiReply.finalAnswer("Done"));

        AgentResponse response = orchestrator(ai, 5, 5).run("Research");

        assertThat(response.usage()).isEqualTo(new AgentResponse.Usage(1, 0, 0, 0));
    }
}
