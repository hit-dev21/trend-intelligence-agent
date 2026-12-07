package com.trendintelligence.tools;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trendintelligence.research.ResearchExecutor;
import com.trendintelligence.research.ResearchRequest;
import com.trendintelligence.research.ResearchResult;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Lets the AI run social research through {@link ResearchExecutor}, so it only reaches the
 * registered collectors and gets normalized, deduplicated content with per-source status.
 */
@Component
public class SocialResearchTool implements ResearchTool {

    public static final String NAME = "social_research";

    /** Kept small so one tool result does not flood the AI's context. */
    static final int MAX_RESULTS = 20;

    private static final ToolDefinition DEFINITION = new ToolDefinition(
            NAME,
            "Collects social media content for a research objective from the registered sources. Returns JSON "
                    + "with the task status, normalized content records (platform, id, url, author, caption, type, "
                    + "published time, engagement counts; missing values are null) and a status report per source.",
            List.of(
                    new ToolParameter("objective", "What the research is for", true,
                            ResearchRequest.MAX_OBJECTIVE_LENGTH),
                    new ToolParameter("keywords", "Comma-separated search terms, at most "
                            + ResearchRequest.MAX_KEYWORDS, false, 1_100),
                    new ToolParameter("platforms", "Comma-separated platform names to limit the search to; "
                            + "omit to ask every source", false, 330)));

    private final ResearchExecutor researchExecutor;
    private final ObjectMapper objectMapper;

    public SocialResearchTool(ResearchExecutor researchExecutor, ObjectMapper objectMapper) {
        this.researchExecutor = researchExecutor;
        this.objectMapper = objectMapper;
    }

    @Override
    public ToolDefinition definition() {
        return DEFINITION;
    }

    @Override
    public String execute(Map<String, String> arguments) {
        ResearchRequest request;
        try {
            request = new ResearchRequest(
                    arguments.get("objective"),
                    splitList(arguments.get("keywords")),
                    Set.copyOf(splitList(arguments.get("platforms"))),
                    MAX_RESULTS);
        } catch (IllegalArgumentException e) {
            throw new ToolExecutionException(e.getMessage(), e); // our own validation messages, safe
        }
        ResearchResult result = researchExecutor.execute(request);
        try {
            return objectMapper.writeValueAsString(result);
        } catch (JsonProcessingException e) {
            throw new ToolExecutionException("The research result could not be formatted", e);
        }
    }

    private static List<String> splitList(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split(","))
                .map(String::strip)
                .filter(item -> !item.isEmpty())
                .collect(Collectors.toList());
    }
}
