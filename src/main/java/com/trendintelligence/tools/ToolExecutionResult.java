package com.trendintelligence.tools;

/**
 * Outcome of one tool call, sent back to the AI as the tool's answer.
 *
 * @param content the tool output on success, otherwise a short safe explanation the AI can act on
 */
public record ToolExecutionResult(
        String callId,
        String toolName,
        Status status,
        String content,
        long durationMillis) {

    public enum Status {
        /** The tool ran and returned content. */
        SUCCESS,
        /** Unknown tool or invalid arguments; the tool was not run. */
        INVALID_REQUEST,
        /** Not run because a limit (tool calls, time) was reached. */
        REJECTED,
        /** The tool ran and failed. */
        FAILED,
        /** The tool did not finish in time. */
        TIMED_OUT
    }

    public static ToolExecutionResult rejected(ToolCall call, String reason) {
        return new ToolExecutionResult(call.id(), call.toolName(), Status.REJECTED, reason, 0);
    }

    public boolean successful() {
        return status == Status.SUCCESS;
    }
}
