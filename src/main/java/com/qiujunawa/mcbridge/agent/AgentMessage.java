package com.qiujunawa.mcbridge.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One conversation or tool-result message for the in-game agent. */
public final class AgentMessage {

    public enum Role {
        SYSTEM, USER, ASSISTANT, TOOL
    }

    public record ToolCall(String id, String name, String arguments) {
    }

    private final Role role;
    private final String content;
    private final String toolCallId;
    private final String toolName;
    private final String arguments;
    private final String status;
    private final List<ToolCall> toolCalls;
    private final long createdAt;

    private AgentMessage(Role role, String content, String toolCallId, String toolName,
                         String arguments, String status, List<ToolCall> toolCalls) {
        this.role = role;
        this.content = content == null ? "" : content;
        this.toolCallId = toolCallId;
        this.toolName = toolName;
        this.arguments = arguments == null ? "" : arguments;
        this.status = status;
        this.toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        this.createdAt = System.currentTimeMillis();
    }

    public static AgentMessage system(String content) {
        return new AgentMessage(Role.SYSTEM, content, null, null, "", null, null);
    }

    public static AgentMessage user(String content) {
        return new AgentMessage(Role.USER, content, null, null, "", null, null);
    }

    public static AgentMessage assistant(String content, List<ToolCall> toolCalls) {
        return new AgentMessage(Role.ASSISTANT, content, null, null, "", null, toolCalls);
    }

    public static AgentMessage tool(String toolCallId, String toolName, String arguments,
                                    String status, String result) {
        return new AgentMessage(Role.TOOL, result, toolCallId, toolName, arguments, status, null);
    }

    public Role role() {
        return role;
    }

    public String content() {
        return content;
    }

    public String toolCallId() {
        return toolCallId;
    }

    public String toolName() {
        return toolName;
    }

    public String arguments() {
        return arguments;
    }

    public String status() {
        return status;
    }

    public List<ToolCall> toolCalls() {
        return toolCalls;
    }

    public long createdAt() {
        return createdAt;
    }

    /** Convert to the OpenAI-compatible message shape. */
    public Map<String, Object> toApiModel() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("role", role.name().toLowerCase());
        out.put("content", content);
        if (role == Role.TOOL) {
            out.put("tool_call_id", toolCallId);
        }
        if (!toolCalls.isEmpty()) {
            List<Map<String, Object>> calls = new ArrayList<>();
            for (ToolCall call : toolCalls) {
                Map<String, Object> fn = new LinkedHashMap<>();
                fn.put("name", call.name());
                fn.put("arguments", call.arguments());
                Map<String, Object> spec = new LinkedHashMap<>();
                spec.put("id", call.id());
                spec.put("type", "function");
                spec.put("function", fn);
                calls.add(spec);
            }
            out.put("tool_calls", calls);
        }
        return out;
    }

    /** Snapshot for HUD rendering; never includes secrets. */
    public Map<String, Object> toView() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("role", role.name().toLowerCase());
        out.put("content", content);
        out.put("toolName", toolName);
        out.put("status", status);
        out.put("createdAt", createdAt);
        List<Map<String, Object>> calls = new ArrayList<>();
        for (ToolCall call : toolCalls) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", call.name());
            item.put("arguments", call.arguments());
            calls.add(item);
        }
        out.put("toolCalls", calls);
        return out;
    }
}
