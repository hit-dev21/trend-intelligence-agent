package com.trendintelligence.tools;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trendintelligence.research.ContentType;
import com.trendintelligence.research.EngagementMetrics;
import com.trendintelligence.research.ResearchExecutor;
import com.trendintelligence.research.ResearchRequest;
import com.trendintelligence.research.ResearchResult;
import com.trendintelligence.research.SocialContent;
import com.trendintelligence.research.SourceReport;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Lets the AI run social research through {@link ResearchExecutor}, so it only reaches the
 * registered collectors and gets normalized, deduplicated content with per-source status.
 *
 * <p>The result is compact to save input tokens: only fields that have a value, no internal ids or
 * timestamps of the task, captions cut to {@link SocialResearchToolProperties#maxCaptionLength()}
 * and the whole result kept under {@link SocialResearchToolProperties#maxResponseLength()} by
 * leaving out the last records (reported as {@code omittedForLength}).
 */
@Component
public class SocialResearchTool implements ResearchTool {

    public static final String NAME = "social_research";

    private static final ToolDefinition DEFINITION = new ToolDefinition(
            NAME,
            "Collects social media content for a research objective from the registered sources. Returns JSON "
                    + "with the research status, content records (platform, contentId, url, author, caption, "
                    + "contentType, publishedAt, engagement; fields without a value are left out) and a status "
                    + "report per source.",
            List.of(
                    new ToolParameter("objective", "What the research is for", true,
                            ResearchRequest.MAX_OBJECTIVE_LENGTH),
                    new ToolParameter("keywords", "Comma-separated search terms, at most "
                            + ResearchRequest.MAX_KEYWORDS, false, 1_100),
                    new ToolParameter("platforms", "Comma-separated platform names to limit the search to; "
                            + "omit to ask every source", false, 330)));

    private final ResearchExecutor researchExecutor;
    private final ObjectMapper objectMapper;
    private final SocialResearchToolProperties properties;

    public SocialResearchTool(ResearchExecutor researchExecutor, ObjectMapper objectMapper,
            SocialResearchToolProperties properties) {
        this.researchExecutor = researchExecutor;
        this.objectMapper = objectMapper;
        this.properties = properties;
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
                    properties.maxResults());
        } catch (IllegalArgumentException e) {
            throw new ToolExecutionException(e.getMessage(), e); // our own validation messages, safe
        }
        return toJson(researchExecutor.execute(request));
    }

    private String toJson(ResearchResult result) {
        List<Map<String, Object>> contents = new ArrayList<>();
        for (SocialContent content : result.contents()) {
            contents.add(compact(content));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", result.task().status());
        body.put("contents", contents);
        body.put("sources", result.sources().stream().map(SocialResearchTool::compact).toList());
        if (result.duplicatesRemoved() > 0) {
            body.put("duplicatesRemoved", result.duplicatesRemoved());
        }
        if (result.truncated()) {
            body.put("moreResultsAvailable", true);
        }
        try {
            String json = objectMapper.writeValueAsString(body);
            int omitted = 0;
            while (json.length() > properties.maxResponseLength() && !contents.isEmpty()) {
                contents.removeLast();
                omitted++;
                body.put("omittedForLength", omitted);
                json = objectMapper.writeValueAsString(body);
            }
            return json;
        } catch (JsonProcessingException e) {
            throw new ToolExecutionException("The research result could not be formatted", e);
        }
    }

    private Map<String, Object> compact(SocialContent content) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("platform", content.platform());
        item.put("contentId", content.contentId());
        putIfPresent(item, "url", content.url());
        putIfPresent(item, "author", content.author());
        putIfPresent(item, "caption", cut(content.caption(), properties.maxCaptionLength()));
        if (content.contentType() != ContentType.UNKNOWN) {
            item.put("contentType", content.contentType());
        }
        putIfPresent(item, "publishedAt", content.publishedAt() == null ? null : content.publishedAt().toString());
        Map<String, Object> engagement = new LinkedHashMap<>();
        EngagementMetrics metrics = content.engagement();
        putIfPresent(engagement, "likes", metrics.likes());
        putIfPresent(engagement, "comments", metrics.comments());
        putIfPresent(engagement, "shares", metrics.shares());
        putIfPresent(engagement, "views", metrics.views());
        if (!engagement.isEmpty()) {
            item.put("engagement", engagement);
        }
        return item;
    }

    private static Map<String, Object> compact(SourceReport source) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("collectorId", source.collectorId());
        item.put("status", source.status());
        item.put("itemsCollected", source.itemsCollected());
        putIfPresent(item, "message", source.message());
        return item;
    }

    private static void putIfPresent(Map<String, Object> map, String key, Object value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    /** Cuts without splitting a surrogate pair and marks the cut with an ellipsis. */
    private static String cut(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(maxLength - 1)) ? maxLength - 1 : maxLength;
        return value.substring(0, end) + "…";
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
