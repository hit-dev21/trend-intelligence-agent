package com.trendintelligence.research;

import java.util.List;

/**
 * Outcome of one research task.
 *
 * @param contents          normalized, deduplicated content, at most the request's maxResults
 * @param sources           one report per collector that was run
 * @param invalidRemoved    records dropped because they had no usable platform or content id
 * @param duplicatesRemoved records dropped because the same platform and content id was already kept
 * @param truncated         true when more unique content was found than maxResults allows
 */
public record ResearchResult(
        ResearchTask task,
        List<SocialContent> contents,
        List<SourceReport> sources,
        int invalidRemoved,
        int duplicatesRemoved,
        boolean truncated) {

    public ResearchResult {
        contents = List.copyOf(contents);
        sources = List.copyOf(sources);
    }
}
