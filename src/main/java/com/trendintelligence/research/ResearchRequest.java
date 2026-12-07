package com.trendintelligence.research;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What to research, in a structured form every collector understands. Validated on construction,
 * so collectors never see an oversized or malformed request.
 *
 * @param objective  what the research is for, in plain language
 * @param keywords   search terms; empty means "whatever the source offers"
 * @param platforms  platform names to ask (lower-case); empty means every registered collector
 * @param maxResults most content records returned after deduplication
 */
public record ResearchRequest(String objective, List<String> keywords, Set<String> platforms, int maxResults) {

    public static final int MAX_OBJECTIVE_LENGTH = 1_000;
    public static final int MAX_KEYWORDS = 10;
    public static final int MAX_KEYWORD_LENGTH = 100;
    public static final int MAX_PLATFORMS = 10;
    public static final int MAX_PLATFORM_LENGTH = 32;
    public static final int MAX_RESULTS_LIMIT = 200;

    public ResearchRequest {
        if (objective == null || objective.isBlank()) {
            throw new IllegalArgumentException("An objective is required");
        }
        objective = objective.strip();
        if (objective.length() > MAX_OBJECTIVE_LENGTH) {
            throw new IllegalArgumentException("The objective must be at most " + MAX_OBJECTIVE_LENGTH + " characters");
        }

        keywords = keywords == null ? List.of() : keywords.stream()
                .filter(Objects::nonNull)
                .map(String::strip)
                .filter(keyword -> !keyword.isEmpty())
                .distinct()
                .toList();
        if (keywords.size() > MAX_KEYWORDS) {
            throw new IllegalArgumentException("At most " + MAX_KEYWORDS + " keywords are allowed");
        }
        if (keywords.stream().anyMatch(keyword -> keyword.length() > MAX_KEYWORD_LENGTH)) {
            throw new IllegalArgumentException("Each keyword must be at most " + MAX_KEYWORD_LENGTH + " characters");
        }

        platforms = platforms == null ? Set.of() : platforms.stream()
                .filter(Objects::nonNull)
                .map(platform -> platform.strip().toLowerCase(Locale.ROOT))
                .filter(platform -> !platform.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        if (platforms.size() > MAX_PLATFORMS) {
            throw new IllegalArgumentException("At most " + MAX_PLATFORMS + " platforms are allowed");
        }
        if (platforms.stream().anyMatch(platform -> platform.length() > MAX_PLATFORM_LENGTH)) {
            throw new IllegalArgumentException("Each platform name must be at most " + MAX_PLATFORM_LENGTH
                    + " characters");
        }

        if (maxResults < 1 || maxResults > MAX_RESULTS_LIMIT) {
            throw new IllegalArgumentException("maxResults must be between 1 and " + MAX_RESULTS_LIMIT);
        }
    }

    /** True when no platform filter was given or the given platform is in it. */
    public boolean includesPlatform(String platform) {
        return platforms.isEmpty() || (platform != null && platforms.contains(platform.toLowerCase(Locale.ROOT)));
    }
}
