package com.trendintelligence.tools;

import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The fixed set of tools the AI may use: every {@link ResearchTool} bean, collected once at
 * start-up. Nothing can be added at runtime, so the AI can only reach code we registered.
 */
@Component
public class ToolRegistry {

    private final Map<String, ResearchTool> toolsByName;

    public ToolRegistry(List<ResearchTool> tools) {
        Map<String, ResearchTool> byName = new LinkedHashMap<>();
        for (ResearchTool tool : tools) {
            String name = tool.definition().name();
            if (byName.putIfAbsent(name, tool) != null) {
                throw new IllegalStateException("Two tools are registered with the name " + name);
            }
        }
        this.toolsByName = Collections.unmodifiableMap(byName);
    }

    public Optional<ResearchTool> find(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(toolsByName.get(name));
    }

    public List<ToolDefinition> definitions() {
        return toolsByName.values().stream().map(ResearchTool::definition).toList();
    }

    public Set<String> names() {
        return toolsByName.keySet();
    }
}
