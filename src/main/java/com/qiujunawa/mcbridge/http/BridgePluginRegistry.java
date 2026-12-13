package com.qiujunawa.mcbridge.http;

import com.qiujunawa.mcbridge.config.BridgeConfig;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
/**
 * Registry for manually registered or AOH-synced bridge callers.
 *
 * <p>The global config token remains a master token. Per-plugin entries can carry
 * their own token and a capability list. Read-only inspection endpoints are allowed
 * for every authenticated caller; mutating actions must be listed in the plugin's
 * capabilities unless the caller uses the global master token.</p>
 */
public final class BridgePluginRegistry {

    /** A resolved bridge caller identity for one HTTP request. */
    public record Principal(
            String id,
            String source,
            boolean global,
            boolean trusted,
            List<String> capabilities
    ) {
    }

    private static final Path FILE = Path.of("config", "mcbridge-plugins.json");
    private static final List<PluginEntry> ENTRIES = Collections.synchronizedList(new ArrayList<>());

    private static final List<String> READ_ONLY_ACTIONS = List.of(
            "state", "players", "nearby_entities", "block_at"
    );

    private static final Set<String> HOST_FILE_TOOLS = Set.of(
            "list_files", "read_file", "write_file", "append_file", "edit_file",
            "create_dir", "move_path", "delete_path", "search_files"
    );

    private static final Set<String> HOST_CMD_TOOLS = Set.of("run_cmd");

    private BridgePluginRegistry() {
    }

    static {
        load();
    }

    /** Plugin entry persisted under {@code config/mcbridge-plugins.json}. */
    public static final class PluginEntry {
        public String id = "";
        public String name = "";
        public String source = "manual";
        public String token = "";
        public boolean enabled = true;
        public boolean trusted = false;
        public List<String> capabilities = new ArrayList<>();
        public String lastSeen = "";
        public String note = "";
    }

    public static List<PluginEntry> entries() {
        synchronized (ENTRIES) {
            return new ArrayList<>(ENTRIES);
        }
    }

    public static boolean allows(Principal principal, String action) {
        if (principal == null) {
            return false;
        }
        if (principal.global()) {
            return true;
        }
        if (READ_ONLY_ACTIONS.contains(action)) {
            return true;
        }
        if ("chat_reply".equals(action)) {
            return principal.capabilities().contains("chat") || principal.capabilities().contains("chat_reply");
        }
        return principal.capabilities().contains(action);
    }

    public static boolean allowsHostTool(Principal principal, String tool) {
        if (principal == null) {
            return false;
        }
        if (principal.global()) {
            return true;
        }
        if (HOST_FILE_TOOLS.contains(tool)) {
            return principal.capabilities().contains("host_fs");
        }
        if (HOST_CMD_TOOLS.contains(tool)) {
            return principal.capabilities().contains("host_cmd");
        }
        return false;
    }

    public static boolean isKnownHostTool(String tool) {
        return HOST_FILE_TOOLS.contains(tool) || HOST_CMD_TOOLS.contains(tool);
    }

    /**
     * Resolve the bearer token against the global master token and per-plugin entries.
     * Loopback callers are still accepted when no master token is configured, matching
     * the original development-mode behavior.
     */
    public static Principal authenticate(String presented, boolean loopback) {
        String master = BridgeConfig.CONFIG.token.get().trim();
        if (presented != null) {
            if (!master.isEmpty() && constantEquals(master, presented)) {
                return new Principal("master", "global", true, true, List.of());
            }
            synchronized (ENTRIES) {
                for (PluginEntry entry : ENTRIES) {
                    if (!entry.enabled || entry.token.isEmpty()) {
                        continue;
                    }
                    if (constantEquals(entry.token, presented)) {
                        return new Principal(
                                entry.id, entry.source, false, entry.trusted,
                                List.copyOf(entry.capabilities)
                        );
                    }
                }
            }
            return null;
        }

        if (loopback) {
            return new Principal("loopback", "loopback", true, true, List.of());
        }
        return null;
    }

    /** Register or update an AOH-synced plugin identity. */
    public static Principal register(Map<String, Object> body) {
        String id = Json.asString(body.get("id"), "").trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "-");
        if (id.isEmpty()) {
            throw new IllegalArgumentException("Plugin id is required.");
        }

        synchronized (ENTRIES) {
            PluginEntry entry = ENTRIES.stream()
                    .filter(e -> e.id.equals(id))
                    .findFirst()
                    .orElse(null);
            if (entry == null) {
                entry = new PluginEntry();
                entry.id = id;
                ENTRIES.add(entry);
            }

            entry.name = Json.asString(body.get("name"), entry.name.isEmpty() ? id : entry.name);
            entry.source = "aoh_sync";
            entry.token = Json.asString(body.get("token"), entry.token).trim();
            entry.enabled = Json.asBool(body.get("enabled"), entry.enabled);
            entry.trusted = Json.asBool(body.get("trusted"), entry.trusted);
            entry.note = Json.asString(body.get("note"), entry.note);
            entry.lastSeen = Instant.now().toString();

            Object capabilityValue = body.get("capabilities");
            if (capabilityValue instanceof List<?> capabilityList) {
                List<String> normalized = new ArrayList<>();
                for (Object item : capabilityList) {
                    String capability = Json.asString(item, "").trim().toLowerCase(Locale.ROOT);
                    if (!capability.isEmpty() && !normalized.contains(capability)) {
                        normalized.add(capability);
                    }
                }
                entry.capabilities = normalized;
            }

            save();
            return new Principal(entry.id, entry.source, false, entry.trusted, List.copyOf(entry.capabilities));
        }
    }

    public static List<Map<String, Object>> summaries() {
        List<Map<String, Object>> out = new ArrayList<>();
        synchronized (ENTRIES) {
            for (PluginEntry entry : ENTRIES) {
                Map<String, Object> map = new LinkedHashMap<>();
                map.put("id", entry.id);
                map.put("name", entry.name);
                map.put("source", entry.source);
                map.put("enabled", entry.enabled);
                map.put("trusted", entry.trusted);
                map.put("capabilities", List.copyOf(entry.capabilities));
                map.put("last_seen", entry.lastSeen);
                map.put("note", entry.note);
                out.add(map);
            }
        }
        return out;
    }

    private static void load() {
        if (!Files.exists(FILE)) {
            return;
        }
        try {
            Object parsed = Json.parse(Files.readString(FILE, StandardCharsets.UTF_8));
            Map<String, Object> root = Json.asObject(parsed);
            Object pluginsValue = root.get("plugins");
            if (!(pluginsValue instanceof List<?> pluginList)) {
                return;
            }
            synchronized (ENTRIES) {
                ENTRIES.clear();
                for (Object item : pluginList) {
                    Map<String, Object> map = Json.asObject(item);
                    PluginEntry entry = new PluginEntry();
                    entry.id = Json.asString(map.get("id"), "");
                    entry.name = Json.asString(map.get("name"), entry.id);
                    entry.source = Json.asString(map.get("source"), "manual");
                    entry.token = Json.asString(map.get("token"), "");
                    entry.enabled = Json.asBool(map.get("enabled"), true);
                    entry.trusted = Json.asBool(map.get("trusted"), false);
                    entry.note = Json.asString(map.get("note"), "");
                    entry.lastSeen = Json.asString(map.get("last_seen"), "");
                    Object capabilities = map.get("capabilities");
                    if (capabilities instanceof List<?> list) {
                        for (Object capability : list) {
                            entry.capabilities.add(Json.asString(capability, ""));
                        }
                    }
                    if (!entry.id.isEmpty()) {
                        ENTRIES.add(entry);
                    }
                }
            }
        } catch (Exception e) {
            // A broken plugin registry should not prevent the bridge from starting.
            ENTRIES.clear();
        }
    }

    private static void save() {
        Map<String, Object> root = new LinkedHashMap<>();
        List<Map<String, Object>> plugins = new ArrayList<>();
        synchronized (ENTRIES) {
            for (PluginEntry entry : ENTRIES) {
                Map<String, Object> map = new LinkedHashMap<>();
                map.put("id", entry.id);
                map.put("name", entry.name);
                map.put("source", entry.source);
                map.put("token", entry.token);
                map.put("enabled", entry.enabled);
                map.put("trusted", entry.trusted);
                map.put("capabilities", List.copyOf(entry.capabilities));
                map.put("last_seen", entry.lastSeen);
                map.put("note", entry.note);
                plugins.add(map);
            }
        }
        root.put("plugins", plugins);
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, Json.write(root), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            // Registry may be read-only in the current environment; in-memory state still works.
        }
    }

    private static boolean constantEquals(String expected, String presented) {
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                presented.getBytes(StandardCharsets.UTF_8)
        );
    }
}
