package com.trendintelligence.agent.ai;

import com.trendintelligence.tools.ToolCall;

import java.util.List;
import java.util.Objects;

/**
 * The AI's answer to one {@link AiRequest}: either tool calls to run, or (no tool calls) the final answer.
 *
 * @param usage token usage reported by the provider, or null if unknown
 */
public record AiReply(String content, List<ToolCall> toolCalls, AiUsage usage) {

    public AiReply {
        toolCalls = toolCalls == null ? List.of() : toolCalls.stream().filter(Objects::nonNull).toList();
    }

    public AiReply(String content, List<ToolCall> toolCalls) {
        this(content, toolCalls, null);
    }

    public static AiReply finalAnswer(String content) {
        return new AiReply(content, List.of());
    }

    public boolean hasToolCalls() {
        return !toolCalls.isEmpty();
    }
}
