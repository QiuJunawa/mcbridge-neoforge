package com.qiujunawa.mcbridge.agent;

import com.qiujunawa.mcbridge.http.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Registry that dispatches tool calls and builds OpenAI-compatible tool definitions. */
public final class AgentToolRegistry {

    private final List<AgentTool> tools = new ArrayList<>();

    public void register(AgentTool tool) {
        if (tool != null) {
            tools.add(tool);
        }
    }

    public List<Map<String, Object>> specs() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (AgentTool tool : tools) {
            Map<String, Object> parameters = new LinkedHashMap<>();
            parameters.put("type", "object");
            parameters.put("properties", tool.properties());
            parameters.put("required", tool.required());
            Map<String, Object> function = new LinkedHashMap<>();
            function.put("name", tool.name());
            function.put("description", tool.description());
            function.put("parameters", parameters);
            Map<String, Object> spec = new LinkedHashMap<>();
            spec.put("type", "function");
            spec.put("function", function);
            out.add(spec);
        }
        return out;
    }

    public String execute(String name, String arguments) throws Exception {
        AgentTool tool = tools.stream()
                .filter(candidate -> candidate.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown tool: " + name));
        Map<String, Object> args = parseArgs(arguments);
        return tool.execute(args);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseArgs(String arguments) {
        if (arguments == null || arguments.isBlank()) {
            return Map.of();
        }
        Object parsed = Json.parse(arguments);
        if (!(parsed instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("Tool arguments must be a JSON object");
        }
        return (Map<String, Object>) map;
    }
}
