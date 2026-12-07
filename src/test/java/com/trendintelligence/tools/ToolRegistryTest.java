package com.trendintelligence.tools;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ToolRegistryTest {

    @Test
    void findsRegisteredToolsByNameAndListsDefinitionsInOrder() {
        FakeTool first = new FakeTool("first_tool", args -> "1");
        FakeTool second = new FakeTool("second_tool", args -> "2");

        ToolRegistry registry = new ToolRegistry(List.of(first, second));

        assertThat(registry.find("first_tool")).containsSame(first);
        assertThat(registry.find("second_tool")).containsSame(second);
        assertThat(registry.definitions()).extracting(ToolDefinition::name).containsExactly("first_tool", "second_tool");
    }

    @Test
    void unknownOrNullNameIsNotFound() {
        ToolRegistry registry = new ToolRegistry(List.of(new FakeTool("search", args -> "")));

        assertThat(registry.find("delete_everything")).isEmpty();
        assertThat(registry.find(null)).isEmpty();
    }

    @Test
    void duplicateToolNamesFailAtStartup() {
        List<ResearchTool> tools = List.of(new FakeTool("search", args -> "a"), new FakeTool("search", args -> "b"));

        assertThatThrownBy(() -> new ToolRegistry(tools)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void namesThatProvidersWouldRejectAreRefused() {
        assertThatThrownBy(() -> new FakeTool("Bad Name!", args -> "")).isInstanceOf(IllegalArgumentException.class);
    }
}
