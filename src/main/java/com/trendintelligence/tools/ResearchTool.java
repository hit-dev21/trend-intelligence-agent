package com.trendintelligence.tools;

import java.util.Map;

/**
 * A capability the AI agent may use. Every Spring bean implementing this interface is registered
 * in {@link ToolRegistry}; the AI can call nothing else.
 */
public interface ResearchTool {

    /** Name, description and parameters shown to the AI and used for validation. */
    ToolDefinition definition();

    /**
     * Runs the tool. {@link ToolExecutor} has already checked the arguments against
     * {@link #definition()}: only declared names, every value a string within its maximum length,
     * and all required arguments present and not blank.
     *
     * @return the result as text for the AI (JSON is fine)
     * @throws ToolExecutionException for expected failures; its message is sent back to the AI
     */
    String execute(Map<String, String> arguments);
}
