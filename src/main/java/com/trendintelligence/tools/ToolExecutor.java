package com.trendintelligence.tools;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The only path from an AI tool call to Java code: looks the tool up in {@link ToolRegistry},
 * validates the arguments against its {@link ToolDefinition}, runs it with a time limit and turns
 * every outcome into a {@link ToolExecutionResult}. It never throws for a bad call, so the agent
 * loop can report the problem to the AI and let it correct itself.
 */
@Component
public class ToolExecutor {

    private static final Logger log = LoggerFactory.getLogger(ToolExecutor.class);

    private static final int MAX_ECHOED_NAME_LENGTH = 64;

    private final ToolRegistry registry;

    /** One virtual thread per tool run, so a time limit can be enforced without blocking a pool. */
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public ToolExecutor(ToolRegistry registry) {
        this.registry = registry;
    }

    public ToolExecutionResult execute(ToolCall call, Duration timeout) {
        long start = System.nanoTime();

        Optional<ResearchTool> found = registry.find(call.toolName());
        if (found.isEmpty()) {
            return result(call, ToolExecutionResult.Status.INVALID_REQUEST,
                    "Unknown tool '" + shorten(call.toolName()) + "'. Available tools: "
                            + String.join(", ", registry.names()), start);
        }
        ResearchTool tool = found.get();

        Map<String, String> arguments;
        try {
            arguments = validateArguments(tool.definition(), call.arguments());
        } catch (InvalidArgumentException e) {
            return result(call, ToolExecutionResult.Status.INVALID_REQUEST, e.getMessage(), start);
        }

        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            return result(call, ToolExecutionResult.Status.REJECTED, "No time is left to run the tool", start);
        }

        Future<String> future = executor.submit(() -> tool.execute(arguments));
        try {
            String content = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return result(call, ToolExecutionResult.Status.SUCCESS, content == null ? "" : content, start);
        } catch (TimeoutException e) {
            future.cancel(true);
            return result(call, ToolExecutionResult.Status.TIMED_OUT,
                    "The tool did not finish within " + timeout.toMillis() + " ms", start);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return result(call, ToolExecutionResult.Status.FAILED, "Tool execution was interrupted", start);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof ToolExecutionException toolFailure) {
                return result(call, ToolExecutionResult.Status.FAILED, toolFailure.getMessage(), start);
            }
            // Unexpected errors may carry internal details: log them, tell the AI only that it failed.
            log.error("Tool {} failed unexpectedly", tool.definition().name(), cause);
            return result(call, ToolExecutionResult.Status.FAILED, "The tool failed unexpectedly", start);
        }
    }

    private static Map<String, String> validateArguments(ToolDefinition definition, Map<String, Object> raw) {
        Map<String, String> validated = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            ToolParameter parameter = definition.parameter(entry.getKey())
                    .orElseThrow(() -> new InvalidArgumentException("Unknown argument '" + shorten(entry.getKey())
                            + "' for tool " + definition.name()));
            if (!(entry.getValue() instanceof String value)) {
                throw new InvalidArgumentException("Argument '" + parameter.name() + "' must be a string");
            }
            if (value.length() > parameter.maxLength()) {
                throw new InvalidArgumentException("Argument '" + parameter.name() + "' must be at most "
                        + parameter.maxLength() + " characters");
            }
            validated.put(parameter.name(), value);
        }
        for (ToolParameter parameter : definition.parameters()) {
            String value = validated.get(parameter.name());
            if (parameter.required() && (value == null || value.isBlank())) {
                throw new InvalidArgumentException("Missing required argument '" + parameter.name() + "'");
            }
        }
        return Collections.unmodifiableMap(validated);
    }

    private static ToolExecutionResult result(ToolCall call, ToolExecutionResult.Status status, String content,
            long startNanos) {
        long durationMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        return new ToolExecutionResult(call.id(), call.toolName(), status, content, durationMillis);
    }

    /** Names come from the AI and are echoed back; keep them short. */
    private static String shorten(String value) {
        if (value == null) {
            return "null";
        }
        return value.length() <= MAX_ECHOED_NAME_LENGTH ? value : value.substring(0, MAX_ECHOED_NAME_LENGTH) + "...";
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    private static final class InvalidArgumentException extends RuntimeException {
        InvalidArgumentException(String message) {
            super(message);
        }
    }
}
