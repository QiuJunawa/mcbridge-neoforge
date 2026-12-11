package com.qiujunawa.mcbridge.agent.tool;

import com.qiujunawa.mcbridge.agent.AgentTool;
import com.qiujunawa.mcbridge.agent.AgentToolRegistry;
import com.qiujunawa.mcbridge.agent.policy.CmdPolicyMode;
import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.qiujunawa.mcbridge.http.Json;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** CMD command execution tool for the in-game agent. */
public final class CmdTools {

    private static final List<String> BLOCKLIST = List.of(
            "rm -rf", "del /s", "rmdir /s", "rd /s", "rd /q", "format ",
            "shutdown ", "diskpart", "reg delete", "net user", "netsh advfirewall",
            "cipher ", "powershell -enc", "powershell -encodedcommand"
    );

    private CmdTools() {
    }

    public static void register(AgentToolRegistry registry) {
        registry.register(runCmd());
    }

    private static AgentTool runCmd() {
        return new AgentTool() {
            @Override
            public String name() {
                return "run_cmd";
            }

            @Override
            public String description() {
                return "Run a Windows CMD command and capture stdout/stderr. The default cwd is the agent workspace.";
            }

            @Override
            public Map<String, Object> properties() {
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("command", Map.of("type", "string", "description", "CMD command text."));
                props.put("cwd", Map.of("type", "string", "description", "Optional working directory."));
                props.put("timeout_sec", Map.of("type", "integer", "description", "Optional timeout in seconds; default 30, cap 120."));
                return props;
            }

            @Override
            public List<String> required() {
                return List.of("command");
            }

            @Override
            public String execute(Map<String, Object> args) throws Exception {
                String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
                if (!os.contains("win")) {
                    throw new IllegalStateException("CMD execution is only available on Windows; current OS: " + os);
                }

                String command = Json.asString(args.get("command"), "").trim();
                if (command.isEmpty()) {
                    throw new IllegalArgumentException("command is required");
                }
                validate(command);

                Path cwd = resolveCwd(Json.asString(args.get("cwd"), ""));
                int timeout = Math.min(BridgeConfig.CONFIG.cmdTimeoutSec.get(),
                        Math.max(1, Json.asInt(args.get("timeout_sec"), BridgeConfig.CONFIG.cmdTimeoutSec.get())));

                Process process = new ProcessBuilder("cmd.exe", "/c", command)
                        .directory(cwd.toFile())
                        .redirectErrorStream(true)
                        .start();

                byte[] stdout;
                byte[] stderr = new byte[0];
                int exitCode;
                boolean timedOut = false;
                try {
                    stdout = process.getInputStream().readAllBytes();
                    if (!process.waitFor(timeout, TimeUnit.SECONDS)) {
                        timedOut = true;
                        process.destroyForcibly();
                        process.waitFor(2, TimeUnit.SECONDS);
                    }
                    exitCode = process.exitValue();
                } catch (InterruptedException e) {
                    process.destroyForcibly();
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("CMD interrupted", e);
                }

                int maxChars = BridgeConfig.CONFIG.cmdMaxOutputChars.get();
                String out = truncate(new String(stdout, StandardCharsets.UTF_8), maxChars);
                String err = truncate(new String(stderr, StandardCharsets.UTF_8), maxChars);

                Map<String, Object> result = new LinkedHashMap<>();
                result.put("command", command);
                result.put("cwd", cwd.toString());
                result.put("exitCode", exitCode);
                result.put("timedOut", timedOut);
                result.put("stdout", out);
                result.put("stderr", err);
                return Json.write(result);
            }
        };
    }

    private static void validate(String command) {
        CmdPolicyMode mode = BridgeConfig.CONFIG.cmdMode.get();
        if (mode == CmdPolicyMode.UNRESTRICTED) {
            return;
        }
        String lower = command.toLowerCase(Locale.ROOT);
        List<String> segments = splitSegments(lower);
        if (mode == CmdPolicyMode.BLOCKLIST) {
            for (String segment : segments) {
                for (String blocked : BLOCKLIST) {
                    if (segment.contains(blocked)) {
                        throw new IllegalArgumentException("Command is blocked by CMD policy: " + blocked.trim());
                    }
                }
            }
            return;
        }
        List<String> allowed = new ArrayList<>();
        for (String item : BridgeConfig.CONFIG.cmdWhitelist.get().split(",")) {
            String trimmed = item.trim();
            if (!trimmed.isEmpty()) {
                allowed.add(trimmed.toLowerCase(Locale.ROOT));
            }
        }
        if (allowed.isEmpty()) {
            throw new IllegalArgumentException("CMD whitelist mode has no allowed commands configured.");
        }
        boolean permitted = segments.stream().anyMatch(segment -> allowed.stream().anyMatch(segment::startsWith));
        if (!permitted) {
            throw new IllegalArgumentException("Command is not in the CMD whitelist.");
        }
    }

    private static List<String> splitSegments(String command) {
        List<String> segments = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);
            if ((c == '&' || c == '|' || c == ';') && (i == 0 || command.charAt(i - 1) != '^')) {
                segments.add(current.toString().trim());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        segments.add(current.toString().trim());
        return segments;
    }

    private static Path resolveCwd(String raw) throws IOException {
        Path root = Path.of(BridgeConfig.CONFIG.workspaceRoot.get().trim());
        if (!root.isAbsolute()) {
            root = Minecraft.getInstance().gameDirectory.toPath().resolve(root).normalize();
        }
        Files.createDirectories(root);
        if (raw == null || raw.isBlank()) {
            return root;
        }
        Path requested = Path.of(raw.trim());
        if (!requested.isAbsolute()) {
            requested = root.resolve(requested).normalize();
        }
        Files.createDirectories(requested);
        return requested;
    }

    private static String truncate(String value, int limit) {
        if (value == null) return "";
        return value.length() <= limit ? value : value.substring(0, limit) + "…[truncated]";
    }
}
