package com.qiujunawa.mcbridge.agent.tool;

import com.qiujunawa.mcbridge.agent.AgentTool;
import com.qiujunawa.mcbridge.agent.AgentToolRegistry;
import com.qiujunawa.mcbridge.agent.policy.AccessMode;
import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.qiujunawa.mcbridge.http.Json;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Real host file-system tools for the in-game agent. */
public final class FileSystemTools {

    private FileSystemTools() {
    }

    public static void register(AgentToolRegistry registry) {
        registry.register(listFiles());
        registry.register(readFile());
        registry.register(writeFile());
        registry.register(appendFile());
        registry.register(editFile());
        registry.register(createDir());
        registry.register(movePath());
        registry.register(deletePath());
        registry.register(searchFiles());
    }

    private static Path workspaceRoot() throws IOException {
        Path root = Path.of(BridgeConfig.CONFIG.workspaceRoot.get().trim());
        if (!root.isAbsolute()) {
            root = Minecraft.getInstance().gameDirectory.toPath().resolve(root).normalize();
        }
        Files.createDirectories(root);
        return root;
    }

    private static Path resolve(String raw, boolean write) throws IOException {
        String path = raw == null ? "" : raw.trim().replace('\\', '/');
        if (path.isEmpty()) {
            throw new IllegalArgumentException("path is required");
        }
        Path root = workspaceRoot();
        AccessMode mode = BridgeConfig.CONFIG.fsMode.get();

        if (path.startsWith("abs:")) {
            Path absolute = Path.of(path.substring(4)).normalize();
            if (mode == AccessMode.ABSOLUTE) {
                return absolute;
            }
            if (write) {
                throw new IllegalArgumentException("Absolute host write requires ABSOLUTE fs mode.");
            }
            if (!absolute.startsWith(root)) {
                throw new IllegalArgumentException("Outside workspace read is not allowed in current fs mode.");
            }
            return absolute;
        }

        if (path.startsWith("/")) {
            path = path.substring(1);
        }
        Path resolved = root.resolve(path).normalize();
        boolean inside = resolved.startsWith(root);
        if (!inside) {
            throw new IllegalArgumentException("Path escapes the agent workspace.");
        }
        if (write && mode == AccessMode.READ_OUTSIDE) {
            // Inside paths are writable; this branch only remains for future sub-root checks.
        }
        return resolved;
    }

    private static AgentTool listFiles() {
        return new AgentTool() {
            @Override
            public String name() {
                return "list_files";
            }

            @Override
            public String description() {
                return "List one level of files and directories in the agent workspace.";
            }

            @Override
            public Map<String, Object> properties() {
                return Map.of("path", Map.of("type", "string", "description", "Workspace-relative path; defaults to the workspace root."));
            }

            @Override
            public String execute(Map<String, Object> args) throws Exception {
                Path dir = resolve(Json.asString(args.get("path"), "."), false);
                if (!Files.isDirectory(dir)) {
                    throw new IllegalArgumentException("Not a directory: " + dir);
                }
                List<Map<String, Object>> entries = new ArrayList<>();
                try (Stream<Path> stream = Files.list(dir)) {
                    stream.forEach(path -> {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("name", path.getFileName().toString());
                        item.put("type", Files.isDirectory(path) ? "directory" : "file");
                        item.put("size", Files.isRegularFile(path) ? safeSize(path) : 0);
                        entries.add(item);
                    });
                }
                return Json.write(Map.of("entries", entries));
            }
        };
    }

    private static AgentTool readFile() {
        return new AgentTool() {
            @Override
            public String name() {
                return "read_file";
            }

            @Override
            public String description() {
                return "Read a UTF-8 text file from the workspace. Optional line offset and limit.";
            }

            @Override
            public Map<String, Object> properties() {
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("path", Map.of("type", "string", "description", "File path."));
                props.put("offset", Map.of("type", "integer", "description", "1-based starting line; default 1."));
                props.put("limit", Map.of("type", "integer", "description", "Maximum lines; default 200."));
                return props;
            }

            @Override
            public List<String> required() {
                return List.of("path");
            }

            @Override
            public String execute(Map<String, Object> args) throws Exception {
                Path file = resolve(Json.asString(args.get("path"), ""), false);
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                int offset = Math.max(1, Json.asInt(args.get("offset"), 1));
                int limit = Math.max(1, Json.asInt(args.get("limit"), 200));
                int from = Math.min(offset - 1, lines.size());
                int to = Math.min(lines.size(), from + limit);
                String body = String.join("\n", lines.subList(from, to));
                int maxChars = BridgeConfig.CONFIG.cmdMaxOutputChars.get();
                return Json.write(Map.of(
                        "path", file.toString(),
                        "lines", body,
                        "totalLines", lines.size(),
                        "truncated", body.length() > maxChars
                ));
            }
        };
    }

    private static AgentTool writeFile() {
        return new AgentTool() {
            @Override
            public String name() {
                return "write_file";
            }

            @Override
            public String description() {
                return "Create or overwrite a UTF-8 text file in the workspace.";
            }

            @Override
            public Map<String, Object> properties() {
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("path", Map.of("type", "string", "description", "File path."));
                props.put("content", Map.of("type", "string", "description", "Full file content."));
                return props;
            }

            @Override
            public List<String> required() {
                return List.of("path", "content");
            }

            @Override
            public String execute(Map<String, Object> args) throws Exception {
                Path file = resolve(Json.asString(args.get("path"), ""), true);
                ensureParent(file);
                Files.writeString(file, Json.asString(args.get("content"), ""), StandardCharsets.UTF_8);
                return Json.write(Map.of("written", true, "path", file.toString()));
            }
        };
    }

    private static AgentTool appendFile() {
        return new AgentTool() {
            @Override
            public String name() {
                return "append_file";
            }

            @Override
            public String description() {
                return "Append UTF-8 text to an existing file.";
            }

            @Override
            public Map<String, Object> properties() {
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("path", Map.of("type", "string", "description", "File path."));
                props.put("content", Map.of("type", "string", "description", "Text to append."));
                return props;
            }

            @Override
            public List<String> required() {
                return List.of("path", "content");
            }

            @Override
            public String execute(Map<String, Object> args) throws Exception {
                Path file = resolve(Json.asString(args.get("path"), ""), true);
                ensureParent(file);
                Files.writeString(file, Json.asString(args.get("content"), ""), StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
                return Json.write(Map.of("appended", true, "path", file.toString()));
            }
        };
    }

    private static AgentTool editFile() {
        return new AgentTool() {
            @Override
            public String name() {
                return "edit_file";
            }

            @Override
            public String description() {
                return "Replace the first exact literal occurrence in a text file.";
            }

            @Override
            public Map<String, Object> properties() {
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("path", Map.of("type", "string", "description", "File path."));
                props.put("old", Map.of("type", "string", "description", "Exact text to replace."));
                props.put("new", Map.of("type", "string", "description", "Replacement text."));
                return props;
            }

            @Override
            public List<String> required() {
                return List.of("path", "old", "new");
            }

            @Override
            public String execute(Map<String, Object> args) throws Exception {
                Path file = resolve(Json.asString(args.get("path"), ""), true);
                String oldText = Json.asString(args.get("old"), "");
                String newText = Json.asString(args.get("new"), "");
                String body = Files.readString(file, StandardCharsets.UTF_8);
                if (!body.contains(oldText)) {
                    throw new IllegalArgumentException("Old text was not found.");
                }
                body = body.replaceFirst(java.util.regex.Pattern.quote(oldText), java.util.regex.Matcher.quoteReplacement(newText));
                Files.writeString(file, body, StandardCharsets.UTF_8);
                return Json.write(Map.of("edited", true, "path", file.toString()));
            }
        };
    }

    private static AgentTool createDir() {
        return new AgentTool() {
            @Override
            public String name() {
                return "create_dir";
            }

            @Override
            public String description() {
                return "Create a directory and missing parents.";
            }

            @Override
            public Map<String, Object> properties() {
                return Map.of("path", Map.of("type", "string", "description", "Directory path."));
            }

            @Override
            public List<String> required() {
                return List.of("path");
            }

            @Override
            public String execute(Map<String, Object> args) throws Exception {
                Path dir = resolve(Json.asString(args.get("path"), ""), true);
                Files.createDirectories(dir);
                return Json.write(Map.of("created", true, "path", dir.toString()));
            }
        };
    }

    private static AgentTool movePath() {
        return new AgentTool() {
            @Override
            public String name() {
                return "move_path";
            }

            @Override
            public String description() {
                return "Move or rename a file/directory within allowed paths.";
            }

            @Override
            public Map<String, Object> properties() {
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("from", Map.of("type", "string", "description", "Source path."));
                props.put("to", Map.of("type", "string", "description", "Target path."));
                return props;
            }

            @Override
            public List<String> required() {
                return List.of("from", "to");
            }

            @Override
            public String execute(Map<String, Object> args) throws Exception {
                Path source = resolve(Json.asString(args.get("from"), ""), true);
                Path target = resolve(Json.asString(args.get("to"), ""), true);
                ensureParent(target);
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
                return Json.write(Map.of("moved", true, "from", source.toString(), "to", target.toString()));
            }
        };
    }

    private static AgentTool deletePath() {
        return new AgentTool() {
            @Override
            public String name() {
                return "delete_path";
            }

            @Override
            public String description() {
                return "Delete a file or directory. Directories are removed recursively.";
            }

            @Override
            public Map<String, Object> properties() {
                return Map.of("path", Map.of("type", "string", "description", "Path to delete."));
            }

            @Override
            public List<String> required() {
                return List.of("path");
            }

            @Override
            public String execute(Map<String, Object> args) throws Exception {
                Path target = resolve(Json.asString(args.get("path"), ""), true);
                if (!Files.exists(target)) {
                    throw new IllegalArgumentException("Path does not exist.");
                }
                try (Stream<Path> walk = Files.walk(target)) {
                    walk.sorted((a, b) -> b.getNameCount() - a.getNameCount())
                            .forEach(path -> {
                                try {
                                    Files.delete(path);
                                } catch (IOException e) {
                                    throw new IllegalStateException("Delete failed: " + e.getMessage(), e);
                                }
                            });
                }
                return Json.write(Map.of("deleted", true, "path", target.toString()));
            }
        };
    }

    private static AgentTool searchFiles() {
        return new AgentTool() {
            @Override
            public String name() {
                return "search_files";
            }

            @Override
            public String description() {
                return "Search workspace files by name substring and optional content substring.";
            }

            @Override
            public Map<String, Object> properties() {
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("name", Map.of("type", "string", "description", "File name substring; optional."));
                props.put("content", Map.of("type", "string", "description", "Case-sensitive content substring; optional."));
                props.put("limit", Map.of("type", "integer", "description", "Maximum results; default 50."));
                return props;
            }

            @Override
            public String execute(Map<String, Object> args) throws Exception {
                Path root = workspaceRoot();
                String name = Json.asString(args.get("name"), "").toLowerCase();
                String content = Json.asString(args.get("content"), "");
                int limit = Math.max(1, Json.asInt(args.get("limit"), 50));
                List<Map<String, Object>> results = new ArrayList<>();
                try (Stream<Path> walk = Files.walk(root)) {
                    walk.filter(Files::isRegularFile).forEach(path -> {
                        if (results.size() >= limit) return;
                        if (!name.isEmpty() && !path.getFileName().toString().toLowerCase().contains(name)) return;
                        if (content.isEmpty()) {
                            results.add(Map.of("path", root.relativize(path).toString()));
                            return;
                        }
                        try {
                            List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
                            for (String line : lines) {
                                if (line.contains(content)) {
                                    results.add(Map.of("path", root.relativize(path).toString(), "line", line));
                                    break;
                                }
                            }
                        } catch (IOException ignored) {
                            // Unreadable binary/locked files are skipped.
                        }
                    });
                }
                return Json.write(Map.of("results", results, "limit", limit));
            }
        };
    }

    private static long safeSize(Path path) {
        try {
            return Files.size(path);
        } catch (IOException e) {
            return 0;
        }
    }

    private static void ensureParent(Path path) throws IOException {
        Path parent = path.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
    }
}
