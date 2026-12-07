package com.trendintelligence.agent.ai;

import com.trendintelligence.tools.ToolDefinition;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Everything an {@link AiClient} needs for one model call.
 *
 * @param messages the conversation so far (a snapshot; later changes do not affect it)
 * @param tools    the only tools the AI may call
 * @param timeout  how long the call may take; the client must give up after it
 */
public record AiRequest(List<AiMessage> messages, List<ToolDefinition> tools, Duration timeout) {

    public AiRequest {
        messages = List.copyOf(messages);
        tools = List.copyOf(tools);
        Objects.requireNonNull(timeout, "timeout");
    }
}
