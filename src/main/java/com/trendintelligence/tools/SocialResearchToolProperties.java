package com.trendintelligence.tools;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * How much research content {@link SocialResearchTool} sends to the AI per call, bound from
 * {@code research.tool.*}. Every character sent is paid for as input tokens.
 *
 * @param maxResults        most content records requested from the research engine
 * @param maxCaptionLength  longest caption sent; longer ones are cut
 * @param maxResponseLength most characters of the whole tool result; records that do not fit are left out
 */
@Validated
@ConfigurationProperties(prefix = "research.tool")
public record SocialResearchToolProperties(
        @DefaultValue("20") @Min(1) @Max(200) int maxResults,
        @DefaultValue("500") @Min(50) @Max(5_000) int maxCaptionLength,
        @DefaultValue("6000") @Min(500) @Max(200_000) int maxResponseLength) {
}
