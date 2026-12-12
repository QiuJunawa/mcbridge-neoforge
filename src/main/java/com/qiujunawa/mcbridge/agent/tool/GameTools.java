package com.qiujunawa.mcbridge.agent.tool;

import com.qiujunawa.mcbridge.agent.AgentTool;
import com.qiujunawa.mcbridge.agent.AgentToolRegistry;
import com.qiujunawa.mcbridge.http.BridgeApi;
import com.qiujunawa.mcbridge.http.BridgeServer;
import com.qiujunawa.mcbridge.http.Json;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Minecraft game inspection/action tools for the in-game agent. */
public final class GameTools {

    private GameTools() {
    }

    public static void register(AgentToolRegistry registry) {
        registry.register(tool("game_state", "Read local player, world, inventory and crosshair target.", "state", Map.of(), List.of()));
        registry.register(tool("game_players", "List visible local players.", "players", Map.of(), List.of()));
        registry.register(tool("game_chat", "Send a chat message from the local player.", "chat",
                Map.of("message", Map.of("type", "string", "description", "Chat message.")), List.of("message")));
        registry.register(tool("game_command", "Send a client command. Do not include a leading slash.", "command",
                Map.of("command", Map.of("type", "string", "description", "Command without leading slash.")), List.of("command")));
        registry.register(tool("game_look", "Set local player yaw/pitch.", "look",
                Map.of(
                        "yaw", Map.of("type", "number", "description", "Yaw in degrees."),
                        "pitch", Map.of("type", "number", "description", "Pitch in degrees.")),
                List.of()));
        registry.register(tool("game_jump", "Make the local player jump.", "jump", Map.of(), List.of()));
        registry.register(tool("game_attack", "Attack the crosshair entity or nearest entity within radius.", "attack",
                Map.of("radius", Map.of("type", "number", "description", "Search radius in blocks.")), List.of()));
        registry.register(tool("game_break_block", "Mine the crosshair block or the block at coordinates; call again while it is still destroying.", "break_block",
                Map.of(
                        "x", Map.of("type", "integer", "description", "Block X; optional when looking at a block."),
                        "y", Map.of("type", "integer", "description", "Block Y; optional when looking at a block."),
                        "z", Map.of("type", "integer", "description", "Block Z; optional when looking at a block.")),
                List.of()));
        registry.register(tool("game_use", "Use the held item or target block/entity.", "use", Map.of(), List.of()));
        registry.register(tool("game_hotbar_slot", "Select a hotbar slot between 0 and 8.", "hotbar_slot",
                Map.of("slot", Map.of("type", "integer", "description", "Hotbar slot 0-8.")), List.of("slot")));
        registry.register(tool("game_nearby_entities", "List nearby alive entities.", "nearby_entities",
                Map.of("radius", Map.of("type", "number", "description", "Search radius in blocks; default 16.")), List.of()));
        registry.register(tool("game_block_at", "Read the block at coordinates or crosshair target.", "block_at",
                Map.of(
                        "x", Map.of("type", "integer", "description", "Block X; optional."),
                        "y", Map.of("type", "integer", "description", "Block Y; optional."),
                        "z", Map.of("type", "integer", "description", "Block Z; optional.")),
                List.of()));
    }

    private static AgentTool tool(String name, String description, String action,
                                  Map<String, Object> properties, List<String> required) {
        return new AgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String description() {
                return description;
            }

            @Override
            public Map<String, Object> properties() {
                return properties;
            }

            @Override
            public List<String> required() {
                return required;
            }

            @Override
            public String execute(Map<String, Object> args) throws Exception {
                BridgeApi api = BridgeServer.activeApi();
                Object result = api.action(action, args == null ? Map.of() : args);
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("action", action);
                out.put("result", result);
                return Json.write(out);
            }
        };
    }
}
