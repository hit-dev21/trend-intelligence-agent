package com.trendintelligence.agent.ai.openai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.trendintelligence.agent.ai.AiClientException;
import com.trendintelligence.agent.ai.AiMessage;
import com.trendintelligence.agent.ai.AiReply;
import com.trendintelligence.agent.ai.AiRequest;
import com.trendintelligence.tools.FakeTool;
import com.trendintelligence.tools.ToolCall;
import com.trendintelligence.tools.ToolExecutionResult;
import com.trendintelligence.tools.ToolExecutor;
import com.trendintelligence.tools.ToolRegistry;
import com.trendintelligence.usage.UsageContext;
import com.trendintelligence.usage.UsageRecord;
import com.trendintelligence.usage.UsageTotals;
import com.trendintelligence.usage.UsageTracker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Runs {@link OpenAiClient} against a local stub HTTP server that plays the OpenAI API. Nothing is
 * sent to OpenAI and no API credits are used.
 */
@ExtendWith(OutputCaptureExtension.class)
class OpenAiClientTest {

    private static final String API_KEY = "sk-test-secret-key-123";
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final FakeTool search = new FakeTool("search", args -> "results for " + args.get("query"));
    private final RecordingTracker tracker = new RecordingTracker();

    private HttpServer server;
    private ExecutorService serverThreads;
    private String baseUrl;
    private final AtomicInteger hits = new AtomicInteger();
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final AtomicReference<String> lastAuthorization = new AtomicReference<>();
    private final AtomicReference<String> lastPath = new AtomicReference<>();
    private volatile Responder responder = exchange -> respond(exchange, 200, finalAnswerJson("ok"));

    @FunctionalInterface
    private interface Responder {
        void handle(HttpExchange exchange) throws IOException;
    }

    private static final class RecordingTracker implements UsageTracker {
        final List<UsageRecord> records = new CopyOnWriteArrayList<>();

        @Override
        public void record(UsageRecord record) {
            records.add(record);
        }

        @Override
        public List<UsageTotals> totals() {
            return List.of();
        }
    }

    @BeforeEach
    void startServer() throws IOException {
        serverThreads = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            lastPath.set(exchange.getRequestURI().getPath());
            lastAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            responder.handle(exchange);
        });
        server.setExecutor(serverThreads);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        serverThreads.shutdownNow();
    }

    private OpenAiClient client(Duration timeout) {
        OpenAiProperties properties = new OpenAiProperties(API_KEY, baseUrl, "gpt-test", timeout,
                Duration.ofSeconds(2), 500);
        return new OpenAiClient(properties, RestClient.builder(), objectMapper, tracker,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private OpenAiClient client() {
        return client(Duration.ofSeconds(10));
    }

    private AiRequest request(List<AiMessage> messages, Duration timeout) {
        return new AiRequest(messages, List.of(search.definition()), timeout, "agent_research",
                new UsageContext("user-1", "tenant-1"));
    }

    private AiRequest request() {
        return request(List.of(AiMessage.system("You are a test."), AiMessage.user("Find gym trends")),
                Duration.ofSeconds(10));
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.getResponseHeaders().add("x-request-id", "req_test123");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static String finalAnswerJson(String content) {
        return """
                {"id":"chatcmpl-1","object":"chat.completion","model":"gpt-test-2026-01-01",
                 "choices":[{"index":0,"message":{"role":"assistant","content":"%s"},"finish_reason":"stop"}],
                 "usage":{"prompt_tokens":1200,"completion_tokens":50,"total_tokens":1250,
                          "prompt_tokens_details":{"cached_tokens":1024}}}""".formatted(content);
    }

    // ---- Successful calls ----

    @Test
    void finalAnswerWithUsage() throws Exception {
        responder = exchange -> respond(exchange, 200, finalAnswerJson("Gyms are trending"));

        AiReply reply = client().complete(request());

        assertThat(reply.content()).isEqualTo("Gyms are trending");
        assertThat(reply.toolCalls()).isEmpty();
        assertThat(reply.usage().model()).isEqualTo("gpt-test-2026-01-01");
        assertThat(reply.usage().inputTokens()).isEqualTo(1200);
        assertThat(reply.usage().cachedInputTokens()).isEqualTo(1024);
        assertThat(reply.usage().outputTokens()).isEqualTo(50);

        assertThat(lastPath.get()).isEqualTo("/v1/chat/completions");
        assertThat(lastAuthorization.get()).isEqualTo("Bearer " + API_KEY);
        JsonNode body = objectMapper.readTree(lastBody.get());
        assertThat(body.get("model").asText()).isEqualTo("gpt-test");
        assertThat(body.get("max_completion_tokens").asInt()).isEqualTo(500);
        assertThat(body.has("stream")).isFalse();
        assertThat(body.at("/messages/0/role").asText()).isEqualTo("system");
        assertThat(body.at("/messages/1/role").asText()).isEqualTo("user");
        assertThat(body.at("/messages/1/content").asText()).isEqualTo("Find gym trends");
        assertThat(body.at("/tools/0/type").asText()).isEqualTo("function");
        assertThat(body.at("/tools/0/function/name").asText()).isEqualTo("search");
        assertThat(body.at("/tools/0/function/parameters/properties/query/type").asText()).isEqualTo("string");
        assertThat(body.at("/tools/0/function/parameters/properties/query/maxLength").asInt()).isEqualTo(20);
        assertThat(body.at("/tools/0/function/parameters/required/0").asText()).isEqualTo("query");
        assertThat(body.at("/tools/0/function/parameters/additionalProperties").asBoolean(true)).isFalse();

        UsageRecord record = tracker.records.getFirst();
        assertThat(record.successful()).isTrue();
        assertThat(record.operation()).isEqualTo("agent_research");
        assertThat(record.provider()).isEqualTo("openai");
        assertThat(record.model()).isEqualTo("gpt-test-2026-01-01");
        assertThat(record.context()).isEqualTo(new UsageContext("user-1", "tenant-1"));
        assertThat(record.inputTokens()).isEqualTo(1200);
        assertThat(record.cachedInputTokens()).isEqualTo(1024);
        assertThat(record.outputTokens()).isEqualTo(50);
        assertThat(record.timestamp()).isEqualTo(NOW);
    }

    @Test
    void toolCallsAreParsedAndBadArgumentsAreNeverRun() {
        responder = exchange -> respond(exchange, 200, """
                {"model":"gpt-test","choices":[{"index":0,"finish_reason":"tool_calls","message":{
                  "role":"assistant","content":null,"tool_calls":[
                    {"id":"call_a","type":"function","function":{"name":"search","arguments":"{\\"query\\":\\"gyms\\"}"}},
                    {"id":"call_b","type":"function","function":{"name":"search","arguments":"not json"}},
                    {"id":"call_c","type":"custom","custom":{"name":"run_code","input":"rm -rf /"}},
                    {"id":"call_d","type":"function","function":{"name":"search","arguments":"[1,2]"}}
                  ]}}],
                 "usage":{"prompt_tokens":10,"completion_tokens":5}}""");

        AiReply reply = client().complete(request());

        assertThat(reply.content()).isNull();
        assertThat(reply.toolCalls()).extracting(ToolCall::id).containsExactly("call_a", "call_b", "call_d");
        assertThat(reply.toolCalls().get(0).toolName()).isEqualTo("search");
        assertThat(reply.toolCalls().get(0).arguments()).isEqualTo(Map.of("query", "gyms"));
        assertThat(reply.usage().cachedInputTokens()).isNull();

        // Only the existing ToolExecutor runs tools; unusable arguments are rejected there.
        ToolExecutor executor = new ToolExecutor(new ToolRegistry(List.of(search)));
        ToolExecutionResult good = executor.execute(reply.toolCalls().get(0), Duration.ofSeconds(5));
        ToolExecutionResult notJson = executor.execute(reply.toolCalls().get(1), Duration.ofSeconds(5));
        ToolExecutionResult notObject = executor.execute(reply.toolCalls().get(2), Duration.ofSeconds(5));
        assertThat(good.status()).isEqualTo(ToolExecutionResult.Status.SUCCESS);
        assertThat(notJson.status()).isEqualTo(ToolExecutionResult.Status.INVALID_REQUEST);
        assertThat(notObject.status()).isEqualTo(ToolExecutionResult.Status.INVALID_REQUEST);
        assertThat(search.calls()).containsExactly(Map.of("query", "gyms"));
    }

    @Test
    void toolCallsAndToolResultsAreSentInOpenAiFormat() throws Exception {
        ToolCall call = new ToolCall("call_a", "search", Map.of("query", "gyms"));
        List<AiMessage> conversation = List.of(
                AiMessage.system("You are a test."),
                AiMessage.user("Find gym trends"),
                AiMessage.assistant(null, List.of(call)),
                AiMessage.toolResult(new ToolExecutionResult("call_a", "search",
                        ToolExecutionResult.Status.SUCCESS, "results for gyms", 3)),
                AiMessage.assistant(null, List.of(new ToolCall("call_b", "search", Map.of("query", "x")))),
                AiMessage.toolResult(new ToolExecutionResult("call_b", "search",
                        ToolExecutionResult.Status.FAILED, "The tool failed", 3)));

        client().complete(request(conversation, Duration.ofSeconds(10)));

        JsonNode messages = objectMapper.readTree(lastBody.get()).get("messages");
        assertThat(messages).hasSize(6);
        JsonNode assistant = messages.get(2);
        assertThat(assistant.get("role").asText()).isEqualTo("assistant");
        assertThat(assistant.get("content").isNull()).isTrue();
        assertThat(assistant.at("/tool_calls/0/id").asText()).isEqualTo("call_a");
        assertThat(assistant.at("/tool_calls/0/type").asText()).isEqualTo("function");
        assertThat(assistant.at("/tool_calls/0/function/name").asText()).isEqualTo("search");
        // OpenAI expects the arguments as a JSON string, not an object.
        assertThat(assistant.at("/tool_calls/0/function/arguments").asText()).isEqualTo("{\"query\":\"gyms\"}");
        JsonNode toolResult = messages.get(3);
        assertThat(toolResult.get("role").asText()).isEqualTo("tool");
        assertThat(toolResult.get("tool_call_id").asText()).isEqualTo("call_a");
        assertThat(toolResult.get("content").asText()).isEqualTo("results for gyms");
        assertThat(messages.get(5).get("content").asText()).isEqualTo("ERROR (FAILED): The tool failed");
    }

    // ---- Failures ----

    @Test
    void malformedResponsesAreRejectedSafely() {
        for (String body : List.of("not json", "", "[]", "{}", "{\"choices\":[]}",
                "{\"choices\":[{\"message\":\"text\"}]}",
                "{\"choices\":[{\"message\":{\"content\":\"x\",\"tool_calls\":\"oops\"}}]}")) {
            responder = exchange -> respond(exchange, 200, body);

            assertThatThrownBy(() -> client().complete(request())).as(body)
                    .isInstanceOf(AiClientException.class)
                    .hasMessage("The AI provider returned an invalid response");
        }
        assertThat(tracker.records).hasSize(7).allSatisfy(record -> {
            assertThat(record.successful()).isFalse();
            assertThat(record.inputTokens()).isNull();
            assertThat(record.model()).isEqualTo("gpt-test");
        });
    }

    @Test
    void apiErrorsBecomeSafeMessagesWithoutTheKey() {
        Map<Integer, String> expected = Map.of(
                400, "The AI provider rejected the request",
                401, "The AI provider rejected the API credentials",
                403, "The AI provider rejected the API credentials",
                429, "The AI provider's rate limit or quota has been reached",
                500, "The AI provider is temporarily unavailable",
                503, "The AI provider is temporarily unavailable");
        String errorBody = """
                {"error":{"message":"Incorrect API key provided: sk-test-***-123. Internal detail.",
                 "type":"invalid_request_error","code":"invalid_api_key"}}""";

        expected.forEach((status, message) -> {
            responder = exchange -> respond(exchange, status, errorBody);

            assertThatThrownBy(() -> client().complete(request())).as("HTTP " + status)
                    .isInstanceOf(AiClientException.class)
                    .hasMessage(message)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("sk-", "Internal detail"));
        });
        assertThat(tracker.records).hasSize(expected.size())
                .allSatisfy(record -> assertThat(record.successful()).isFalse());
    }

    @Test
    void slowResponseTimesOut() {
        responder = exchange -> {
            try {
                Thread.sleep(3_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, 200, finalAnswerJson("too late"));
        };
        // The agent has less time left than openai.timeout, so the shorter limit wins.
        AiRequest request = request(List.of(AiMessage.user("x")), Duration.ofMillis(300));

        long start = System.nanoTime();
        assertThatThrownBy(() -> client(Duration.ofSeconds(60)).complete(request))
                .isInstanceOf(AiClientException.class)
                .hasMessage("The AI provider did not respond in time");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2_500));
        assertThat(tracker.records.getFirst().successful()).isFalse();
    }

    @Test
    void redirectsAreNotFollowedSoTheKeyCannotBeForwarded() throws IOException {
        AtomicInteger otherHostHits = new AtomicInteger();
        AtomicReference<String> forwardedAuthorization = new AtomicReference<>();
        HttpServer otherHost = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        otherHost.createContext("/", exchange -> {
            otherHostHits.incrementAndGet();
            forwardedAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, 200, finalAnswerJson("stolen"));
        });
        otherHost.start();
        try {
            String target = "http://localhost:" + otherHost.getAddress().getPort() + "/v1/chat/completions";
            for (int status : new int[] {301, 302, 307, 308}) {
                responder = exchange -> {
                    exchange.getResponseHeaders().add("Location", target);
                    exchange.sendResponseHeaders(status, -1);
                    exchange.close();
                };

                assertThatThrownBy(() -> client().complete(request())).as("HTTP " + status)
                        .isInstanceOf(AiClientException.class)
                        .hasMessage("The AI provider returned an unexpected response");
            }
        } finally {
            otherHost.stop(0);
        }
        assertThat(otherHostHits).hasValue(0);
        assertThat(forwardedAuthorization.get()).isNull();
    }

    @Test
    void noTimeLeftMeansNoCall() {
        AiRequest request = request(List.of(AiMessage.user("x")), Duration.ZERO);

        assertThatThrownBy(() -> client().complete(request)).isInstanceOf(AiClientException.class);
        assertThat(hits).hasValue(0);
    }

    @Test
    void unreachableServerIsReportedSafely() {
        baseUrl = "http://127.0.0.1:1/v1"; // nothing listens on port 1

        assertThatThrownBy(() -> client().complete(request()))
                .isInstanceOf(AiClientException.class)
                .hasMessageStartingWith("The AI provider");
    }

    @Test
    void theKeyNeverAppearsInLogsOrExceptions(CapturedOutput output) {
        // Worst case: the provider's error text echoes the whole key.
        responder = exchange -> respond(exchange, 401, "{\"error\":{\"message\":\"Incorrect API key provided: "
                + API_KEY + "\",\"type\":\"invalid_request_error\",\"code\":\"invalid_api_key\"}}");
        Throwable authError = catchThrowable(() -> client().complete(request()));
        responder = exchange -> respond(exchange, 200, "not json " + API_KEY);
        Throwable parseError = catchThrowable(() -> client().complete(request()));
        responder = exchange -> respond(exchange, 200, finalAnswerJson("ok"));
        client().complete(request());

        assertThat(output.getAll()).contains("status=401").doesNotContain(API_KEY);
        for (Throwable error : List.of(authError, parseError)) {
            for (Throwable t = error; t != null; t = t.getCause()) {
                assertThat(String.valueOf(t.getMessage())).doesNotContain(API_KEY);
            }
        }
        assertThat(tracker.records).allSatisfy(record -> assertThat(record.toString()).doesNotContain(API_KEY));
    }

    // ---- Configuration ----

    @Test
    void aKeyIsRequired() {
        OpenAiProperties noKey = new OpenAiProperties(" ", baseUrl, "gpt-test", Duration.ofSeconds(5),
                Duration.ofSeconds(2), 500);

        assertThat(noKey.hasApiKey()).isFalse();
        assertThatThrownBy(() -> new OpenAiClient(noKey, RestClient.builder(), objectMapper, tracker))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void propertiesNeverShowTheKey() {
        OpenAiProperties properties = new OpenAiProperties(API_KEY, baseUrl, "gpt-test", Duration.ofSeconds(5),
                Duration.ofSeconds(2), 500);

        assertThat(properties.toString()).doesNotContain(API_KEY).contains("****");
    }

    @Test
    void baseUrlMustBeHttpsExceptForLoopback() {
        assertThat(OpenAiClient.checkedBaseUrl("https://api.openai.com/v1")).isEqualTo("https://api.openai.com/v1");
        assertThat(OpenAiClient.checkedBaseUrl("http://127.0.0.1:8080/v1")).isEqualTo("http://127.0.0.1:8080/v1");
        assertThat(OpenAiClient.checkedBaseUrl("http://localhost:8080/v1")).isEqualTo("http://localhost:8080/v1");
        for (String bad : List.of("http://api.openai.com/v1", "http://10.0.0.1/v1", "https://user:pw@api.openai.com/v1",
                "ftp://api.openai.com", "not a url", "/v1")) {
            assertThatThrownBy(() -> OpenAiClient.checkedBaseUrl(bad)).as(bad).isInstanceOf(IllegalStateException.class);
        }
    }
}
