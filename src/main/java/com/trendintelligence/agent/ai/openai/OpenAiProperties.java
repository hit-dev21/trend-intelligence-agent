package com.trendintelligence.agent.ai.openai;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * OpenAI settings, bound from {@code openai.*}. The API key comes from the {@code OPENAI_API_KEY}
 * environment variable (see application.properties); it is never logged and is hidden by
 * {@link #toString()}.
 *
 * @param apiKey          secret key; blank means "not configured" and the application falls back to
 *                        {@code UnconfiguredAiClient}
 * @param baseUrl         API root; must be https (plain http is accepted only for loopback test servers)
 * @param model           model used for every call
 * @param timeout         the most one API call may take (also capped by the time left in the agent run)
 * @param connectTimeout  the most opening a connection may take
 * @param maxOutputTokens upper bound on tokens the model may generate per call (cost control)
 */
@Validated
@ConfigurationProperties(prefix = "openai")
public record OpenAiProperties(
        @DefaultValue("") String apiKey,
        @DefaultValue("https://api.openai.com/v1") @NotBlank String baseUrl,
        @DefaultValue("gpt-4.1-mini") @NotBlank String model,
        @DefaultValue("60s") @NotNull @DurationMin(seconds = 1) Duration timeout,
        @DefaultValue("10s") @NotNull @DurationMin(seconds = 1) Duration connectTimeout,
        @DefaultValue("1500") @Min(16) @Max(32_000) int maxOutputTokens) {

    public boolean hasApiKey() {
        return apiKey != null && !apiKey.isBlank();
    }

    @Override
    public String toString() {
        return "OpenAiProperties[apiKey=" + (hasApiKey() ? "****" : "<not set>") + ", baseUrl=" + baseUrl
                + ", model=" + model + ", timeout=" + timeout + ", connectTimeout=" + connectTimeout
                + ", maxOutputTokens=" + maxOutputTokens + "]";
    }
}
