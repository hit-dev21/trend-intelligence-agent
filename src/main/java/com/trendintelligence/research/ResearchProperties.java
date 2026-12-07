package com.trendintelligence.research;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Limits for research execution, bound from {@code research.*}.
 *
 * @param collectorTimeout     time all collectors of one task share (they run in parallel)
 * @param maxItemsPerCollector most records taken from one collector; the rest are ignored
 */
@Validated
@ConfigurationProperties(prefix = "research")
public record ResearchProperties(
        @DefaultValue("20s") @NotNull @DurationMin(seconds = 1) Duration collectorTimeout,
        @DefaultValue("500") @Min(1) @Max(10_000) int maxItemsPerCollector) {
}
