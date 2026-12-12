package com.qiujunawa.mcbridge.http;

import com.qiujunawa.mcbridge.McBridge;
import com.qiujunawa.mcbridge.config.BridgeConfig;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Bridge-side snapshot describing the real host environment available to the webpage. */
public final class HostEnvironment {

    private HostEnvironment() {
    }

    public static Map<String, Object> snapshot(BridgeApi api, String layout) {
        BridgeConfig config = BridgeConfig.CONFIG;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("realHost", true);
        out.put("side", api.side());
        out.put("available", api.available());
        out.put("hostOs", System.getProperty("os.name", "unknown"));
        out.put("gameVersion", "1.21.1");
        out.put("modVersion", McBridge.MOD_VERSION);
        out.put("layout", layout == null || layout.isBlank() ? "panel" : layout);
        out.put("fsMode", config.fsMode.get().name());
        out.put("cmdMode", config.cmdMode.get().name());
        out.put("workspaceRoot", config.workspaceRoot.get());
        out.put("browserInGame", true);
        out.put("availableTools", List.of(
                "list_files", "read_file", "write_file", "append_file", "edit_file",
                "create_dir", "move_path", "delete_path", "search_files", "run_cmd"
        ));
        return out;
    }
}
