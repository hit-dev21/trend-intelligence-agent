package com.trendintelligence.tools;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/** Test tool with a required "query" and an optional "note" argument; records every call. */
public final class FakeTool implements ResearchTool {

    private final ToolDefinition definition;
    private final Function<Map<String, String>, String> behaviour;
    private final List<Map<String, String>> calls = new CopyOnWriteArrayList<>();

    public FakeTool(String name, Function<Map<String, String>, String> behaviour) {
        this.definition = new ToolDefinition(name, "Fake tool for tests", List.of(
                new ToolParameter("query", "Search text", true, 20),
                new ToolParameter("note", "Optional note", false, 20)));
        this.behaviour = behaviour;
    }

    @Override
    public ToolDefinition definition() {
        return definition;
    }

    @Override
    public String execute(Map<String, String> arguments) {
        calls.add(arguments);
        return behaviour.apply(arguments);
    }

    public List<Map<String, String>> calls() {
        return calls;
    }
}
