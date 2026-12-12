package com.qiujunawa.mcbridge.agent;

import java.util.Map;

/** A callable tool exposed to the in-game agent model. */
public interface AgentTool {

    /** Stable tool name sent to the model. */
    String name();

    /** Human/tool description shown in the tool definition. */
    String description();

    /** JSON Schema properties for the tool arguments. */
    Map<String, Object> properties();

    /** Required argument names. */
    default java.util.List<String> required() {
        return java.util.List.of();
    }

    /** Visual permission group; tool switches still apply to individual tool names. */
    default String group() {
        return "other";
    }

    /** Execute the tool and return a text/JSON-compatible result. */
    String execute(Map<String, Object> args) throws Exception;
}
