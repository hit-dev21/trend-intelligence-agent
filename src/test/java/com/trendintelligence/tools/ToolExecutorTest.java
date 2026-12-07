package com.trendintelligence.tools;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ToolExecutorTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final FakeTool echo = new FakeTool("echo", args -> "echo:" + args.get("query"));
    private final FakeTool failing = new FakeTool("failing", args -> {
        throw new ToolExecutionException("The page could not be loaded");
    });
    private final FakeTool crashing = new FakeTool("crashing", args -> {
        throw new IllegalStateException("db password is hunter2");
    });
    private final FakeTool slow = new FakeTool("slow", args -> {
        try {
            Thread.sleep(10_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return "too late";
    });

    private final ToolExecutor executor =
            new ToolExecutor(new ToolRegistry(List.of(echo, failing, crashing, slow)));

    @AfterEach
    void shutdown() {
        executor.shutdown();
    }

    private static ToolCall call(String tool, Map<String, Object> arguments) {
        return new ToolCall("call_1", tool, arguments);
    }

    @Test
    void runsRegisteredToolWithValidatedArguments() {
        ToolExecutionResult result = executor.execute(call("echo", Map.of("query", "gyms", "note", "x")), TIMEOUT);

        assertThat(result.status()).isEqualTo(ToolExecutionResult.Status.SUCCESS);
        assertThat(result.content()).isEqualTo("echo:gyms");
        assertThat(result.callId()).isEqualTo("call_1");
        assertThat(echo.calls()).containsExactly(Map.of("query", "gyms", "note", "x"));
    }

    @Test
    void unknownToolIsRejectedAndListsAvailableTools() {
        ToolExecutionResult result = executor.execute(call("run_shell", Map.of("query", "rm -rf /")), TIMEOUT);

        assertThat(result.status()).isEqualTo(ToolExecutionResult.Status.INVALID_REQUEST);
        assertThat(result.content()).contains("run_shell", "echo");
    }

    @Test
    void undeclaredArgumentIsRejectedWithoutRunningTheTool() {
        ToolExecutionResult result = executor.execute(call("echo", Map.of("query", "a", "admin", "true")), TIMEOUT);

        assertThat(result.status()).isEqualTo(ToolExecutionResult.Status.INVALID_REQUEST);
        assertThat(echo.calls()).isEmpty();
    }

    @Test
    void missingOrBlankRequiredArgumentIsRejected() {
        assertThat(executor.execute(call("echo", Map.of("note", "x")), TIMEOUT).status())
                .isEqualTo(ToolExecutionResult.Status.INVALID_REQUEST);
        assertThat(executor.execute(call("echo", Map.of("query", "  ")), TIMEOUT).status())
                .isEqualTo(ToolExecutionResult.Status.INVALID_REQUEST);
        assertThat(executor.execute(call("echo", null), TIMEOUT).status())
                .isEqualTo(ToolExecutionResult.Status.INVALID_REQUEST);
        assertThat(echo.calls()).isEmpty();
    }

    @Test
    void nonStringOrNullArgumentIsRejected() {
        Map<String, Object> withNull = new HashMap<>();
        withNull.put("query", null);

        assertThat(executor.execute(call("echo", Map.of("query", 42)), TIMEOUT).status())
                .isEqualTo(ToolExecutionResult.Status.INVALID_REQUEST);
        assertThat(executor.execute(call("echo", withNull), TIMEOUT).status())
                .isEqualTo(ToolExecutionResult.Status.INVALID_REQUEST);
        assertThat(echo.calls()).isEmpty();
    }

    @Test
    void tooLongArgumentIsRejected() {
        ToolExecutionResult result = executor.execute(call("echo", Map.of("query", "x".repeat(21))), TIMEOUT);

        assertThat(result.status()).isEqualTo(ToolExecutionResult.Status.INVALID_REQUEST);
        assertThat(result.content()).contains("at most 20");
    }

    @Test
    void expectedToolFailureIsReportedWithItsSafeMessage() {
        ToolExecutionResult result = executor.execute(call("failing", Map.of("query", "a")), TIMEOUT);

        assertThat(result.status()).isEqualTo(ToolExecutionResult.Status.FAILED);
        assertThat(result.content()).isEqualTo("The page could not be loaded");
    }

    @Test
    void unexpectedToolFailureDoesNotLeakDetails() {
        ToolExecutionResult result = executor.execute(call("crashing", Map.of("query", "a")), TIMEOUT);

        assertThat(result.status()).isEqualTo(ToolExecutionResult.Status.FAILED);
        assertThat(result.content()).isEqualTo("The tool failed unexpectedly").doesNotContain("hunter2");
    }

    @Test
    void slowToolTimesOut() {
        ToolExecutionResult result = executor.execute(call("slow", Map.of("query", "a")), Duration.ofMillis(200));

        assertThat(result.status()).isEqualTo(ToolExecutionResult.Status.TIMED_OUT);
        assertThat(result.durationMillis()).isLessThan(5_000);
    }

    @Test
    void noTimeLeftMeansTheToolIsNotRun() {
        ToolExecutionResult result = executor.execute(call("echo", Map.of("query", "a")), Duration.ZERO);

        assertThat(result.status()).isEqualTo(ToolExecutionResult.Status.REJECTED);
        assertThat(echo.calls()).isEmpty();
    }
}
