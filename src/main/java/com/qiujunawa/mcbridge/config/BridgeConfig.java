package com.qiujunawa.mcbridge.config;

import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.List;
import org.apache.commons.lang3.tuple.Pair;

/**
 * Shared configuration for the local plugin/mod bridge.
 *
 * <p>The bridge embeds a small HTTP service inside the Minecraft process. It does not
 * ship a web page or modify an HTML client; an external plugin calls the JSON endpoints.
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

    public final ModConfigSpec.BooleanValue enabled;
    public final ModConfigSpec.EnumValue<BindMode> bindMode;
    public final ModConfigSpec.IntValue port;
    public final ModConfigSpec.ConfigValue<String> token;
    public final ModConfigSpec.BooleanValue allowCors;
    public final ModConfigSpec.IntValue maxBodyKb;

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
                "chat", "command", "look", "jump", "attack", "use", "hotbar_slot",
                "nearby_entities", "block_at"
        );
    }
}
