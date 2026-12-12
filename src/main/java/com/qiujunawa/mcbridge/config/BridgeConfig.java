package com.qiujunawa.mcbridge.config;

import com.qiujunawa.mcbridge.agent.policy.AccessMode;
import com.qiujunawa.mcbridge.agent.policy.CmdPolicyMode;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.List;
import org.apache.commons.lang3.tuple.Pair;

/**
 * Shared configuration for the local plugin/mod bridge and in-game agent.
 *
 * <p>The bridge embeds a small HTTP service inside the Minecraft process. It does not
 * ship a web page or modify an HTML client; an external plugin calls the JSON endpoints.</p>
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

    public enum WebViewLayout {
        /** Browser fills the whole game window. */
        FULL,
        /** Browser occupies a right-hand panel; the game remains visible on the left. */
        PANEL
    }

    public enum OverlayAnchor {
        TOP_LEFT,
        TOP_RIGHT,
        BOTTOM_LEFT,
        BOTTOM_RIGHT
    }

    public final ModConfigSpec.BooleanValue enabled;
    public final ModConfigSpec.EnumValue<BindMode> bindMode;
    public final ModConfigSpec.IntValue port;
    public final ModConfigSpec.ConfigValue<String> token;
    public final ModConfigSpec.BooleanValue allowCors;
    public final ModConfigSpec.IntValue maxBodyKb;

    public final ModConfigSpec.BooleanValue agentEnabled;
    public final ModConfigSpec.BooleanValue overlayVisible;
    public final ModConfigSpec.BooleanValue hostAccessEnabled;
    public final ModConfigSpec.BooleanValue gameActionEnabled;
    public final ModConfigSpec.ConfigValue<List<? extends String>> disabledTools;
    public final ModConfigSpec.EnumValue<OverlayAnchor> overlayAnchor;
    public final ModConfigSpec.IntValue overlayOffsetX;
    public final ModConfigSpec.IntValue overlayOffsetY;
    public final ModConfigSpec.BooleanValue overlayCollapsed;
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

    public final ModConfigSpec.BooleanValue webviewEnabled;
    public final ModConfigSpec.ConfigValue<String> webviewUrl;
    public final ModConfigSpec.EnumValue<WebViewLayout> webviewLayout;
    public final ModConfigSpec.IntValue webviewPanelWidth;
    public final ModConfigSpec.BooleanValue webviewTransparent;
    public final ModConfigSpec.IntValue webviewNarrowThreshold;
    public final ModConfigSpec.BooleanValue webviewReloadOnReady;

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
                .comment("Enable the in-game AOH-style agent.")
                .define("agent_enabled", true);
        overlayVisible = builder
                .comment("Show the right-half agent HUD overlay by default.")
                .define("overlay_visible", true);
        hostAccessEnabled = builder
                .comment("Master switch for real-computer access. When enabled, file, CMD, query and game-action tools are available; when disabled, all real-side tools are unavailable.")
                .define("host_access_enabled", true);
        gameActionEnabled = builder
                .comment("Game action tools under the host-access master switch. Forced off when host access is disabled.")
                .define("game_action_enabled", true);
        disabledTools = builder
                .comment("Per-tool disabled names. Groups are only visual; each entry controls one tool.")
                .defineList("disabled_tools", List.of(), value -> value instanceof String);
        overlayAnchor = builder
                .comment("HUD overlay anchor corner.")
                .defineEnum("overlay_anchor", OverlayAnchor.TOP_RIGHT);
        overlayOffsetX = builder
                .comment("Horizontal offset in pixels from the HUD anchor.")
                .defineInRange("overlay_offset_x", 8, 0, 4096);
        overlayOffsetY = builder
                .comment("Vertical offset in pixels from the HUD anchor.")
                .defineInRange("overlay_offset_y", 8, 0, 4096);
        overlayCollapsed = builder
                .comment("Collapse the HUD overlay to its title bar.")
                .define("overlay_collapsed", false);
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

        webviewEnabled = builder
                .comment("Enable the in-game embedded webpage view.")
                .define("webview_enabled", true);
        webviewUrl = builder
                .comment("Base URL opened by the in-game browser. May be a remote Pages page or a local static HTML file.")
                .define("webview_url", "https://qiujunawa.github.io/Agent-On-HTML/index-v2.html");
        webviewLayout = builder
                .comment("Default embedded browser layout: FULL or PANEL.")
                .defineEnum("webview_layout", WebViewLayout.PANEL);
        webviewPanelWidth = builder
                .comment("Panel browser width in pixels; narrow screens fall back to FULL automatically.")
                .defineInRange("webview_panel_width", 640, 240, 2000);
        webviewTransparent = builder
                .comment("Browser background transparency. Keep false for readability unless the page needs it.")
                .define("webview_transparent", false);
        webviewNarrowThreshold = builder
                .comment("Window width below which PANEL layout automatically falls back to FULL.")
                .defineInRange("webview_narrow_threshold", 768, 320, 2560);
        webviewReloadOnReady = builder
                .comment("Reload the mcbridge plugin once after the in-game environment handshake to refresh tools.")
                .define("webview_reload_on_ready", true);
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
                "chat", "command", "look", "jump", "attack", "break_block", "use", "hotbar_slot",
                "nearby_entities", "block_at"
        );
    }
}
