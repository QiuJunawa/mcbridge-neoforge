package com.qiujunawa.mcbridge.agent;

import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.qiujunawa.mcbridge.http.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Registry that dispatches tool calls and builds OpenAI-compatible tool definitions. */
public final class AgentToolRegistry {

    private final List<AgentTool> tools = new ArrayList<>();

    public void register(AgentTool tool) {
        if (tool != null) {
            tools.add(tool);
        }
    }

    public List<AgentTool> allTools() {
        return List.copyOf(tools);
    }

    public List<AgentTool> availableTools() {
        List<AgentTool> out = new ArrayList<>();
        for (AgentTool tool : tools) {
            if (isEnabled(tool)) {
                out.add(tool);
            }
        }
        return out;
    }

    public boolean isEnabled(AgentTool tool) {
        if (!BridgeConfig.CONFIG.hostAccessEnabled.get()) {
            return false;
        }
        if ("game_action".equals(groupOf(tool)) && !BridgeConfig.CONFIG.gameActionEnabled.get()) {
            return false;
        }
        List<? extends String> disabled = BridgeConfig.CONFIG.disabledTools.get();
        return disabled == null || !disabled.contains(tool.name());
    }

    public List<Map<String, Object>> specs() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (AgentTool tool : tools) {
            out.add(spec(tool, isEnabled(tool)));
        }
        return out;
    }

    public Map<String, Object> availability() {
        Map<String, List<String>> availableByGroup = new LinkedHashMap<>();
        Set<String> disabledNames = new LinkedHashSet<>();
        for (AgentTool tool : tools) {
            if (isEnabled(tool)) {
                availableByGroup.computeIfAbsent(groupOf(tool), key -> new ArrayList<>()).add(tool.name());
            } else {
                disabledNames.add(tool.name());
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("availableByGroup", availableByGroup);
        out.put("disabled", List.copyOf(disabledNames));
        return out;
    }

    public String execute(String name, String arguments) throws Exception {
        AgentTool tool = tools.stream()
                .filter(candidate -> candidate.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown tool: " + name));
        if (!isEnabled(tool)) {
            throw new IllegalArgumentException("Tool is disabled by current permission settings: " + name);
        }
        Map<String, Object> args = parseArgs(arguments);
        return tool.execute(args);
    }

    public static String groupOf(AgentTool tool) {
        String configured = tool.group();
        if (!"other".equals(configured)) {
            return configured;
        }
        String name = tool.name();
        if ("run_cmd".equals(name)) {
            return "cmd";
        }
        if (Set.of("game_state", "game_players", "game_nearby_entities", "game_block_at").contains(name)) {
            return "game_query";
        }
        if (name.startsWith("game_")) {
            return "game_action";
        }
        return "file";
    }

    private Map<String, Object> spec(AgentTool tool, boolean enabled) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", tool.properties());
        parameters.put("required", tool.required());
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", tool.name());
        String description = tool.description();
        if (!enabled) {
            description = description + "\n[DISABLED] 当前配置禁止调用此工具；工具定义仍保留在请求列表中，但不要发起该工具调用。";
        }
        function.put("description", description);
        function.put("parameters", parameters);
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("type", "function");
        spec.put("function", function);
        return spec;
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
