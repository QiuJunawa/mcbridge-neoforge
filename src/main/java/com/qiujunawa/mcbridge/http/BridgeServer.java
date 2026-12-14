package com.qiujunawa.mcbridge.http;

import com.qiujunawa.mcbridge.McBridge;
import com.qiujunawa.mcbridge.agent.AgentRuntime;
import com.qiujunawa.mcbridge.chat.ChatHistory;
import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import com.qiujunawa.mcbridge.http.BridgePluginRegistry.Principal;

/**
 * Embedded local HTTP bridge.
 *
 * <p>This class exposes the game to an external plugin or AI client over loopback or LAN.
 * There is no bundled web page, embedded browser or in-game overlay; callers use JSON endpoints.</p>
 */
public final class BridgeServer {

    private static final AtomicReference<BridgeApi> API = new AtomicReference<>(new NoopBridge());
    private static volatile HttpServer server;

    private BridgeServer() {
    }

    public static void setApi(BridgeApi api) {
        if (api != null) {
            API.set(api);
        }
    }

    public static BridgeApi activeApi() {
        return API.get();
    }

    public static synchronized void start() {
        if (server != null || !BridgeConfig.CONFIG.enabled.get()) {
            return;
        }
        BridgeConfig.BindMode mode = BridgeConfig.CONFIG.bindMode.get();
        int port = BridgeConfig.CONFIG.port.get();
        try {
            server = HttpServer.create(new InetSocketAddress(mode.host(), port), 0);
            server.setExecutor(Executors.newFixedThreadPool(4));
            server.createContext("/", BridgeServer::handle);
            server.start();
            Runtime.getRuntime().addShutdownHook(new Thread(BridgeServer::stop));
        } catch (IOException e) {
            throw new IllegalStateException("MC Bridge failed to bind " + mode.host() + ":" + port, e);
        }
    }

    public static synchronized void stop() {
        BridgeWebSocket.shutdown();
        if (server != null) {
            server.stop(0);
            server = null;
        }
        BridgePairing.clearAll();
    }

    public static synchronized void restart() {
        stop();
        start();
    }

    private static void handle(HttpExchange exchange) throws IOException {
        try {
            applyCors(exchange);
            String method = exchange.getRequestMethod();
            if ("OPTIONS".equals(method)) {
                sendEmpty(exchange, 204);
                return;
            }
            String path = exchange.getRequestURI().getPath();
            if ("/auth/start".equals(path) || "/auth/verify".equals(path)) {
                handlePairing(exchange, path);
                return;
            }

            Principal principal = authenticate(exchange);
            if (principal == null) {
                sendError(exchange, 401, "Unauthorized: missing or invalid bearer token.");
                return;
            }

            BridgeApi api = API.get();
            switch (path) {
                case "/health" -> sendJson(exchange, 200, Map.of("ok", true, "status", "up"));
                case "/info" -> sendJson(exchange, 200, info(api, principal));
                case "/bridge/connection" -> handleConnection(exchange, api, principal);
                case "/state" -> sendJson(exchange, 200, api.state());
                case "/ui/state" -> sendJson(exchange, 200, api.overlayState());
                case "/players" -> sendJson(exchange, 200, Map.of("players", api.players()));
                case "/screenshot" -> handleScreenshot(exchange, api);
                case "/frame" -> handleFrame(exchange, api);
                case "/input/key" -> handleInputAction(exchange, api, principal, "input_key");
                case "/input/type" -> handleInputAction(exchange, api, principal, "input_type");
                case "/input/mouse" -> handleInputAction(exchange, api, principal, "input_mouse");
                case "/input/look" -> handleInputAction(exchange, api, principal, "input_look");
                case "/ws" -> BridgeWebSocket.handleUpgrade(exchange, api);
                case "/remote/config" -> handleRemoteConfig(exchange);
                case "/action" -> handleAction(exchange, api, principal);
                case "/plugins" -> sendJson(exchange, 200, Map.of("plugins", BridgePluginRegistry.summaries()));
                case "/plugins/register" -> handleRegister(exchange);
                case "/chat/messages" -> handleChatMessages(exchange);
                case "/chat/pending" -> handleChatPending(exchange, principal);
                case "/chat/config" -> handleChatConfig(exchange, api, principal);
                case "/chat/reply" -> handleChatReply(exchange, api, principal);
                case "/chat/flush" -> handleChatFlush(exchange, principal);
                case "/chat/clear" -> handleChatClear(exchange, principal);
                case "/agent/status" -> sendJson(exchange, 200, AgentRuntime.get().status());
                case "/agent/run" -> handleAgentRun(exchange);
                case "/agent/environment" -> handleEnvironment(exchange, api);
                case "/agent/tool" -> handleAgentTool(exchange, principal);
                case "/ai/credential" -> handleCredential(exchange);
                case "/auth/pending" -> sendJson(exchange, 200, Map.of("pending", BridgePairing.pendingSummaries()));
                case "/auth/sessions" -> sendJson(exchange, 200, Map.of("sessions", BridgePairing.sessionSummaries()));
                default -> sendError(exchange, 404, "Unknown bridge endpoint: " + path);
            }
        } catch (Exception e) {
            try {
                sendError(exchange, 500, e.getClass().getSimpleName() + ": " + e.getMessage());
            } catch (IOException ignored) {
                // The exchange may already be closed; nothing more to do.
            }
        }
    }

    private static Map<String, Object> info(BridgeApi api, Principal principal) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("side", api.side());
        out.put("available", api.available());
        out.put("version", McBridge.MOD_VERSION);
        out.put("bind_mode", BridgeConfig.CONFIG.bindMode.get().name());
        out.put("port", BridgeConfig.CONFIG.port.get());
        out.put("tools", List.copyOf(BridgeConfig.toolList()));
        out.put("caller", caller(principal));
        return out;
    }

    private static Map<String, Object> caller(Principal principal) {
        return Map.of(
                "id", principal.id(),
                "source", principal.source(),
                "global", principal.global(),
                "trusted", principal.trusted(),
                "capabilities", List.copyOf(principal.capabilities())
        );
    }

    private static Map<String, Object> connectionSnapshot(BridgeApi api, Principal principal) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("enabled", BridgeConfig.CONFIG.enabled.get());
        out.put("bindMode", BridgeConfig.CONFIG.bindMode.get().name());
        out.put("host", BridgeConfig.CONFIG.bindMode.get().host());
        out.put("port", BridgeConfig.CONFIG.port.get());
        out.put("allowCors", BridgeConfig.CONFIG.allowCors.get());
        out.put("tokenConfigured", !BridgeConfig.CONFIG.token.get().isBlank());
        out.put("lanAddresses", lanAddresses());
        out.put("side", api.side());
        out.put("available", api.available());
        out.put("version", McBridge.MOD_VERSION);
        out.put("caller", caller(principal));
        return out;
    }

    private static void handleConnection(HttpExchange exchange, BridgeApi api, Principal principal) throws IOException {
        if ("GET".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 200, connectionSnapshot(api, principal));
            return;
        }
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Use GET or POST for /bridge/connection.");
            return;
        }
        if (!principal.global()) {
            sendError(exchange, 403, "Only the loopback or master token can change bridge binding.");
            return;
        }

        Map<String, Object> body = readJsonBody(exchange);
        applyConnection(body);
        restart();
        sendJson(exchange, 200, connectionSnapshot(api, principal));
    }

    private static void applyConnection(Map<String, Object> body) {
        if (body.containsKey("bindMode")) {
            String raw = Json.asString(body.get("bindMode"), "").trim();
            try {
                BridgeConfig.CONFIG.bindMode.set(BridgeConfig.BindMode.valueOf(raw.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Unknown bind mode: " + raw);
            }
        }
        if (body.containsKey("port")) {
            int port = Json.asInt(body.get("port"), BridgeConfig.CONFIG.port.get());
            if (port < 1 || port > 65535) {
                throw new IllegalArgumentException("Port must be between 1 and 65535.");
            }
            BridgeConfig.CONFIG.port.set(port);
        }
        if (body.containsKey("token")) {
            BridgeConfig.CONFIG.token.set(Json.asString(body.get("token"), "").trim());
        }
        if (body.containsKey("allowCors")) {
            BridgeConfig.CONFIG.allowCors.set(Json.asBool(body.get("allowCors"), BridgeConfig.CONFIG.allowCors.get()));
        }
        BridgeConfig.SPEC.save();
    }

    private static void handleChatMessages(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Use GET for /chat/messages.");
            return;
        }
        long since = Json.asInt(queryParam(exchange, "since"), 0);
        int limit = Json.asInt(queryParam(exchange, "limit"), 200);
        List<Map<String, Object>> messages = ChatHistory.get().recent(since, limit);
        sendJson(exchange, 200, Map.of(
                "ok", true,
                "messages", messages,
                "count", messages.size(),
                "latestId", ChatHistory.get().latestId()
        ));
    }

    private static void handleChatPending(HttpExchange exchange, Principal principal) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Use GET for /chat/pending.");
            return;
        }
        if (!BridgePluginRegistry.allows(principal, "chat")) {
            sendError(exchange, 403, "Plugin identity is not allowed to read pending chat messages.");
            return;
        }
        sendJson(exchange, 200, ChatHistory.get().pendingSnapshot());
    }

    private static void handleChatFlush(HttpExchange exchange, Principal principal) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Use POST for /chat/flush.");
            return;
        }
        if (!BridgePluginRegistry.allows(principal, "chat_reply")) {
            sendError(exchange, 403, "Plugin identity is not allowed to flush buffered chat messages.");
            return;
        }
        Map<String, Object> body = readJsonBody(exchange);
        String reason = Json.asString(body.get("reason"), "panel");
        sendJson(exchange, 200, ChatHistory.get().flushPending(reason));
    }

    private static void handleChatConfig(HttpExchange exchange, BridgeApi api, Principal principal) throws IOException {
        if ("GET".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 200, ChatHistory.get().snapshot());
            return;
        }
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Use GET or POST for /chat/config.");
            return;
        }
        if (!principal.global()) {
            sendError(exchange, 403, "Only the loopback or master token can change chat behavior.");
            return;
        }

        Map<String, Object> body = readJsonBody(exchange);
        applyChatConfig(body);
        BridgeConfig.SPEC.save();
        sendJson(exchange, 200, ChatHistory.get().snapshot());
    }

    private static void applyChatConfig(Map<String, Object> body) {
        if (body.containsKey("chatEnabled")) {
            BridgeConfig.CONFIG.chatEnabled.set(Json.asBool(body.get("chatEnabled"), BridgeConfig.CONFIG.chatEnabled.get()));
        }
        if (body.containsKey("watchOtherPlayers")) {
            BridgeConfig.CONFIG.watchOtherPlayers.set(Json.asBool(body.get("watchOtherPlayers"), BridgeConfig.CONFIG.watchOtherPlayers.get()));
        }
        if (body.containsKey("ignoreSelf")) {
            BridgeConfig.CONFIG.ignoreSelf.set(Json.asBool(body.get("ignoreSelf"), BridgeConfig.CONFIG.ignoreSelf.get()));
        }
        if (body.containsKey("includeSystemMessages")) {
            BridgeConfig.CONFIG.includeSystemMessages.set(Json.asBool(body.get("includeSystemMessages"), BridgeConfig.CONFIG.includeSystemMessages.get()));
        }
        if (body.containsKey("captureActionbar")) {
            BridgeConfig.CONFIG.captureActionbar.set(Json.asBool(body.get("captureActionbar"), BridgeConfig.CONFIG.captureActionbar.get()));
        }
        if (body.containsKey("captureTitles")) {
            BridgeConfig.CONFIG.captureTitles.set(Json.asBool(body.get("captureTitles"), BridgeConfig.CONFIG.captureTitles.get()));
        }
        if (body.containsKey("captureToasts")) {
            BridgeConfig.CONFIG.captureToasts.set(Json.asBool(body.get("captureToasts"), BridgeConfig.CONFIG.captureToasts.get()));
        }
        if (body.containsKey("captureLocalChat")) {
            BridgeConfig.CONFIG.captureLocalChat.set(Json.asBool(body.get("captureLocalChat"), BridgeConfig.CONFIG.captureLocalChat.get()));
        }
        if (body.containsKey("replyPrefix")) {
            BridgeConfig.CONFIG.replyPrefix.set(cleanReplyPrefix(Json.asString(body.get("replyPrefix"), BridgeConfig.CONFIG.replyPrefix.get())));
        }
        if (body.containsKey("replyStyle")) {
            String raw = Json.asString(body.get("replyStyle"), BridgeConfig.CONFIG.replyStyle.get().name()).trim();
            try {
                BridgeConfig.CONFIG.replyStyle.set(BridgeConfig.ReplyStyle.valueOf(raw.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Unknown reply style: " + raw);
            }
        }
        if (body.containsKey("filterMode")) {
            String raw = Json.asString(body.get("filterMode"), BridgeConfig.CONFIG.filterMode.get().name()).trim();
            try {
                BridgeConfig.CONFIG.filterMode.set(BridgeConfig.PlayerFilterMode.valueOf(raw.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Unknown chat filter mode: " + raw);
            }
        }
        if (body.get("filteredPlayers") instanceof List<?> players) {
            List<String> normalized = new ArrayList<>();
            for (Object item : players) {
                String name = Json.asString(item, "").trim();
                if (!name.isEmpty() && !normalized.contains(name)) {
                    normalized.add(name);
                }
            }
            BridgeConfig.CONFIG.filteredPlayers.set(normalized);
        }
        if (body.containsKey("maxHistory")) {
            int maxHistory = Json.asInt(body.get("maxHistory"), BridgeConfig.CONFIG.maxHistory.get());
            if (maxHistory < 10 || maxHistory > 2000) {
                throw new IllegalArgumentException("maxHistory must be between 10 and 2000.");
            }
            BridgeConfig.CONFIG.maxHistory.set(maxHistory);
        }
        if (body.containsKey("chatBatchMode")) {
            String raw = Json.asString(body.get("chatBatchMode"), BridgeConfig.CONFIG.chatBatchMode.get().name()).trim();
            try {
                BridgeConfig.CONFIG.chatBatchMode.set(BridgeConfig.ChatBatchMode.valueOf(raw.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Unknown chat batch mode: " + raw);
            }
        }
        if (body.containsKey("chatBatchThreshold")) {
            int threshold = Json.asInt(body.get("chatBatchThreshold"), BridgeConfig.CONFIG.chatBatchThreshold.get());
            if (threshold < 1 || threshold > 20) {
                throw new IllegalArgumentException("chatBatchThreshold must be between 1 and 20.");
            }
            BridgeConfig.CONFIG.chatBatchThreshold.set(threshold);
        }
        if (body.containsKey("chatBatchIncludeSystem")) {
            BridgeConfig.CONFIG.chatBatchIncludeSystem.set(Json.asBool(body.get("chatBatchIncludeSystem"), BridgeConfig.CONFIG.chatBatchIncludeSystem.get()));
        }
        if (body.containsKey("chatBatchPendingLimit")) {
            int pendingLimit = Json.asInt(body.get("chatBatchPendingLimit"), BridgeConfig.CONFIG.chatBatchPendingLimit.get());
            if (pendingLimit < 10 || pendingLimit > 500) {
                throw new IllegalArgumentException("chatBatchPendingLimit must be between 10 and 500.");
            }
            BridgeConfig.CONFIG.chatBatchPendingLimit.set(pendingLimit);
        }
    }

    private static void handleChatReply(HttpExchange exchange, BridgeApi api, Principal principal) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Use POST for /chat/reply.");
            return;
        }
        if (!BridgePluginRegistry.allows(principal, "chat_reply")) {
            sendError(exchange, 403, "Plugin identity is not allowed to send AI replies.");
            return;
        }

        Map<String, Object> body = readJsonBody(exchange);
        String message = Json.asString(body.get("message"), "").trim();
        if (message.isEmpty()) {
            sendError(exchange, 400, "chat reply requires non-empty message.");
            return;
        }
        String target = Json.asString(body.get("target"), "").trim();
        String prefix = cleanReplyPrefix(Json.asString(body.get("prefix"), BridgeConfig.CONFIG.replyPrefix.get()));
        BridgeConfig.ReplyStyle style = BridgeConfig.CONFIG.replyStyle.get();
        if (body.containsKey("style")) {
            String raw = Json.asString(body.get("style"), style.name()).trim();
            try {
                style = BridgeConfig.ReplyStyle.valueOf(raw.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Unknown reply style: " + raw);
            }
        }

        String formatted = switch (style) {
            case PREFIX -> prefix + " " + message;
            case PREFIX_AND_TARGET -> target.isEmpty()
                    ? prefix + " " + message
                    : prefix + " " + target + ": " + message;
        };

        String action = "client".equals(api.side()) ? "chat" : "say";
        try {
            Object result = api.action(action, Map.of(
                    "message", formatted,
                    "target", target
            ));
            sendJson(exchange, 200, Map.of(
                    "ok", true,
                    "side", api.side(),
                    "action", action,
                    "prefix", prefix,
                    "target", target,
                    "message", formatted,
                    "result", result
            ));
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, e.getMessage());
        } catch (Exception e) {
            sendError(exchange, 500, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private static void handleChatClear(HttpExchange exchange, Principal principal) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Use POST for /chat/clear.");
            return;
        }
        if (!principal.global()) {
            sendError(exchange, 403, "Only the loopback or master token can clear chat history.");
            return;
        }
        ChatHistory.get().clear();
        sendJson(exchange, 200, Map.of("ok", true, "cleared", true));
    }

    private static String cleanReplyPrefix(String prefix) {
        String normalized = prefix == null ? "" : prefix.trim().replace('\r', ' ').replace('\n', ' ');
        if (normalized.length() > 32) {
            normalized = normalized.substring(0, 32);
        }
        return normalized;
    }

    private static List<String> lanAddresses() {
        List<InetAddress> addresses = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> nics = NetworkInterface.getNetworkInterfaces();
            while (nics.hasMoreElements()) {
                NetworkInterface nic = nics.nextElement();
                if (!nic.isUp() || nic.isLoopback()) {
                    continue;
                }
                Enumeration<InetAddress> inet = nic.getInetAddresses();
                while (inet.hasMoreElements()) {
                    InetAddress address = inet.nextElement();
                    if (!address.isLoopbackAddress()) {
                        addresses.add(address);
                    }
                }
            }
        } catch (IOException ignored) {
            // Return the addresses that were visible before the enumeration failed.
        }
        addresses.sort((a, b) -> {
            boolean aV4 = a instanceof java.net.Inet4Address;
            boolean bV4 = b instanceof java.net.Inet4Address;
            if (aV4 != bV4) {
                return aV4 ? -1 : 1;
            }
            return a.getHostAddress().compareTo(b.getHostAddress());
        });
        List<String> out = new ArrayList<>();
        for (InetAddress address : addresses) {
            out.add(address.getHostAddress());
        }
        return Collections.unmodifiableList(out);
    }

    private static void handleScreenshot(HttpExchange exchange, BridgeApi api) throws IOException {
        Optional<byte[]> screenshot = api.screenshot();
        if (screenshot.isEmpty()) {
            sendError(exchange, 501, "Screenshot is not available on this side.");
            return;
        }
        exchange.getResponseHeaders().set("Content-Type", "image/png");
        sendBytes(exchange, 200, screenshot.get());
    }

    private static void handleFrame(HttpExchange exchange, BridgeApi api) throws IOException {
        Map<String, Object> args = new LinkedHashMap<>();
        try {
            String scale = queryParam(exchange, "scale");
            String quality = queryParam(exchange, "quality");
            String format = queryParam(exchange, "format");
            if (scale != null) {
                args.put("scale", Double.parseDouble(scale));
            }
            if (quality != null) {
                args.put("quality", Double.parseDouble(quality));
            }
            if (format != null) {
                args.put("format", format);
            }
        } catch (NumberFormatException e) {
            sendError(exchange, 400, "Invalid frame numeric parameter: " + e.getMessage());
            return;
        }
        Optional<byte[]> frame = api.frame(args);
        if (frame.isEmpty()) {
            sendError(exchange, 501, "Frame capture is not available on this side.");
            return;
        }
        String format = String.valueOf(args.getOrDefault("format", "jpeg")).toLowerCase(Locale.ROOT);
        String contentType = "png".equals(format) ? "image/png" : "image/jpeg";
        exchange.getResponseHeaders().set("Content-Type", contentType);
        sendBytes(exchange, 200, frame.get());
    }

    private static void handleInputAction(HttpExchange exchange, BridgeApi api, Principal principal, String action) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Use POST for input injection.");
            return;
        }
        Map<String, Object> body;
        try {
            body = readJsonBody(exchange);
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, e.getMessage());
            return;
        }
        if (!BridgePluginRegistry.allows(principal, action)) {
            sendError(exchange, 403, "Plugin identity is not allowed to call action: " + action);
            return;
        }
        try {
            Object result = api.action(action, body);
            sendJson(exchange, 200, Map.of("ok", true, "action", action, "result", result));
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, e.getMessage());
        } catch (Exception e) {
            sendError(exchange, 500, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private static void handleRemoteConfig(HttpExchange exchange) throws IOException {
        if ("GET".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 200, remoteConfigSnapshot());
            return;
        }
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Use GET or POST for /remote/config.");
            return;
        }
        Map<String, Object> body;
        try {
            body = readJsonBody(exchange);
            applyRemoteConfig(body);
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, e.getMessage());
            return;
        }
        sendJson(exchange, 200, remoteConfigSnapshot());
    }

    private static void applyRemoteConfig(Map<String, Object> body) {
        if (body.containsKey("remoteInputEnabled")) {
            BridgeConfig.CONFIG.remoteInputEnabled.set(Json.asBool(body.get("remoteInputEnabled"), BridgeConfig.CONFIG.remoteInputEnabled.get()));
        }
        if (body.containsKey("framePollIntervalMs")) {
            int interval = Json.asInt(body.get("framePollIntervalMs"), BridgeConfig.CONFIG.framePollIntervalMs.get());
            if (interval < 100 || interval > 5000) {
                throw new IllegalArgumentException("framePollIntervalMs must be between 100 and 5000.");
            }
            BridgeConfig.CONFIG.framePollIntervalMs.set(interval);
        }
        if (body.containsKey("frameScale")) {
            double scale = Json.asDouble(body.get("frameScale"), BridgeConfig.CONFIG.frameScale.get());
            if (scale < 0.25 || scale > 1.0) {
                throw new IllegalArgumentException("frameScale must be between 0.25 and 1.0.");
            }
            BridgeConfig.CONFIG.frameScale.set(scale);
        }
        if (body.containsKey("frameJpegQuality")) {
            double quality = Json.asDouble(body.get("frameJpegQuality"), BridgeConfig.CONFIG.frameJpegQuality.get());
            if (quality < 0.3 || quality > 0.95) {
                throw new IllegalArgumentException("frameJpegQuality must be between 0.3 and 0.95.");
            }
            BridgeConfig.CONFIG.frameJpegQuality.set(quality);
        }
    }

    private static Map<String, Object> remoteConfigSnapshot() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("remoteInputEnabled", BridgeConfig.CONFIG.remoteInputEnabled.get());
        out.put("framePollIntervalMs", BridgeConfig.CONFIG.framePollIntervalMs.get());
        out.put("frameScale", BridgeConfig.CONFIG.frameScale.get());
        out.put("frameJpegQuality", BridgeConfig.CONFIG.frameJpegQuality.get());
        return out;
    }

    private static void handleAction(HttpExchange exchange, BridgeApi api, Principal principal) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Use POST for /action.");
            return;
        }
        int maxBody = BridgeConfig.CONFIG.maxBodyKb.get() * 1024;
        byte[] body = exchange.getRequestBody().readNBytes(maxBody + 1);
        if (body.length > maxBody) {
            sendError(exchange, 413, "Request body exceeds configured max_body_kb.");
            return;
        }

        Map<String, Object> request;
        try {
            request = Json.asObject(Json.parse(new String(body, StandardCharsets.UTF_8)));
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, "Invalid JSON: " + e.getMessage());
            return;
        }

        String action = Json.asString(request.get("action"), "");
        Object argsValue = request.getOrDefault("args", Map.of());
        Map<String, Object> args = argsValue instanceof Map<?, ?> map
                ? (Map<String, Object>) map
                : Map.of();

        if (!BridgePluginRegistry.allows(principal, action)) {
            sendError(exchange, 403, "Plugin identity is not allowed to call action: " + action);
            return;
        }

        try {
            Object result = api.action(action, args);
            sendJson(exchange, 200, Map.of("ok", true, "action", action, "result", result));
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, e.getMessage());
        } catch (Exception e) {
            sendError(exchange, 500, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private static void handleRegister(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Use POST for /plugins/register.");
            return;
        }
        int maxBody = BridgeConfig.CONFIG.maxBodyKb.get() * 1024;
        byte[] body = exchange.getRequestBody().readNBytes(maxBody + 1);
        if (body.length > maxBody) {
            sendError(exchange, 413, "Request body exceeds configured max_body_kb.");
            return;
        }

        Map<String, Object> request;
        try {
            request = Json.asObject(Json.parse(new String(body, StandardCharsets.UTF_8)));
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, "Invalid JSON: " + e.getMessage());
            return;
        }

        try {
            Principal principal = BridgePluginRegistry.register(request);
            sendJson(exchange, 200, Map.of(
                    "ok", true,
                    "registered", true,
                    "id", principal.id(),
                    "source", principal.source(),
                    "trusted", principal.trusted(),
                    "capabilities", List.copyOf(principal.capabilities())
            ));
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, e.getMessage());
        }
    }

    private static void handlePairing(HttpExchange exchange, String path) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Use POST for " + path + ".");
            return;
        }
        Map<String, Object> request;
        try {
            request = readJsonBody(exchange);
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, e.getMessage());
            return;
        }
        try {
            if ("/auth/start".equals(path)) {
                sendJson(exchange, 200, BridgePairing.start(request));
                return;
            }
            sendJson(exchange, 200, BridgePairing.verify(request));
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, e.getMessage());
        }
    }

    private static Map<String, Object> readJsonBody(HttpExchange exchange) throws IOException {
        int maxBody = BridgeConfig.CONFIG.maxBodyKb.get() * 1024;
        byte[] body = exchange.getRequestBody().readNBytes(maxBody + 1);
        if (body.length > maxBody) {
            throw new IllegalArgumentException("Request body exceeds configured max_body_kb.");
        }
        return Json.asObject(Json.parse(new String(body, StandardCharsets.UTF_8)));
    }

    private static void handleCredential(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Use POST for /ai/credential.");
            return;
        }
        int maxBody = BridgeConfig.CONFIG.maxBodyKb.get() * 1024;
        byte[] body = exchange.getRequestBody().readNBytes(maxBody + 1);
        if (body.length > maxBody) {
            sendError(exchange, 413, "Request body exceeds configured max_body_kb.");
            return;
        }
        Map<String, Object> request;
        try {
            request = Json.asObject(Json.parse(new String(body, StandardCharsets.UTF_8)));
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, "Invalid JSON: " + e.getMessage());
            return;
        }
        AgentRuntime.get().credentials().push(request);
        sendJson(exchange, 200, Map.of("ok", true, "stored", true));
    }

    private static void handleAgentRun(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Use POST for /agent/run.");
            return;
        }
        int maxBody = BridgeConfig.CONFIG.maxBodyKb.get() * 1024;
        byte[] body = exchange.getRequestBody().readNBytes(maxBody + 1);
        if (body.length > maxBody) {
            sendError(exchange, 413, "Request body exceeds configured max_body_kb.");
            return;
        }

        Map<String, Object> request;
        try {
            request = Json.asObject(Json.parse(new String(body, StandardCharsets.UTF_8)));
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, "Invalid JSON: " + e.getMessage());
            return;
        }

        String message = Json.asString(request.get("message"), "").trim();
        boolean started = AgentRuntime.get().submit(message);
        if (!started) {
            sendError(exchange, 409, "Agent is already running or the message is blank.");
            return;
        }
        sendJson(exchange, 200, Map.of("ok", true, "started", true));
    }

    private static void handleEnvironment(HttpExchange exchange, BridgeApi api) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Use GET for /agent/environment.");
            return;
        }
        String layout = queryParam(exchange, "layout");
        sendJson(exchange, 200, HostEnvironment.snapshot(api, layout));
    }

    private static void handleAgentTool(HttpExchange exchange, Principal principal) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Use POST for /agent/tool.");
            return;
        }
        int maxBody = BridgeConfig.CONFIG.maxBodyKb.get() * 1024;
        byte[] body = exchange.getRequestBody().readNBytes(maxBody + 1);
        if (body.length > maxBody) {
            sendError(exchange, 413, "Request body exceeds configured max_body_kb.");
            return;
        }

        Map<String, Object> request;
        try {
            request = Json.asObject(Json.parse(new String(body, StandardCharsets.UTF_8)));
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, "Invalid JSON: " + e.getMessage());
            return;
        }

        String tool = Json.asString(request.get("tool"), "");
        Object argsValue = request.getOrDefault("args", Map.of());
        Map<String, Object> args = argsValue instanceof Map<?, ?> map
                ? (Map<String, Object>) map
                : Map.of();

        if (!BridgePluginRegistry.isKnownHostTool(tool)) {
            sendError(exchange, 404, "Unknown host tool: " + tool);
            return;
        }
        if (!BridgePluginRegistry.allowsHostTool(principal, tool)) {
            sendError(exchange, 403, "Plugin identity is not allowed to call host tool: " + tool);
            return;
        }

        try {
            String result = AgentRuntime.get().tools().execute(tool, Json.write(args));
            sendJson(exchange, 200, Map.of("ok", true, "tool", tool, "result", result));
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, e.getMessage());
        } catch (Exception e) {
            sendError(exchange, 500, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private static String queryParam(HttpExchange exchange, String name) {
        String query = exchange.getRequestURI().getQuery();
        if (query == null || query.isBlank()) {
            return null;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && name.equals(pair.substring(0, eq))) {
                return pair.substring(eq + 1);
            }
        }
        return null;
    }

    private static Principal authenticate(HttpExchange exchange) {
        boolean loopback = exchange.getRemoteAddress().getAddress().isLoopbackAddress();
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        String presented = auth != null && auth.startsWith("Bearer ")
                ? auth.substring("Bearer ".length())
                : null;
        Principal principal = BridgePluginRegistry.authenticate(presented, loopback);
        if (principal == null) {
            principal = BridgePairing.authenticate(presented);
        }
        return principal;
    }

    private static void applyCors(HttpExchange exchange) {
        if (!BridgeConfig.CONFIG.allowCors.get()) {
            return;
        }
        var headers = exchange.getResponseHeaders();
        headers.add("Access-Control-Allow-Origin", "*");
        headers.add("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        headers.add("Access-Control-Allow-Headers", "Authorization, Content-Type");
    }

    private static void sendJson(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = Json.write(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        sendBytes(exchange, status, bytes);
    }

    static void sendError(HttpExchange exchange, int status, String message) throws IOException {
        sendJson(exchange, status, Map.of("ok", false, "error", message == null ? "" : message));
    }

    private static void sendEmpty(HttpExchange exchange, int status) throws IOException {
        sendBytes(exchange, status, new byte[0]);
    }

    private static void sendBytes(HttpExchange exchange, int status, byte[] bytes) throws IOException {
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
    }

    private static final class NoopBridge implements BridgeApi {
        @Override
        public String side() {
            return "none";
        }

        @Override
        public boolean available() {
            return false;
        }

        @Override
        public Map<String, Object> state() {
            return Map.of("available", false, "reason", "No client or server bridge is attached.");
        }

        @Override
        public Map<String, Object> overlayState() {
            return Map.of("available", false, "reason", "No client or server bridge is attached.");
        }

        @Override
        public List<Map<String, Object>> players() {
            return List.of();
        }

        @Override
        public Object action(String action, Map<String, Object> args) {
            throw new IllegalStateException("Bridge side is unavailable.");
        }

        @Override
        public Optional<byte[]> screenshot() {
            return Optional.empty();
        }
    }
}
