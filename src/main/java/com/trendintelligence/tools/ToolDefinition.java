package com.trendintelligence.tools;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * What the AI is told about a tool: its name, what it does and which arguments it takes.
 * The same definition is used by {@link ToolExecutor} to validate the AI's tool calls.
 */
public record ToolDefinition(String name, String description, List<ToolParameter> parameters) {

    /** Lower-case snake_case, the format AI providers accept for function names. */
    private static final Pattern NAME_PATTERN = Pattern.compile("[a-z][a-z0-9_]{0,63}");

    public ToolDefinition {
        Objects.requireNonNull(name, "name");
        if (!NAME_PATTERN.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid tool name: " + name);
        }
        Objects.requireNonNull(description, "description");
        parameters = List.copyOf(parameters);
        long distinctNames = parameters.stream().map(ToolParameter::name).distinct().count();
        if (distinctNames != parameters.size()) {
            throw new IllegalArgumentException("Duplicate parameter names in tool " + name);
        }
    }

    public Optional<ToolParameter> parameter(String parameterName) {
        return parameters.stream().filter(p -> p.name().equals(parameterName)).findFirst();
    }
}
