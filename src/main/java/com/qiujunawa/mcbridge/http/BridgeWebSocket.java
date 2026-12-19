package com.qiujunawa.mcbridge.http;

import com.mojang.logging.LogUtils;
import com.qiujunawa.mcbridge.chat.ChatHistory;
import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.qiujunawa.mcbridge.http.BridgePluginRegistry.Principal;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;

/**
 * Minimal RFC 6455 WebSocket server for low-latency pushes and panel requests.
 *
 * <p>The JDK's {@code com.sun.net.httpserver} refuses to hand over the raw socket after an
 * informational (1xx) response, so the WebSocket endpoint runs on its own raw
 * {@link ServerSocket} bound to {@code HTTP port + 1} on the same host as the HTTP bridge
 * (falling back to an ephemeral port if that port is taken; the effective port is exposed
 * through {@code /health} and the connection snapshot as {@code wsPort}).</p>
 *
 * <p>The server pushes:</p>
 * <ul>
 *   <li>{@code frame} JPEG frames when the client subscribed with
 *       {@code {"action":"subscribe","args":{"frames":true}}} (stale frames are dropped);</li>
 *   <li>{@code chat} snapshots whenever chat history, pending buffer or chat config changes;</li>
 *   <li>{@code connection} snapshots when the bridge side/binding state changes;</li>
 *   <li>{@code response} replies to {@code {"type":"request","id":..,"action":..,"args":{..}}}.</li>
 * </ul>
 *
 * <p>Only single-frame text/binary messages are supported; fragmented messages
 * are not reassembled.</p>
 */
public final class BridgeWebSocket {

    private static final Logger LOGGER = LogUtils.getLogger();

    private static final Set<WsSession> SESSIONS = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final ScheduledExecutorService PUMP = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "mcbridge-ws-pump");
        thread.setDaemon(true);
        return thread;
    });
    private static final AtomicLong SEQ = new AtomicLong();
    private static final AtomicBoolean CHAT_DIRTY = new AtomicBoolean(false);
    private static volatile ScheduledFuture<?> frameTask;
    private static volatile ScheduledFuture<?> eventTask;
    private static volatile ServerSocket wsServer;
    private static volatile int activePort = -1;

    static {
        ChatHistory.setChangeListener(() -> {
            CHAT_DIRTY.set(true);
            try {
                PUMP.execute(BridgeWebSocket::broadcastChat);
            } catch (RuntimeException ignored) {
                // Executor already shut down.
            }
        });
    }

    private BridgeWebSocket() {
    }

    /** Effective WebSocket port, or {@code -1} when the listener is not running. */
    public static int activePort() {
        return activePort;
    }

    /**
     * Starts the raw WebSocket listener on the same host as the HTTP bridge, using
     * {@code HTTP port + 1} when possible and an ephemeral port otherwise.
     */
    public static synchronized void start() {
        shutdown();
        BridgeConfig.BindMode mode = BridgeConfig.CONFIG.bindMode.get();
        int httpPort = BridgeConfig.CONFIG.port.get();
        int preferred = httpPort < 65535 ? httpPort + 1 : 0;
        ServerSocket socket = null;
        int port = preferred;
        try {
            socket = bind(mode.host(), preferred);
        } catch (IOException first) {
            if (preferred != 0) {
                try {
                    socket = bind(mode.host(), 0);
                    port = 0;
                } catch (IOException second) {
                    LOGGER.warn("MC Bridge WebSocket listener failed to bind on {} (preferred port {}, ephemeral fallback also failed): {}",
                            mode.host(), preferred, second.getMessage());
                    return;
                }
            } else {
                LOGGER.warn("MC Bridge WebSocket listener failed to bind on {}: {}", mode.host(), first.getMessage());
                return;
            }
        }
        final ServerSocket bound = socket;
        wsServer = bound;
        activePort = bound.getLocalPort();
        startPump();
        Thread accept = new Thread(() -> acceptLoop(bound), "mcbridge-ws-accept");
        accept.setDaemon(true);
        accept.start();
        LOGGER.info("MC Bridge WebSocket listening on {}:{}", mode.host(), activePort);
    }

    private static ServerSocket bind(String host, int port) throws IOException {
        ServerSocket socket = new ServerSocket();
        socket.setReuseAddress(true);
        socket.bind(new InetSocketAddress(host, port), 50);
        return socket;
    }

    private static void acceptLoop(ServerSocket listener) {
        while (!listener.isClosed()) {
            try {
                Socket client = listener.accept();
                Thread worker = new Thread(() -> handleConnection(client), "mcbridge-ws-io");
                worker.setDaemon(true);
                worker.start();
            } catch (IOException e) {
                if (!listener.isClosed()) {
                    LOGGER.warn("MC Bridge WebSocket accept failed: {}", e.getMessage());
                }
                return;
            }
        }
    }

    private static void handleConnection(Socket socket) {
        WsSession session = null;
        try {
            socket.setTcpNoDelay(true);
            InputStream in = socket.getInputStream();
            OutputStream rawOut = new BufferedOutputStream(socket.getOutputStream());
            String head = readHandshake(in);
            if (head == null) {
                return;
            }
            String[] lines = head.split("\r\n");
            String requestLine = lines.length > 0 ? lines[0] : "";
            String[] parts = requestLine.split(" ");
            Map<String, String> headers = new LinkedHashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon > 0) {
                    headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT),
                            lines[i].substring(colon + 1).trim());
                }
            }
            if (parts.length < 2 || !"GET".equalsIgnoreCase(parts[0])) {
                writeHttpError(rawOut, 405, "Method Not Allowed");
                closeQuietly(socket);
                return;
            }
            String upgrade = headers.getOrDefault("upgrade", "");
            String key = headers.get("sec-websocket-key");
            if (!upgrade.equalsIgnoreCase("websocket") || key == null || key.isBlank()) {
                writeHttpError(rawOut, 400, "Not a WebSocket upgrade request.");
                closeQuietly(socket);
                return;
            }
            Principal principal = authenticateWs(socket, parts[1], headers.get("authorization"));
            if (principal == null) {
                writeHttpError(rawOut, 401, "Unauthorized: missing or invalid bearer token.");
                closeQuietly(socket);
                return;
            }
            String response = "HTTP/1.1 101 Switching Protocols\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Accept: " + computeAccept(key) + "\r\n\r\n";
            rawOut.write(response.getBytes(StandardCharsets.US_ASCII));
            rawOut.flush();

            socket.setSoTimeout(0);
            session = new WsSession(socket, in, rawOut, principal);
            session.startIoThread();

            // Initial snapshots so a freshly connected panel renders without any HTTP call.
            session.sendText(chatMessage());
            session.pushConnectionSnapshot();
        } catch (IOException | RuntimeException e) {
            if (session != null) {
                session.close();
            } else {
                closeQuietly(socket);
            }
        }
    }

    private static String readHandshake(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int state = 0;
        while (buf.size() < 16384) {
            int b = in.read();
            if (b < 0) {
                return null;
            }
            buf.write(b);
            state = switch (state) {
                case 0 -> b == '\r' ? 1 : 0;
                case 1 -> b == '\n' ? 2 : (b == '\r' ? 1 : 0);
                case 2 -> b == '\r' ? 3 : 0;
                case 3 -> b == '\n' ? 4 : (b == '\r' ? 1 : 0);
                default -> 4;
            };
            if (state == 4) {
                byte[] bytes = buf.toByteArray();
                return new String(bytes, 0, bytes.length - 4, StandardCharsets.ISO_8859_1);
            }
        }
        return null;
    }

    private static void writeHttpError(OutputStream out, int code, String message) {
        try {
            byte[] body = Json.write(Map.of("ok", false, "error", message)).getBytes(StandardCharsets.UTF_8);
            String head = "HTTP/1.1 " + code + " " + (code == 401 ? "Unauthorized" : code == 405 ? "Method Not Allowed" : "Bad Request")
                    + "\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: " + body.length
                    + "\r\nConnection: close\r\n\r\n";
            out.write(head.getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
        } catch (IOException ignored) {
            // Peer already gone.
        }
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // Already closed.
        }
    }

    private static Principal authenticateWs(Socket socket, String pathWithQuery, String auth) {
        boolean loopback = socket.getInetAddress() != null && socket.getInetAddress().isLoopbackAddress();
        String token = null;
        if (auth != null && auth.startsWith("Bearer ")) {
            token = auth.substring("Bearer ".length());
        }
        if (token == null || token.isBlank()) {
            int q = pathWithQuery.indexOf('?');
            if (q >= 0) {
                for (String pair : pathWithQuery.substring(q + 1).split("&")) {
                    int eq = pair.indexOf('=');
                    String k = eq < 0 ? pair : pair.substring(0, eq);
                    if ("token".equals(k)) {
                        try {
                            token = java.net.URLDecoder.decode(eq < 0 ? "" : pair.substring(eq + 1), StandardCharsets.UTF_8);
                        } catch (IllegalArgumentException e) {
                            return null;
                        }
                    }
                }
            }
        }
        Principal principal = BridgePluginRegistry.authenticate(token, loopback);
        if (principal == null) {
            principal = BridgePairing.authenticate(token);
        }
        return principal;
    }

    private static synchronized void startPump() {
        stopPump();
        int interval = Math.max(100, BridgeConfig.CONFIG.framePollIntervalMs.get());
        frameTask = PUMP.scheduleAtFixedRate(BridgeWebSocket::pumpFrame, interval, interval, TimeUnit.MILLISECONDS);
        eventTask = PUMP.scheduleAtFixedRate(BridgeWebSocket::pumpEvents, 300, 300, TimeUnit.MILLISECONDS);
    }

    private static void pumpFrame() {
        boolean anySubscriber = false;
        for (WsSession session : SESSIONS) {
            if (session.wantFrames) {
                anySubscriber = true;
                break;
            }
        }
        if (!anySubscriber) {
            return;
        }
        byte[] jpeg;
        try {
            Optional<byte[]> frame = BridgeServer.activeApi().frame(Map.of(
                    "scale", BridgeConfig.CONFIG.frameScale.get(),
                    "quality", BridgeConfig.CONFIG.frameJpegQuality.get(),
                    "format", "jpeg"
            ));
            if (frame.isEmpty()) {
                return;
            }
            jpeg = frame.get();
        } catch (Exception e) {
            return;
        }
        String data = Base64.getEncoder().encodeToString(jpeg);
        long seq = SEQ.incrementAndGet();
        String message = Json.write(Map.of(
                "type", "frame",
                "seq", seq,
                "mime", "image/jpeg",
                "data", data
        ));
        for (WsSession session : SESSIONS) {
            if (session.wantFrames) {
                session.sendText(message);
            }
        }
    }

    private static void pumpEvents() {
        if (SESSIONS.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        for (WsSession session : SESSIONS) {
            session.pushConnectionSnapshot();
            if (now - session.lastPingAt >= 15_000L) {
                session.lastPingAt = now;
                session.sendPing();
            }
        }
    }

    private static String chatMessage() {
        ChatHistory history = ChatHistory.get();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", "chat");
        out.put("revision", history.revision());
        out.put("config", history.snapshot());
        out.put("messages", history.recent(0, 50));
        out.put("pending", history.pendingSnapshot());
        out.put("latestId", history.latestId());
        return Json.write(out);
    }

    private static Map<String, Object> chatBundle() {
        ChatHistory history = ChatHistory.get();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("revision", history.revision());
        out.put("config", history.snapshot());
        out.put("messages", history.recent(0, 50));
        out.put("pending", history.pendingSnapshot());
        out.put("latestId", history.latestId());
        return out;
    }

    private static void broadcastChat() {
        if (!CHAT_DIRTY.compareAndSet(true, false)) {
            return;
        }
        if (SESSIONS.isEmpty()) {
            return;
        }
        String message = chatMessage();
        for (WsSession session : SESSIONS) {
            session.sendText(message);
        }
    }

    public static synchronized void shutdown() {
        ServerSocket listener = wsServer;
        wsServer = null;
        activePort = -1;
        if (listener != null) {
            try {
                listener.close();
            } catch (IOException ignored) {
                // Already closed.
            }
        }
        stopPump();
        for (WsSession session : SESSIONS) {
            session.close();
        }
        SESSIONS.clear();
    }

    private static void stopPump() {
        if (frameTask != null) {
            frameTask.cancel(false);
            frameTask = null;
        }
        if (eventTask != null) {
            eventTask.cancel(false);
            eventTask = null;
        }
    }

    private static String computeAccept(String key) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] hash = digest.digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11")
                    .getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 unavailable for WebSocket handshake.", e);
        }
    }

    private static final class WsSession {
        private final Socket socket;
        private final InputStream in;
        private final OutputStream out;
        private final Principal principal;
        private volatile boolean closed;
        private volatile boolean wantFrames;
        private volatile String lastConnectionSignature = "";
        private volatile long lastPingAt = System.currentTimeMillis();

        private WsSession(Socket socket, InputStream in, OutputStream out, Principal principal) {
            this.socket = socket;
            this.in = in;
            this.out = out;
            this.principal = principal;
            SESSIONS.add(this);
        }

        private void startIoThread() {
            Thread thread = new Thread(this::readLoop, "mcbridge-ws-io");
            thread.setDaemon(true);
            thread.start();
        }

        private void readLoop() {
            try {
                while (!closed) {
                    WsFrame frame = readFrame();
                    if (frame == null) {
                        break;
                    }
                    switch (frame.opcode) {
                        case 1, 2 -> handleInbound(new String(frame.payload, StandardCharsets.UTF_8));
                        case 8 -> {
                            close();
                            return;
                        }
                        case 9 -> sendPong(frame.payload);
                        case 10 -> { }
                        default -> { }
                    }
                }
            } catch (IOException e) {
                close();
            } catch (RuntimeException e) {
                close();
            }
        }

        private void handleInbound(String text) {
            Map<String, Object> msg;
            try {
                msg = Json.asObject(Json.parse(text));
            } catch (RuntimeException e) {
                return;
            }
            String type = Json.asString(msg.get("type"), "");
            if ("request".equals(type)) {
                handleRequest(msg);
                return;
            }
            String action = Json.asString(msg.get("action"), "");
            Map<String, Object> args = msg.get("args") instanceof Map<?, ?>
                    ? Json.asObject(msg.get("args"))
                    : Collections.emptyMap();
            switch (action) {
                case "subscribe" -> {
                    if (args.containsKey("frames")) {
                        wantFrames = Json.asBool(args.get("frames"), wantFrames);
                    }
                }
                case "ping" -> sendText(Json.write(Map.of("type", "pong")));
                default -> { }
            }
        }

        private void handleRequest(Map<String, Object> msg) {
            Object id = msg.get("id");
            String action = Json.asString(msg.get("action"), "");
            Map<String, Object> args = msg.get("args") instanceof Map<?, ?>
                    ? Json.asObject(msg.get("args"))
                    : Collections.emptyMap();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("type", "response");
            out.put("id", id);
            try {
                out.put("ok", true);
                out.put("data", dispatch(action, args));
            } catch (IllegalArgumentException e) {
                out.put("ok", false);
                out.put("error", e.getMessage() == null ? "Invalid request." : e.getMessage());
            } catch (Exception e) {
                out.put("ok", false);
                out.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
            }
            sendText(Json.write(out));
        }

        private Object dispatch(String action, Map<String, Object> args) throws Exception {
            switch (action) {
                case "ping" -> {
                    return Map.of("pong", true);
                }
                case "refresh", "connection_get" -> {
                    return Map.of(
                            "connection", BridgeServer.connectionSnapshot(BridgeServer.activeApi(), principal),
                            "chat", chatBundle()
                    );
                }
                case "chat_refresh", "chat_config_get" -> {
                    return chatBundle();
                }
                case "chat_pending" -> {
                    requireChatCapability("Plugin identity is not allowed to read pending chat messages.");
                    return ChatHistory.get().pendingSnapshot();
                }
                case "chat_config" -> {
                    if (!principal.global()) {
                        throw new IllegalArgumentException("Only the loopback or master token can change chat behavior.");
                    }
                    BridgeServer.applyChatConfig(args);
                    BridgeConfig.SPEC.save();
                    ChatHistory.get().touch();
                    return chatBundle();
                }
                case "chat_clear" -> {
                    if (!principal.global()) {
                        throw new IllegalArgumentException("Only the loopback or master token can clear chat history.");
                    }
                    ChatHistory.get().clear();
                    return chatBundle();
                }
                case "chat_flush" -> {
                    if (!BridgePluginRegistry.allows(principal, "chat_reply")) {
                        throw new IllegalArgumentException("Plugin identity is not allowed to flush buffered chat messages.");
                    }
                    String reason = Json.asString(args.get("reason"), "panel");
                    Map<String, Object> flush = ChatHistory.get().flushPending(reason);
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("flush", flush);
                    out.put("chat", chatBundle());
                    return out;
                }
                case "chat_reply" -> {
                    if (!BridgePluginRegistry.allows(principal, "chat_reply")) {
                        throw new IllegalArgumentException("Plugin identity is not allowed to send AI replies.");
                    }
                    Map<String, Object> reply = BridgeServer.performChatReply(BridgeServer.activeApi(), principal, args);
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("reply", reply);
                    out.put("chat", chatBundle());
                    return out;
                }
                default -> throw new IllegalArgumentException("Unknown WebSocket action: " + action);
            }
        }

        private void requireChatCapability(String message) {
            if (!BridgePluginRegistry.allows(principal, "chat")) {
                throw new IllegalArgumentException(message);
            }
        }

        private void pushConnectionSnapshot() {
            try {
                Map<String, Object> snapshot = BridgeServer.connectionSnapshot(BridgeServer.activeApi(), principal);
                String signature = snapshot.toString();
                if (signature.equals(lastConnectionSignature)) {
                    return;
                }
                lastConnectionSignature = signature;
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("type", "connection");
                out.put("snapshot", snapshot);
                sendText(Json.write(out));
            } catch (RuntimeException ignored) {
                // Snapshot failures must not kill the session.
            }
        }

        private WsFrame readFrame() throws IOException {
            int b0 = in.read();
            if (b0 < 0) {
                return null;
            }
            int b1 = in.read();
            if (b1 < 0) {
                return null;
            }
            int opcode = b0 & 0x0F;
            boolean masked = (b1 & 0x80) != 0;
            long len = b1 & 0x7F;
            if (len == 126) {
                len = readU16(in);
            } else if (len == 127) {
                len = readU64(in);
            }
            byte[] mask = new byte[4];
            if (masked) {
                readFully(in, mask);
            }
            if (len > Integer.MAX_VALUE) {
                throw new IOException("WebSocket frame too large.");
            }
            byte[] payload = new byte[(int) len];
            readFully(in, payload);
            if (masked) {
                for (int i = 0; i < payload.length; i++) {
                    payload[i] ^= mask[i % 4];
                }
            }
            return new WsFrame(opcode, payload);
        }

        private void sendPong(byte[] payload) {
            try {
                synchronized (out) {
                    writeFrame(10, payload);
                }
            } catch (IOException e) {
                close();
            }
        }

        private void sendPing() {
            if (closed) {
                return;
            }
            try {
                synchronized (out) {
                    writeFrame(9, new byte[0]);
                }
            } catch (IOException e) {
                close();
            }
        }

        private void sendText(String message) {
            if (closed) {
                return;
            }
            try {
                synchronized (out) {
                    writeFrame(1, message.getBytes(StandardCharsets.UTF_8));
                }
            } catch (IOException e) {
                close();
            }
        }

        private void writeFrame(int opcode, byte[] payload) throws IOException {
            int len = payload.length;
            out.write(0x80 | opcode);
            if (len < 126) {
                out.write(len);
            } else if (len <= 0xFFFF) {
                out.write(126);
                out.write((len >> 8) & 0xFF);
                out.write(len & 0xFF);
            } else {
                out.write(127);
                for (int shift = 56; shift >= 0; shift -= 8) {
                    out.write((int) (len >> shift) & 0xFF);
                }
            }
            out.write(payload);
            out.flush();
        }

        private void close() {
            if (closed) {
                return;
            }
            closed = true;
            SESSIONS.remove(this);
            try {
                in.close();
            } catch (IOException ignored) {
                // Connection already gone.
            }
            try {
                out.close();
            } catch (IOException ignored) {
                // Connection already gone.
            }
            closeQuietly(socket);
        }
    }

    private static int readU16(InputStream in) throws IOException {
        int hi = in.read();
        int lo = in.read();
        if (hi < 0 || lo < 0) {
            throw new IOException("Truncated WebSocket frame length.");
        }
        return (hi << 8) | lo;
    }

    private static long readU64(InputStream in) throws IOException {
        long value = 0;
        for (int i = 0; i < 8; i++) {
            int b = in.read();
            if (b < 0) {
                throw new IOException("Truncated WebSocket frame length.");
            }
            value = (value << 8) | b;
        }
        return value;
    }

    private static void readFully(InputStream in, byte[] buffer) throws IOException {
        int offset = 0;
        while (offset < buffer.length) {
            int read = in.read(buffer, offset, buffer.length - offset);
            if (read < 0) {
                throw new IOException("Truncated WebSocket payload.");
            }
            offset += read;
        }
    }

    private record WsFrame(int opcode, byte[] payload) {
    }
}