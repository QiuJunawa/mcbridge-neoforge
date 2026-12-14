package com.qiujunawa.mcbridge.http;

import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.qiujunawa.mcbridge.http.BridgePluginRegistry.Principal;
import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Minimal RFC 6455 WebSocket bridge for low-latency frame push and remote input.
 *
 * <p>One bidirectional socket per panel connection: the server pushes latest
 * JPEG frames (stale frames are dropped, never queued), and the client sends
 * input messages back through the same channel. Input is dispatched on the game
 * thread by the bridge API; no OS-level injection is performed.</p>
 *
 * <p>Only single-frame text/binary messages are supported; fragmented messages
 * are not reassembled (MC control messages are small enough to fit one frame).</p>
 */
public final class BridgeWebSocket {

    private static final Set<WsSession> SESSIONS = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final ScheduledExecutorService PUMP = Executors.newSingleThreadScheduledExecutor();
    private static final AtomicLong SEQ = new AtomicLong();
    private static volatile ScheduledFuture<?> pumpTask;

    private static final Set<String> ALLOWED_ACTIONS = Set.of(
            "input_key", "input_type", "input_mouse", "input_look"
    );

    private BridgeWebSocket() {
    }

    public static void handleUpgrade(HttpExchange exchange, BridgeApi api) throws IOException {
        String key = exchange.getRequestHeaders().getFirst("Sec-WebSocket-Key");
        String upgrade = exchange.getRequestHeaders().getFirst("Upgrade");
        if (key == null || upgrade == null || !"websocket".equalsIgnoreCase(upgrade)) {
            BridgeServer.sendError(exchange, 400, "Not a WebSocket upgrade request.");
            return;
        }
        Principal principal = authenticateWs(exchange);
        if (principal == null) {
            BridgeServer.sendError(exchange, 401, "Unauthorized: missing or invalid bearer token.");
            return;
        }
        exchange.getResponseHeaders().set("Upgrade", "websocket");
        exchange.getResponseHeaders().set("Connection", "Upgrade");
        exchange.getResponseHeaders().set("Sec-WebSocket-Accept", computeAccept(key));
        exchange.sendResponseHeaders(101, -1);

        WsSession session = new WsSession(principal, exchange.getRequestBody(), exchange.getResponseBody());
        startPump(api);
        session.startIoThread();
    }

    private static Principal authenticateWs(HttpExchange exchange) {
        boolean loopback = exchange.getRemoteAddress().getAddress().isLoopbackAddress();
        String token = null;
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            token = auth.substring("Bearer ".length());
        }
        if (token == null || token.isBlank()) {
            token = queryParam(exchange, "token");
        }
        Principal principal = BridgePluginRegistry.authenticate(token, loopback);
        if (principal == null) {
            principal = BridgePairing.authenticate(token);
        }
        return principal;
    }

    private static String queryParam(HttpExchange exchange, String name) {
        String query = exchange.getRequestURI().getQuery();
        if (query == null) {
            return null;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            String k = eq < 0 ? pair : pair.substring(0, eq);
            String v = eq < 0 ? "" : pair.substring(eq + 1);
            if (name.equals(k)) {
                try {
                    return java.net.URLDecoder.decode(v, StandardCharsets.UTF_8);
                } catch (IllegalArgumentException e) {
                    return null;
                }
            }
        }
        return null;
    }

    public static synchronized void startPump(BridgeApi api) {
        stopPump();
        int interval = Math.max(100, BridgeConfig.CONFIG.framePollIntervalMs.get());
        pumpTask = PUMP.scheduleAtFixedRate(() -> pumpFrame(api), interval, interval, TimeUnit.MILLISECONDS);
    }

    private static void pumpFrame(BridgeApi api) {
        if (SESSIONS.isEmpty()) {
            return;
        }
        byte[] jpeg;
        try {
            Optional<byte[]> frame = api.frame(Map.of(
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
            session.sendText(message);
        }
    }

    public static synchronized void shutdown() {
        stopPump();
        for (WsSession session : SESSIONS) {
            session.close();
        }
        SESSIONS.clear();
    }

    private static void stopPump() {
        if (pumpTask != null) {
            pumpTask.cancel(false);
            pumpTask = null;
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
        private final Principal principal;
        private final InputStream in;
        private final OutputStream out;
        private volatile boolean closed;

        private WsSession(Principal principal, InputStream in, OutputStream out) {
            this.principal = principal;
            this.in = in;
            this.out = out;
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
                        case 1, 2 -> handleText(frame.payload);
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

        private void handleText(byte[] payload) {
            String text = new String(payload, StandardCharsets.UTF_8);
            Map<String, Object> body;
            try {
                body = Json.asObject(Json.parse(text));
            } catch (Exception e) {
                sendError("bad_json", "Invalid JSON message.");
                return;
            }
            String action = Json.asString(body.get("action"), "");
            if (!ALLOWED_ACTIONS.contains(action)) {
                sendError(action, "Action not allowed over WebSocket: " + action);
                return;
            }
            if (!BridgePluginRegistry.allows(principal, action)) {
                sendError(action, "Plugin identity is not allowed to call action: " + action);
                return;
            }
            Map<String, Object> args = Json.asObject(body.get("args"));
            try {
                Object result = BridgeServer.activeApi().action(action, args);
                sendText(Json.write(Map.of("type", "ack", "action", action, "result", result)));
            } catch (Exception e) {
                sendError(action, e.getClass().getSimpleName() + ": " + e.getMessage());
            }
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

        private void sendError(String action, String message) {
            sendText(Json.write(Map.of("type", "error", "action", action, "message", message)));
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
