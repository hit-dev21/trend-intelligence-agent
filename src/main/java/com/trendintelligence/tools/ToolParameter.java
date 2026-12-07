package com.trendintelligence.tools;

import java.util.Objects;

/**
 * One string argument a tool accepts. Only string arguments are supported for now; add more types
 * when a tool actually needs them.
 *
 * @param maxLength the longest value the executor will pass to the tool
 */
public record ToolParameter(String name, String description, boolean required, int maxLength) {

    public ToolParameter {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
        if (maxLength <= 0) {
            throw new IllegalArgumentException("maxLength must be positive for parameter " + name);
        }
    }
}
