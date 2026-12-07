package com.trendintelligence.agent.ai;

import com.trendintelligence.tools.ToolCall;

import java.util.List;
import java.util.Objects;

/**
 * The AI's answer to one {@link AiRequest}: either tool calls to run, or (no tool calls) the final answer.
 */
public record AiReply(String content, List<ToolCall> toolCalls) {

    public AiReply {
        toolCalls = toolCalls == null ? List.of() : toolCalls.stream().filter(Objects::nonNull).toList();
    }

    public static AiReply finalAnswer(String content) {
        return new AiReply(content, List.of());
    }

    public boolean hasToolCalls() {
        return !toolCalls.isEmpty();
    }
}
