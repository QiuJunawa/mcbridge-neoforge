package com.qiujunawa.mcbridge.http;

import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Embedded local HTTP bridge.
 *
 * <p>This class exposes the game to an external plugin or AI client over loopback or LAN.
 * It does not serve a web page; callers speak JSON to the endpoints below.</p>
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
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    private static void handle(HttpExchange exchange) throws IOException {
        try {
            applyCors(exchange);
            String method = exchange.getRequestMethod();
            if ("OPTIONS".equals(method)) {
                sendEmpty(exchange, 204);
                return;
            }
            if (!authenticated(exchange)) {
                sendError(exchange, 401, "Unauthorized: missing or invalid bearer token.");
                return;
            }

            String path = exchange.getRequestURI().getPath();
            BridgeApi api = API.get();
            switch (path) {
                case "/health" -> sendJson(exchange, 200, Map.of("ok", true, "status", "up"));
                case "/info" -> sendJson(exchange, 200, info(api));
                case "/state" -> sendJson(exchange, 200, api.state());
                case "/players" -> sendJson(exchange, 200, Map.of("players", api.players()));
                case "/screenshot" -> handleScreenshot(exchange, api);
                case "/action" -> handleAction(exchange, api);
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

    private static Map<String, Object> info(BridgeApi api) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("side", api.side());
        out.put("available", api.available());
        out.put("version", "1.0.0");
        out.put("bind_mode", BridgeConfig.CONFIG.bindMode.get().name());
        out.put("port", BridgeConfig.CONFIG.port.get());
        out.put("tools", List.copyOf(BridgeConfig.toolList()));
        return out;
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

    private static void handleAction(HttpExchange exchange, BridgeApi api) throws IOException {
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

        try {
            Object result = api.action(action, args);
            sendJson(exchange, 200, Map.of("ok", true, "action", action, "result", result));
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, e.getMessage());
        } catch (Exception e) {
            sendError(exchange, 500, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private static boolean authenticated(HttpExchange exchange) {
        String configuredToken = BridgeConfig.CONFIG.token.get().trim();
        if (configuredToken.isEmpty()) {
            return exchange.getRemoteAddress().getAddress().isLoopbackAddress();
        }
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        if (auth == null || !auth.startsWith("Bearer ")) {
            return false;
        }
        String presented = auth.substring("Bearer ".length());
        return MessageDigest.isEqual(
                configuredToken.getBytes(StandardCharsets.UTF_8),
                presented.getBytes(StandardCharsets.UTF_8)
        );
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

    private static void sendError(HttpExchange exchange, int status, String message) throws IOException {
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
