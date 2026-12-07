package com.trendintelligence.agent;

import com.trendintelligence.tools.ToolExecutionResult;

import java.util.List;

/**
 * Result of one agent run.
 *
 * @param answer     the AI's final answer, or its last text if the run stopped at a limit (may be null)
 * @param iterations how many times the AI was called
 * @param toolCalls  every tool call the AI requested, in order, with its outcome
 * @param usage      tokens used by this run's AI calls, as reported by the provider
 */
public record AgentResponse(Status status, String answer, int iterations, List<ToolCallSummary> toolCalls,
        Usage usage) {

    public enum Status {
        /** The AI gave a final answer. */
        COMPLETED,
        /** The AI was still requesting tools when the iteration limit was reached. */
        ITERATION_LIMIT_REACHED,
        /** The run's total time limit was reached. */
        TIMED_OUT
    }

    public record ToolCallSummary(String toolName, ToolExecutionResult.Status status, long durationMillis) {

        static ToolCallSummary of(ToolExecutionResult result) {
            return new ToolCallSummary(result.toolName(), result.status(), result.durationMillis());
        }
    }

    /**
     * @param aiCalls           model calls that returned a reply
     * @param cachedInputTokens part of inputTokens served from the provider's prompt cache
     */
    public record Usage(long aiCalls, long inputTokens, long cachedInputTokens, long outputTokens) {
    }

    public AgentResponse {
        toolCalls = List.copyOf(toolCalls);
    }
}
