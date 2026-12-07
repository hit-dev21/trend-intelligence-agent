package com.trendintelligence.browser;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Limits for browser inspections, bound from {@code browser.*} in application.properties.
 */
@Validated
@ConfigurationProperties(prefix = "browser")
public record BrowserProperties(
        @NotNull Duration navigationTimeout,
        @Min(1) @Max(200_000) int maxContentLength,
        @Min(1) @Max(10) int maxConcurrentSessions) {
}
