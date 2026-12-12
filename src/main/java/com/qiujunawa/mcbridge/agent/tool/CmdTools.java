package com.qiujunawa.mcbridge.agent.tool;

import com.qiujunawa.mcbridge.agent.AgentTool;
import com.qiujunawa.mcbridge.agent.AgentToolRegistry;
import com.qiujunawa.mcbridge.agent.policy.CmdPolicyMode;
import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.qiujunawa.mcbridge.http.Json;
import net.minecraft.client.Minecraft;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Cross-platform terminal command execution tool for the in-game agent. */
public final class CmdTools {

    private record Shell(String executable, String argument, String label) {
    }

    private static final List<String> BLOCKLIST = List.of(
            "rm -rf", "rm -r", "sudo rm", "mkfs", "dd if=", "del /s", "rmdir /s", "rd /s", "rd /q",
            "format ", "shutdown ", "diskpart", "reg delete", "net user", "netsh advfirewall",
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
                return "Run a terminal command on the host. Windows uses cmd.exe; Linux/macOS uses bash when available, otherwise /bin/sh. The default cwd is the agent workspace.";
            }

            @Override
            public Map<String, Object> properties() {
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("command", Map.of("type", "string", "description", "Terminal/shell command text."));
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
                Shell shell = resolveShell();

                String command = Json.asString(args.get("command"), "").trim();
                if (command.isEmpty()) {
                    throw new IllegalArgumentException("command is required");
                }
                validate(command);

                Path cwd = resolveCwd(Json.asString(args.get("cwd"), ""));
                int timeout = Math.min(BridgeConfig.CONFIG.cmdTimeoutSec.get(),
                        Math.max(1, Json.asInt(args.get("timeout_sec"), BridgeConfig.CONFIG.cmdTimeoutSec.get())));

                Process process = new ProcessBuilder(shell.executable(), shell.argument(), command)
                        .directory(cwd.toFile())
                        .redirectErrorStream(true)
                        .start();

                ByteArrayOutputStream stdoutBuffer = new ByteArrayOutputStream();
                Thread drain = new Thread(() -> {
                    try (InputStream in = process.getInputStream()) {
                        in.transferTo(stdoutBuffer);
                    } catch (IOException ignored) {
                    }
                });
                drain.setDaemon(true);
                drain.start();

                byte[] stderr = new byte[0];
                int exitCode;
                boolean timedOut = false;
                try {
                    if (!process.waitFor(timeout, TimeUnit.SECONDS)) {
                        timedOut = true;
                        process.destroyForcibly();
                        process.waitFor(2, TimeUnit.SECONDS);
                    }
                    drain.join(2000);
                    exitCode = process.exitValue();
                } catch (InterruptedException e) {
                    process.destroyForcibly();
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Command interrupted", e);
                }
                byte[] stdout = stdoutBuffer.toByteArray();

                int maxChars = BridgeConfig.CONFIG.cmdMaxOutputChars.get();
                String out = truncate(new String(stdout, StandardCharsets.UTF_8), maxChars);
                String err = truncate(new String(stderr, StandardCharsets.UTF_8), maxChars);

                Map<String, Object> result = new LinkedHashMap<>();
                result.put("command", command);
                result.put("shell", shell.label());
                result.put("os", System.getProperty("os.name", ""));
                result.put("cwd", cwd.toString());
                result.put("exitCode", exitCode);
                result.put("timedOut", timedOut);
                result.put("stdout", out);
                result.put("stderr", err);
                return Json.write(result);
            }
        };
    }

    private static Shell resolveShell() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            return new Shell("cmd.exe", "/c", "cmd.exe");
        }
        if (os.contains("mac")) {
            Path zsh = Path.of("/bin/zsh");
            if (Files.isExecutable(zsh)) {
                return new Shell("/bin/zsh", "-c", "/bin/zsh");
            }
        }
        Path bash = Path.of("/bin/bash");
        if (Files.isExecutable(bash)) {
            return new Shell("/bin/bash", "-c", "/bin/bash");
        }
        return new Shell("/bin/sh", "-c", "/bin/sh");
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
                        throw new IllegalArgumentException("Command is blocked by terminal policy: " + blocked.trim());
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
            throw new IllegalArgumentException("Terminal whitelist mode has no allowed commands configured.");
        }
        boolean permitted = segments.stream().anyMatch(segment -> allowed.stream().anyMatch(segment::startsWith));
        if (!permitted) {
            throw new IllegalArgumentException("Command is not in the terminal whitelist.");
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
