package com.qiujunawa.mcbridge.agent;

import com.qiujunawa.mcbridge.http.Json;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** OpenAI-compatible chat completions client used by the in-game agent. */
public final class AgentLlmClient {

    public record LlmResponse(String content, List<AgentMessage.ToolCall> toolCalls,
                              int promptTokens, int completionTokens) {
    }

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    public LlmResponse chat(AgentCredential credential, List<Map<String, Object>> messages,
                            List<Map<String, Object>> tools) throws Exception {
        String endpoint = endpoint(credential.baseUrl());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", credential.model());
        payload.put("messages", messages);
        payload.put("temperature", credential.temperature());
        payload.put("stream", false);
        if (tools != null && !tools.isEmpty()) {
            payload.put("tools", tools);
            payload.put("tool_choice", "auto");
        }

        HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Authorization", "Bearer " + credential.apiKey())
                .timeout(Duration.ofSeconds(120))
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(payload), StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        String body = response.body() == null ? "" : response.body();
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("LLM HTTP " + response.statusCode() + ": " + truncate(body, 500));
        }

        Object parsed;
        try {
            parsed = Json.parse(body);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("LLM returned non-JSON response: " + truncate(body, 500), e);
        }
        return parseResponse(parsed);
    }

    private String endpoint(String baseUrl) {
        String trimmed = baseUrl == null ? "" : baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed + "/chat/completions";
    }

    @SuppressWarnings("unchecked")
    private LlmResponse parseResponse(Object root) {
        if (!(root instanceof Map<?, ?> rootMap)) {
            throw new IllegalStateException("LLM response root is not an object");
        }
        List<?> choices = rootMap.get("choices") instanceof List<?> list ? list : List.of();
        if (choices.isEmpty()) {
            throw new IllegalStateException("LLM response has no choices");
        }
        Object first = choices.get(0);
        if (!(first instanceof Map<?, ?> choiceMap)) {
            throw new IllegalStateException("LLM choice is not an object");
        }
        Object messageObj = choiceMap.get("message");
        Map<String, Object> message = messageObj instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        String content = Json.asString(message.get("content"), "");

        List<AgentMessage.ToolCall> calls = new ArrayList<>();
        Object toolCallsObj = message.get("tool_calls");
        if (toolCallsObj instanceof List<?> toolCalls) {
            for (Object item : toolCalls) {
                if (!(item instanceof Map<?, ?> callMap)) continue;
                String id = Json.asString(callMap.get("id"), "call_" + calls.size());
                Object fnObj = callMap.get("function");
                if (!(fnObj instanceof Map<?, ?> fnMap)) continue;
                String name = Json.asString(fnMap.get("name"), "");
                String arguments = Json.asString(fnMap.get("arguments"), "{}");
                if (!name.isBlank()) {
                    calls.add(new AgentMessage.ToolCall(id, name, arguments));
                }
            }
        }

        int promptTokens = 0;
        int completionTokens = 0;
        if (rootMap.get("usage") instanceof Map<?, ?> usage) {
            promptTokens = Json.asInt(usage.get("prompt_tokens"), Json.asInt(usage.get("input_tokens"), 0));
            completionTokens = Json.asInt(usage.get("completion_tokens"), Json.asInt(usage.get("output_tokens"), 0));
        }
        return new LlmResponse(content, calls, promptTokens, completionTokens);
    }

    private static String truncate(String value, int limit) {
        if (value == null) return "";
        return value.length() <= limit ? value : value.substring(0, limit) + "…";
    }
}
