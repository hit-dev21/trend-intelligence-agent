package com.trendintelligence.tools;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A tool call requested by the AI. Everything in it is untrusted input until
 * {@link ToolExecutor} has validated it.
 *
 * @param id        the provider's id for this call, echoed back with the result
 * @param toolName  the requested tool
 * @param arguments raw arguments as parsed from the AI's JSON (values may be any type, or null)
 */
public record ToolCall(String id, String toolName, Map<String, Object> arguments) {

    public ToolCall {
        // Not Map.copyOf: it rejects null values, and a null value from the AI must be
        // reported as an invalid argument rather than crash here.
        arguments = arguments == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
    }
}
