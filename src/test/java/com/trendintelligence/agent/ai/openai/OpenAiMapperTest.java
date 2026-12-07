package com.trendintelligence.agent.ai.openai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trendintelligence.agent.ai.AiMessage;
import com.trendintelligence.agent.ai.AiReply;
import com.trendintelligence.agent.ai.AiRequest;
import com.trendintelligence.tools.FakeTool;
import com.trendintelligence.tools.ToolCall;
import com.trendintelligence.tools.ToolDefinition;
import com.trendintelligence.tools.ToolExecutionResult;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class OpenAiMapperTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final OpenAiMapper mapper = new OpenAiMapper(objectMapper);
    private final List<ToolDefinition> tools = List.of(
            new FakeTool("search", args -> "").definition(),
            new FakeTool("inspect", args -> "").definition());

    private JsonNode body(List<AiMessage> messages, List<ToolDefinition> toolDefinitions) throws Exception {
        return objectMapper.readTree(mapper.requestBody("gpt-test", 800,
                new AiRequest(messages, toolDefinitions, Duration.ofSeconds(5))));
    }

    @Test
    void promptPrefixStaysIdenticalAcrossCallsForPromptCaching() throws Exception {
        List<AiMessage> first = List.of(AiMessage.system("Stable instructions"), AiMessage.user("Objective"));
        List<AiMessage> second = List.of(AiMessage.system("Stable instructions"), AiMessage.user("Objective"),
                AiMessage.assistant(null, List.of(new ToolCall("c1", "search", Map.of("query", "x")))),
                AiMessage.toolResult(new ToolExecutionResult("c1", "search", ToolExecutionResult.Status.SUCCESS,
                        "result", 1)));

        JsonNode a = body(first, tools);
        JsonNode b = body(second, tools);

        assertThat(b.get("tools")).isEqualTo(a.get("tools"));
        assertThat(b.get("messages").get(0)).isEqualTo(a.get("messages").get(0));
        assertThat(b.get("messages").get(1)).isEqualTo(a.get("messages").get(1));
        assertThat(mapper.requestBody("gpt-test", 800, new AiRequest(first, tools, Duration.ofSeconds(1))))
                .as("same input, byte-identical request")
                .isEqualTo(mapper.requestBody("gpt-test", 800, new AiRequest(first, tools, Duration.ofSeconds(9))));
        assertThat(a.at("/tools/0/function/name").asText()).isEqualTo("search");
        assertThat(a.at("/tools/1/function/name").asText()).isEqualTo("inspect");
    }

    @Test
    void noToolsMeansNoToolsField() throws Exception {
        JsonNode body = body(List.of(AiMessage.user("hi")), List.of());

        assertThat(body.has("tools")).isFalse();
        assertThat(body.get("max_completion_tokens").asInt()).isEqualTo(800);
    }

    @Test
    void refusalIsReturnedAsContent() {
        AiReply reply = mapper.reply("""
                {"model":"gpt-test","choices":[{"message":{"role":"assistant","content":null,
                 "refusal":"I can't help with that."},"finish_reason":"stop"}]}""", "gpt-test");

        assertThat(reply.content()).isEqualTo("I can't help with that.");
        assertThat(reply.toolCalls()).isEmpty();
    }

    @Test
    void missingUsageAndUnsafeModelNamesAreHandled() {
        AiReply reply = mapper.reply("""
                {"model":"evil\\nINFO fake log line","choices":[{"message":{"content":"ok"}}]}""", "gpt-test");

        assertThat(reply.usage().model()).isEqualTo("gpt-test");
        assertThat(reply.usage().inputTokens()).isNull();
        assertThat(reply.usage().cachedInputTokens()).isNull();
        assertThat(reply.usage().outputTokens()).isNull();
    }

    @Test
    void negativeOrNonNumericTokenCountsAreIgnored() {
        AiReply reply = mapper.reply("""
                {"choices":[{"message":{"content":"ok"}}],
                 "usage":{"prompt_tokens":-5,"completion_tokens":"12","prompt_tokens_details":{"cached_tokens":3}}}""",
                "gpt-test");

        assertThat(reply.usage().inputTokens()).isNull();
        assertThat(reply.usage().outputTokens()).isNull();
        assertThat(reply.usage().cachedInputTokens()).isEqualTo(3);
    }

    @Test
    void tooManyToolCallsInOneReplyAreCut() {
        String calls = IntStream.range(0, 40)
                .mapToObj(i -> "{\"id\":\"c" + i + "\",\"type\":\"function\",\"function\":{\"name\":\"search\","
                        + "\"arguments\":\"{}\"}}")
                .collect(Collectors.joining(","));

        AiReply reply = mapper.reply("{\"choices\":[{\"message\":{\"tool_calls\":[" + calls + "]}}]}", "gpt-test");

        assertThat(reply.toolCalls()).hasSize(OpenAiMapper.MAX_TOOL_CALLS_PER_REPLY);
    }

    @Test
    void toolCallsWithoutANameAreIgnoredAndMissingArgumentsAreEmpty() {
        AiReply reply = mapper.reply("""
                {"choices":[{"message":{"tool_calls":[
                  {"id":"c1","type":"function","function":{"arguments":"{}"}},
                  {"id":"c2","function":{"name":"search"}}]}}]}""", "gpt-test");

        assertThat(reply.toolCalls()).singleElement().satisfies(call -> {
            assertThat(call.id()).isEqualTo("c2");
            assertThat(call.arguments()).isEmpty();
        });
    }

    @Test
    void errorSummaryKeepsOnlyTypeAndCode() {
        assertThat(mapper.errorSummary("""
                {"error":{"message":"Incorrect API key provided: sk-abc","type":"invalid_request_error",
                 "code":"invalid_api_key"}}""")).isEqualTo("invalid_request_error/invalid_api_key");
        assertThat(mapper.errorSummary("<html>Bad gateway</html>")).isEqualTo("unknown/unknown");
        assertThat(mapper.errorSummary("{\"error\":{\"type\":\"a b\\nc\"}}")).isEqualTo("unknown/unknown");
    }
}
