package com.trendintelligence.agent;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Limits for one agent run, bound from {@code agent.*} in application.properties.
 *
 * @param maxIterations how many times the AI may be called in one run
 * @param maxToolCalls  how many tools may be executed in one run, across all iterations
 * @param timeout       total time for one run (AI calls plus tool calls)
 * @param toolTimeout   the most one tool call may take (also capped by the time left in the run)
 * @param maxToolResultLength most characters of one tool result sent to the AI (cost control)
 */
@Validated
@ConfigurationProperties(prefix = "agent")
public record AgentProperties(
        @Min(1) @Max(20) int maxIterations,
        @Min(0) @Max(50) int maxToolCalls,
        @NotNull @DurationMin(seconds = 1) Duration timeout,
        @NotNull @DurationMin(seconds = 1) Duration toolTimeout,
        @DefaultValue("8000") @Min(500) @Max(200_000) int maxToolResultLength) {
}
