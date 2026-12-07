package com.trendintelligence.agent.ai;

import com.trendintelligence.tools.ToolDefinition;
import com.trendintelligence.usage.UsageContext;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Everything an {@link AiClient} needs for one model call.
 *
 * @param messages  the conversation so far (a snapshot; later changes do not affect it)
 * @param tools     the only tools the AI may call
 * @param timeout   how long the call may take; the client must give up after it
 * @param operation what the call is for, used for usage tracking (e.g. "agent_research")
 * @param context   who the call is made for, used for usage tracking and future budgets
 */
public record AiRequest(List<AiMessage> messages, List<ToolDefinition> tools, Duration timeout, String operation,
        UsageContext context) {

    public static final String UNSPECIFIED_OPERATION = "unspecified";

    public AiRequest {
        messages = List.copyOf(messages);
        tools = List.copyOf(tools);
        Objects.requireNonNull(timeout, "timeout");
        operation = operation == null || operation.isBlank() ? UNSPECIFIED_OPERATION : operation;
        context = context == null ? UsageContext.ANONYMOUS : context;
    }

    public AiRequest(List<AiMessage> messages, List<ToolDefinition> tools, Duration timeout) {
        this(messages, tools, timeout, UNSPECIFIED_OPERATION, UsageContext.ANONYMOUS);
    }
}
