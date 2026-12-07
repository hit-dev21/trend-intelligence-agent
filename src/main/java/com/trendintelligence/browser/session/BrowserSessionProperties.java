package com.trendintelligence.browser.session;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.util.List;

/**
 * Settings for human-in-the-loop browser sessions, bound from {@code browser.sessions.*}.
 *
 * @param enabled           the session endpoints exist only when true
 * @param headless          false shows a real browser window the operator can use (needed for manual login)
 * @param maxSessions       how many sessions (browsers) may be open at once
 * @param idleTimeout       a session with no API activity for this long expires
 * @param maxLifetime       a session expires this long after creation, whatever its activity
 * @param operationTimeout  the most one operation (start, navigate, extract, screenshot) may take
 * @param terminalRetention how long an ended session can still be looked up before it is removed
 * @param maxContentLength  most characters of page text returned by an extraction
 * @param allowedDomains    approved sites; a domain also approves its sub-domains
 */
@Validated
@ConfigurationProperties(prefix = "browser.sessions")
public record BrowserSessionProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("false") boolean headless,
        @DefaultValue("2") @Min(1) @Max(10) int maxSessions,
        @DefaultValue("10m") @NotNull @DurationMin(seconds = 30) Duration idleTimeout,
        @DefaultValue("30m") @NotNull @DurationMin(minutes = 1) Duration maxLifetime,
        @DefaultValue("30s") @NotNull @DurationMin(seconds = 1) Duration operationTimeout,
        @DefaultValue("5m") @NotNull Duration terminalRetention,
        @DefaultValue("20000") @Min(1) @Max(200_000) int maxContentLength,
        @DefaultValue List<String> allowedDomains) {
}
