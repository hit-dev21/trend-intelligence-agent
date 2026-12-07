package com.trendintelligence.agent.ai.openai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trendintelligence.agent.ai.AiClientException;
import com.trendintelligence.agent.ai.AiMessage;
import com.trendintelligence.agent.ai.AiReply;
import com.trendintelligence.agent.ai.AiRequest;
import com.trendintelligence.agent.ai.AiUsage;
import com.trendintelligence.tools.ToolCall;
import com.trendintelligence.tools.ToolDefinition;
import com.trendintelligence.tools.ToolParameter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Converts between the provider-neutral AI model ({@link AiRequest}, {@link AiReply}) and the
 * OpenAI Chat Completions JSON format. No HTTP here, so the mapping can be tested on its own.
 *
 * <p>Prompt caching: OpenAI caches the longest repeated prompt prefix automatically. The request
 * is therefore a pure function of its input: system message first, the conversation appended in
 * order, and tool definitions converted the same way every time, with no ids or timestamps.
 *
 * <p>Tool calls from the model are only data: names and string arguments that {@code ToolExecutor}
 * validates before anything runs. Arguments that are not a JSON object are replaced by a marker
 * argument that no tool declares, so the executor rejects the call instead of guessing.
 */
final class OpenAiMapper {

    private static final Logger log = LoggerFactory.getLogger(OpenAiMapper.class);

    /** A reply asking for more calls than this is cut; the agent's own limits are lower anyway. */
    static final int MAX_TOOL_CALLS_PER_REPLY = 16;
    /** Argument name used to report unusable arguments; no tool may declare it. */
    static final String INVALID_ARGUMENTS_KEY = "_invalid_arguments";

    private static final String INVALID_RESPONSE = "The AI provider returned an invalid response";
    private static final TypeReference<LinkedHashMap<String, Object>> ARGUMENTS_TYPE = new TypeReference<>() {
    };
    /** Values from the provider that end up in logs: short, plain identifiers only. */
    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("[A-Za-z0-9._:\\-]{1,100}");

    private final ObjectMapper objectMapper;

    OpenAiMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    // ---- Request ----

    String requestBody(String model, int maxOutputTokens, AiRequest request) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", model);
        ArrayNode messages = root.putArray("messages");
        for (AiMessage message : request.messages()) {
            messages.add(message(message));
        }
        if (!request.tools().isEmpty()) {
            ArrayNode tools = root.putArray("tools");
            for (ToolDefinition definition : request.tools()) {
                tools.add(tool(definition));
            }
        }
        root.put("max_completion_tokens", maxOutputTokens);
        try {
            return objectMapper.writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new AiClientException("The AI request could not be prepared", e);
        }
    }

    private ObjectNode message(AiMessage message) {
        ObjectNode node = objectMapper.createObjectNode();
        switch (message.role()) {
            case SYSTEM -> {
                node.put("role", "system");
                node.put("content", orEmpty(message.content()));
            }
            case USER -> {
                node.put("role", "user");
                node.put("content", orEmpty(message.content()));
            }
            case ASSISTANT -> {
                node.put("role", "assistant");
                if (message.toolCalls().isEmpty()) {
                    node.put("content", orEmpty(message.content()));
                } else {
                    if (message.content() == null) {
                        node.putNull("content");
                    } else {
                        node.put("content", message.content());
                    }
                    ArrayNode calls = node.putArray("tool_calls");
                    for (ToolCall call : message.toolCalls()) {
                        ObjectNode callNode = calls.addObject();
                        callNode.put("id", call.id());
                        callNode.put("type", "function");
                        ObjectNode function = callNode.putObject("function");
                        function.put("name", call.toolName());
                        function.put("arguments", argumentsJson(call.arguments()));
                    }
                }
            }
            case TOOL -> {
                node.put("role", "tool");
                node.put("tool_call_id", message.toolCallId());
                node.put("content", orEmpty(message.content()));
            }
        }
        return node;
    }

    /** Every tool parameter is a string (see {@link ToolParameter}); unknown properties are not allowed. */
    private ObjectNode tool(ToolDefinition definition) {
        ObjectNode tool = objectMapper.createObjectNode();
        tool.put("type", "function");
        ObjectNode function = tool.putObject("function");
        function.put("name", definition.name());
        function.put("description", definition.description());
        ObjectNode parameters = function.putObject("parameters");
        parameters.put("type", "object");
        ObjectNode properties = parameters.putObject("properties");
        ArrayNode required = parameters.putArray("required");
        for (ToolParameter parameter : definition.parameters()) {
            ObjectNode property = properties.putObject(parameter.name());
            property.put("type", "string");
            property.put("description", parameter.description());
            property.put("maxLength", parameter.maxLength());
            if (parameter.required()) {
                required.add(parameter.name());
            }
        }
        parameters.put("additionalProperties", false);
        return tool;
    }

    private String argumentsJson(Map<String, Object> arguments) {
        try {
            return objectMapper.writeValueAsString(arguments);
        } catch (JsonProcessingException e) {
            return "{}";
        }
    }

    // ---- Response ----

    AiReply reply(String body, String requestedModel) {
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (JsonProcessingException e) {
            throw new AiClientException(INVALID_RESPONSE, e);
        }
        if (root == null || !root.isObject()) {
            throw new AiClientException(INVALID_RESPONSE);
        }
        JsonNode choice = root.path("choices").path(0);
        JsonNode message = choice.path("message");
        if (!message.isObject()) {
            throw new AiClientException(INVALID_RESPONSE);
        }
        String finishReason = text(choice.get("finish_reason"));
        if ("length".equals(finishReason)) {
            log.warn("The AI reply was cut at the output token limit");
        }
        String content = text(message.get("content"));
        if (content == null) {
            content = text(message.get("refusal"));
        }
        return new AiReply(content, toolCalls(message.get("tool_calls")), usage(root, requestedModel));
    }

    private List<ToolCall> toolCalls(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new AiClientException(INVALID_RESPONSE);
        }
        List<ToolCall> calls = new ArrayList<>();
        for (JsonNode item : node) {
            if (calls.size() >= MAX_TOOL_CALLS_PER_REPLY) {
                log.warn("The AI requested more than {} tool calls in one reply; the rest are ignored",
                        MAX_TOOL_CALLS_PER_REPLY);
                break;
            }
            String type = text(item.get("type"));
            JsonNode function = item.path("function");
            String name = text(function.get("name"));
            if ((type != null && !type.equals("function")) || name == null || name.isBlank()) {
                continue; // nothing we could run or answer meaningfully
            }
            calls.add(new ToolCall(text(item.get("id")), name, arguments(function.get("arguments"))));
        }
        return calls;
    }

    private Map<String, Object> arguments(JsonNode node) {
        String raw = text(node);
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            JsonNode parsed = objectMapper.readTree(raw);
            if (parsed != null && parsed.isObject()) {
                return objectMapper.convertValue(parsed, ARGUMENTS_TYPE);
            }
        } catch (JsonProcessingException e) {
            // reported below
        }
        return Map.of(INVALID_ARGUMENTS_KEY, "The arguments were not a valid JSON object");
    }

    private static AiUsage usage(JsonNode root, String requestedModel) {
        String model = text(root.get("model"));
        if (model == null || !SAFE_IDENTIFIER.matcher(model).matches()) {
            model = requestedModel;
        }
        JsonNode usage = root.get("usage");
        if (usage == null || !usage.isObject()) {
            return new AiUsage(model, null, null, null);
        }
        return new AiUsage(model,
                count(usage.get("prompt_tokens")),
                count(usage.path("prompt_tokens_details").get("cached_tokens")),
                count(usage.get("completion_tokens")));
    }

    // ---- Errors ----

    /** "type/code" from an OpenAI error body, safe for logs; the free-text message is never used. */
    String errorSummary(String body) {
        try {
            JsonNode error = objectMapper.readTree(body).path("error");
            return safe(text(error.get("type"))) + "/" + safe(text(error.get("code")));
        } catch (JsonProcessingException | RuntimeException e) {
            return "unknown/unknown";
        }
    }

    static String safe(String value) {
        return value != null && SAFE_IDENTIFIER.matcher(value).matches() ? value : "unknown";
    }

    private static Long count(JsonNode node) {
        return node != null && node.isIntegralNumber() && node.asLong() >= 0 ? node.asLong() : null;
    }

    private static String text(JsonNode node) {
        return node != null && node.isTextual() ? node.asText() : null;
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }
}
