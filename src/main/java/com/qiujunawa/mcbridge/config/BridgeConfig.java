package com.qiujunawa.mcbridge.config;

import com.qiujunawa.mcbridge.agent.policy.AccessMode;
import com.qiujunawa.mcbridge.agent.policy.CmdPolicyMode;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.List;
import org.apache.commons.lang3.tuple.Pair;

/**
 * Shared configuration for the local plugin/mod bridge.
 *
 * <p>The remaster keeps only a JSON HTTP bridge. There is no bundled web page, embedded
 * browser, HUD screen or MCEF dependency. External AOH plugins read chat history and
 * call bridge actions over the local loopback/LAN service.</p>
 */
public final class BridgeConfig {

    public enum BindMode {
        /** Only 127.0.0.1 / ::1. Other devices cannot reach the bridge. */
        LOOPBACK("127.0.0.1"),
        /** Bind 0.0.0.0. LAN devices can reach it; a token is strongly recommended. */
        LAN("0.0.0.0");

        private final String host;

        BindMode(String host) {
            this.host = host;
        }

        public String host() {
            return host;
        }
    }

    public enum ReplyStyle {
        /** Render replies as {@code [prefix] message}. */
        PREFIX,
        /** Render replies as {@code [prefix] target: message}. */
        PREFIX_AND_TARGET
    }

    public enum PlayerFilterMode {
        /** Capture every visible player message. */
        ALL,
        /** Capture only players listed in {@link #filteredPlayers}. */
        WHITELIST,
        /** Capture every player except those listed in {@link #filteredPlayers}. */
        BLACKLIST
    }

    public enum ChatBatchMode {
        /** Write each captured message directly to history. */
        SINGLE,
        /** Hold player messages in a pending buffer until threshold or manual flush. */
        BUFFERED
    }

    public final ModConfigSpec.BooleanValue enabled;
    public final ModConfigSpec.EnumValue<BindMode> bindMode;
    public final ModConfigSpec.IntValue port;
    public final ModConfigSpec.ConfigValue<String> token;
    public final ModConfigSpec.BooleanValue allowCors;
    public final ModConfigSpec.IntValue maxBodyKb;

    public final ModConfigSpec.BooleanValue agentEnabled;
    public final ModConfigSpec.BooleanValue hostAccessEnabled;
    public final ModConfigSpec.BooleanValue gameActionEnabled;
    public final ModConfigSpec.ConfigValue<List<? extends String>> disabledTools;
    public final ModConfigSpec.ConfigValue<String> workspaceRoot;
    public final ModConfigSpec.EnumValue<AccessMode> fsMode;
    public final ModConfigSpec.EnumValue<CmdPolicyMode> cmdMode;
    public final ModConfigSpec.ConfigValue<String> cmdWhitelist;
    public final ModConfigSpec.IntValue cmdTimeoutSec;
    public final ModConfigSpec.IntValue cmdMaxOutputChars;
    public final ModConfigSpec.IntValue agentMaxLoops;
    public final ModConfigSpec.IntValue agentMaxToolCalls;
    public final ModConfigSpec.ConfigValue<String> agentBaseUrl;
    public final ModConfigSpec.ConfigValue<String> agentApiKey;
    public final ModConfigSpec.ConfigValue<String> agentModel;
    public final ModConfigSpec.DoubleValue agentTemperature;

    public final ModConfigSpec.BooleanValue chatEnabled;
    public final ModConfigSpec.BooleanValue watchOtherPlayers;
    public final ModConfigSpec.BooleanValue ignoreSelf;
    public final ModConfigSpec.BooleanValue includeSystemMessages;
    public final ModConfigSpec.BooleanValue captureActionbar;
    public final ModConfigSpec.BooleanValue captureTitles;
    public final ModConfigSpec.BooleanValue captureToasts;
    public final ModConfigSpec.BooleanValue captureLocalChat;
    public final ModConfigSpec.ConfigValue<String> replyPrefix;
    public final ModConfigSpec.EnumValue<ReplyStyle> replyStyle;
    public final ModConfigSpec.EnumValue<PlayerFilterMode> filterMode;
    public final ModConfigSpec.ConfigValue<List<? extends String>> filteredPlayers;
    public final ModConfigSpec.IntValue maxHistory;
    public final ModConfigSpec.EnumValue<ChatBatchMode> chatBatchMode;
    public final ModConfigSpec.IntValue chatBatchThreshold;
    public final ModConfigSpec.BooleanValue chatBatchIncludeSystem;
    public final ModConfigSpec.IntValue chatBatchPendingLimit;

    public final ModConfigSpec.BooleanValue remoteInputEnabled;
    public final ModConfigSpec.IntValue framePollIntervalMs;
    public final ModConfigSpec.DoubleValue frameScale;
    public final ModConfigSpec.DoubleValue frameJpegQuality;

    private BridgeConfig(ModConfigSpec.Builder builder) {
        enabled = builder
                .comment("Enable the local bridge HTTP service.")
                .define("enabled", true);
        bindMode = builder
                .comment("LOOPBACK = localhost only; LAN = 0.0.0.0, reachable by other devices on the network.")
                .defineEnum("bind_mode", BindMode.LOOPBACK);
        port = builder
                .comment("TCP port for the bridge service.")
                .defineInRange("port", 25580, 1, 65535);
        token = builder
                .comment("Bearer token required by non-loopback callers. Leave empty only for loopback-only development.")
                .define("token", "");
        allowCors = builder
                .comment("Allow browser callers through CORS. Token authentication still applies.")
                .define("allow_cors", true);
        maxBodyKb = builder
                .comment("Maximum accepted JSON request body size, in kilobytes.")
                .defineInRange("max_body_kb", 64, 8, 1024);

        agentEnabled = builder
                .comment("Enable the optional in-game agent runtime used by bridge tools.")
                .define("agent_enabled", true);
        hostAccessEnabled = builder
                .comment("Master switch for real-computer access. When enabled, file, CMD, query and game-action tools are available; when disabled, all real-side tools are unavailable.")
                .define("host_access_enabled", true);
        gameActionEnabled = builder
                .comment("Game action tools under the host-access master switch. Forced off when host access is disabled.")
                .define("game_action_enabled", true);
        disabledTools = builder
                .comment("Per-tool disabled names. Groups are only visual; each entry controls one tool.")
                .defineList("disabled_tools", List.of(), value -> value instanceof String);
        workspaceRoot = builder
                .comment("Agent workspace root, relative to the Minecraft directory unless an absolute path is used.")
                .define("workspace_root", "config/mcbridge/agent-workspace");
        fsMode = builder
                .comment("File access mode: WORKSPACE, READ_OUTSIDE, ABSOLUTE.")
                .defineEnum("fs_mode", AccessMode.WORKSPACE);
        cmdMode = builder
                .comment("CMD policy: BLOCKLIST, WHITELIST, UNRESTRICTED.")
                .defineEnum("cmd_mode", CmdPolicyMode.BLOCKLIST);
        cmdWhitelist = builder
                .comment("Comma-separated command prefixes allowed in WHITELIST mode.")
                .define("cmd_whitelist", "");
        cmdTimeoutSec = builder
                .comment("Default CMD timeout in seconds; hard cap 120 seconds.")
                .defineInRange("cmd_timeout_sec", 30, 1, 120);
        cmdMaxOutputChars = builder
                .comment("Maximum captured CMD stdout/stderr characters per tool result.")
                .defineInRange("cmd_max_output_chars", 20000, 1000, 200000);
        agentMaxLoops = builder
                .comment("Maximum tool-call rounds for one in-game agent task.")
                .defineInRange("agent_max_loops", 20, 1, 100);
        agentMaxToolCalls = builder
                .comment("Maximum tool calls for one in-game agent task.")
                .defineInRange("agent_max_tool_calls", 60, 1, 500);
        agentBaseUrl = builder
                .comment("Local fallback OpenAI-compatible base URL when no AOH pushed profile is available.")
                .define("agent_base_url", "");
        agentApiKey = builder
                .comment("Local fallback API key. It is not shown in the overlay or written to logs.")
                .define("agent_api_key", "");
        agentModel = builder
                .comment("Local fallback model name.")
                .define("agent_model", "");
        agentTemperature = builder
                .comment("Local fallback sampling temperature.")
                .defineInRange("agent_temperature", 0.3, 0.0, 2.0);

        chatEnabled = builder
                .comment("Capture chat messages for the external AOH plugin.")
                .define("chat_enabled", true);
        watchOtherPlayers = builder
                .comment("Expose messages sent by other players. When false, only local/system context is captured according to the other chat options.")
                .define("watch_other_players", true);
        ignoreSelf = builder
                .comment("Do not store messages sent by the local player on the client side.")
                .define("ignore_self", true);
        includeSystemMessages = builder
                .comment("Include system/chat-window messages. Most plugin workflows should leave this off.")
                .define("include_system_messages", false);
        captureActionbar = builder
                .comment("Capture Actionbar/overlay messages that bypass the normal chat event.")
                .define("chat_capture_actionbar", true);
        captureTitles = builder
                .comment("Capture title and subtitle messages that bypass the normal chat event.")
                .define("chat_capture_titles", true);
        captureToasts = builder
                .comment("Capture advancement, recipe and system toast notifications.")
                .define("chat_capture_toasts", false);
        captureLocalChat = builder
                .comment("Capture messages added directly to the client chat component without a network packet.")
                .define("chat_capture_local_chat", true);
        replyPrefix = builder
                .comment("Prefix added to AI replies so players can distinguish AI messages from player messages.")
                .define("reply_prefix", "[AI]");
        replyStyle = builder
                .comment("Reply formatting: PREFIX = [AI] message; PREFIX_AND_TARGET = [AI] target: message.")
                .defineEnum("reply_style", ReplyStyle.PREFIX);
        filterMode = builder
                .comment("Player message filter: ALL, WHITELIST, BLACKLIST.")
                .defineEnum("chat_filter_mode", PlayerFilterMode.ALL);
        filteredPlayers = builder
                .comment("Player names used by WHITELIST or BLACKLIST filtering. Names are compared case-insensitively.")
                .defineList("filtered_players", List.of(), value -> value instanceof String);
        maxHistory = builder
                .comment("Maximum retained chat messages. Older messages are discarded.")
                .defineInRange("chat_max_history", 200, 10, 2000);
        chatBatchMode = builder
                .comment("SINGLE sends each message directly; BUFFERED batches pending messages until flush.")
                .defineEnum("chat_batch_mode", ChatBatchMode.SINGLE);
        chatBatchThreshold = builder
                .comment("Number of buffered player messages that trigger an automatic flush.")
                .defineInRange("chat_batch_threshold", 3, 1, 20);
        chatBatchIncludeSystem = builder
                .comment("Keep system messages in the batch buffer; otherwise system messages bypass the buffer.")
                .define("chat_batch_include_system", false);
        chatBatchPendingLimit = builder
                .comment("Maximum pending buffered messages before the oldest pending batch is force flushed.")
                .defineInRange("chat_batch_pending_limit", 100, 10, 500);

        remoteInputEnabled = builder
                .comment("Master switch for remote keyboard/input injection from the AOH panel. Off by default; action keys still follow game_action_enabled.")
                .define("remote_input_enabled", false);
        framePollIntervalMs = builder
                .comment("Default poll interval in milliseconds for the panel frame preview.")
                .defineInRange("frame_poll_interval_ms", 500, 100, 5000);
        frameScale = builder
                .comment("Default downscale factor for the panel frame preview, 0.25 to 1.0.")
                .defineInRange("frame_scale", 0.5, 0.25, 1.0);
        frameJpegQuality = builder
                .comment("Default JPEG quality for the panel frame preview, 0.3 to 0.95.")
                .defineInRange("frame_jpeg_quality", 0.7, 0.3, 0.95);
    }

    public static final ModConfigSpec SPEC;
    public static final BridgeConfig CONFIG;

    static {
        Pair<BridgeConfig, ModConfigSpec> pair = new ModConfigSpec.Builder().configure(BridgeConfig::new);
        CONFIG = pair.getLeft();
        SPEC = pair.getRight();
    }

    public static List<String> toolList() {
        return List.of(
                "health", "info", "state", "players", "screenshot",
                "chat", "chat_reply", "chat_pending", "chat_flush", "command", "look", "jump", "attack", "break_block", "use", "hotbar_slot",
                "nearby_entities", "block_at", "frame", "input_key", "input_type", "input_mouse", "input_look"
        );
    }
}
