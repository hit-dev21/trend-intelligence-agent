package com.trendintelligence.agent.ai;

import com.trendintelligence.tools.ToolCall;
import com.trendintelligence.tools.ToolExecutionResult;

import java.util.List;
import java.util.Objects;

/**
 * One message in the conversation with the AI, in a provider-neutral shape. A provider adapter
 * maps these to its own API format.
 *
 * @param content    text of the message; may be null for an assistant message that only calls tools
 * @param toolCalls  tool calls requested by the AI (ASSISTANT messages only)
 * @param toolCallId the call this message answers (TOOL messages only)
 */
public record AiMessage(Role role, String content, List<ToolCall> toolCalls, String toolCallId) {

    public enum Role { SYSTEM, USER, ASSISTANT, TOOL }

    public AiMessage {
        Objects.requireNonNull(role, "role");
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    public static AiMessage system(String content) {
        return new AiMessage(Role.SYSTEM, content, List.of(), null);
    }

    public static AiMessage user(String content) {
        return new AiMessage(Role.USER, content, List.of(), null);
    }

    public static AiMessage assistant(String content, List<ToolCall> toolCalls) {
        return new AiMessage(Role.ASSISTANT, content, toolCalls, null);
    }

    /** The answer to one tool call. Failures are prefixed with their status so the AI can react. */
    public static AiMessage toolResult(ToolExecutionResult result) {
        String content = result.successful() || result.status() == ToolExecutionResult.Status.DUPLICATE
                ? result.content()
                : "ERROR (" + result.status() + "): " + result.content();
        return new AiMessage(Role.TOOL, content, List.of(), result.callId());
    }
}
