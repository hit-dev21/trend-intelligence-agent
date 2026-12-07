package com.trendintelligence.tools;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trendintelligence.browser.BrowserException;
import com.trendintelligence.browser.BrowserResponse;
import com.trendintelligence.browser.BrowserService;
import com.trendintelligence.browser.UrlNotAllowedException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Lets the AI open a public web page through the existing {@link BrowserService}, so it gets the
 * same URL validation, SSRF protection, time limit, text limit and concurrency cap as the REST API.
 */
@Component
public class BrowserInspectTool implements ResearchTool {

    public static final String NAME = "browser_inspect";

    private static final ToolDefinition DEFINITION = new ToolDefinition(
            NAME,
            "Opens a public web page in a headless browser. Returns JSON with the page title, final URL "
                    + "after redirects, HTTP status code, visible text (possibly truncated) and a truncated flag.",
            List.of(new ToolParameter("url", "Absolute http or https URL of a public web page", true, 2048)));

    private final BrowserService browserService;
    private final ObjectMapper objectMapper;

    public BrowserInspectTool(BrowserService browserService, ObjectMapper objectMapper) {
        this.browserService = browserService;
        this.objectMapper = objectMapper;
    }

    @Override
    public ToolDefinition definition() {
        return DEFINITION;
    }

    @Override
    public String execute(Map<String, String> arguments) {
        BrowserResponse page;
        try {
            page = browserService.inspect(arguments.get("url"));
        } catch (UrlNotAllowedException e) {
            throw new ToolExecutionException(e.getMessage(), e); // fixed, safe messages
        } catch (BrowserException e) {
            throw new ToolExecutionException(e.reason().clientMessage(), e);
        }
        try {
            return objectMapper.writeValueAsString(page);
        } catch (JsonProcessingException e) {
            throw new ToolExecutionException("The page result could not be formatted", e);
        }
    }
}
