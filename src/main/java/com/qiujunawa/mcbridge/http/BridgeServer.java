package com.qiujunawa.mcbridge.http;

import com.qiujunawa.mcbridge.McBridge;
import com.qiujunawa.mcbridge.agent.AgentRuntime;
import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import com.qiujunawa.mcbridge.http.BridgePluginRegistry.Principal;

/**
 * Embedded local HTTP bridge.
 *
 * <p>This class exposes the game to an external plugin or AI client over loopback or LAN.
 * It also serves the bundled offline UI and local plugin library; authenticated actions still use JSON endpoints.</p>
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
        if (server != null) {
            server.stop(0);
            server = null;
        }
        BridgePairing.clearAll();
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
            if (StaticWebResources.serve(exchange, path)) {
                return;
            }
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
                case "/state" -> sendJson(exchange, 200, api.state());
                case "/players" -> sendJson(exchange, 200, Map.of("players", api.players()));
                case "/screenshot" -> handleScreenshot(exchange, api);
                case "/action" -> handleAction(exchange, api, principal);
                case "/plugins" -> sendJson(exchange, 200, Map.of("plugins", BridgePluginRegistry.summaries()));
                case "/plugins/register" -> handleRegister(exchange);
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
        out.put("caller", Map.of(
                "id", principal.id(),
                "source", principal.source(),
                "global", principal.global(),
                "trusted", principal.trusted(),
                "capabilities", List.copyOf(principal.capabilities())
        ));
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
