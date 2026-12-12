package com.qiujunawa.mcbridge.http;

import com.qiujunawa.mcbridge.http.BridgePluginRegistry.Principal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory pairing and session store for external AOH clients.
 *
 * <p>Pairing requests expire after ten minutes. Approved sessions live only in the
 * Minecraft process; restarting the game invalidates every pending request and token.</p>
 */
public final class BridgePairing {

    private static final long PAIR_TTL_SECONDS = 10 * 60L;
    private static final long SESSION_TTL_SECONDS = 12 * 60 * 60L;
    private static final SecureRandom RANDOM = new SecureRandom();

    private static final Map<String, PendingPair> PENDING = new ConcurrentHashMap<>();
    private static final Map<String, ActiveSession> SESSIONS = new ConcurrentHashMap<>();

    private BridgePairing() {
    }

    public record PendingPair(
            String pairId,
            String nonce,
            String code,
            String pluginId,
            String pluginName,
            List<String> capabilities,
            Instant createdAt,
            Instant expiresAt,
            boolean approved
    ) {
    }

    public record ActiveSession(
            String sessionToken,
            String pluginId,
            String pluginName,
            List<String> capabilities,
            Instant createdAt,
            Instant expiresAt
    ) {
    }

    public static Map<String, Object> start(Map<String, Object> body) {
        cleanup();
        String requestedPairId = normalizeId(Json.asString(body.get("pairId"), ""));
        if (!requestedPairId.isEmpty()) {
            PendingPair existing = PENDING.get(requestedPairId);
            if (existing == null) {
                throw new IllegalArgumentException("Pairing request not found or expired.");
            }
            return Map.of(
                    "pairId", existing.pairId(),
                    "nonce", existing.nonce(),
                    "pluginId", existing.pluginId(),
                    "pluginName", existing.pluginName(),
                    "capabilities", List.copyOf(existing.capabilities()),
                    "expiresAt", existing.expiresAt().toString()
            );
        }

        String pluginId = normalizeId(Json.asString(body.get("id"), ""));
        if (pluginId.isEmpty()) {
            throw new IllegalArgumentException("Plugin id is required.");
        }
        String pluginName = Json.asString(body.get("name"), pluginId).trim();
        List<String> capabilities = normalizeCapabilities(body.get("capabilities"));

        Instant now = Instant.now();
        PendingPair pair = new PendingPair(
                randomHex(16), randomHex(16), randomDigits(6),
                pluginId, pluginName, capabilities,
                now, now.plusSeconds(PAIR_TTL_SECONDS), false
        );
        PENDING.put(pair.pairId(), pair);
        return Map.of(
                "pairId", pair.pairId(),
                "nonce", pair.nonce(),
                "pluginId", pluginId,
                "pluginName", pluginName,
                "capabilities", List.copyOf(capabilities),
                "expiresAt", pair.expiresAt().toString()
        );
    }

    public static String approve(String pairId) {
        cleanup();
        PendingPair pair = PENDING.get(normalizeId(pairId));
        if (pair == null) {
            throw new IllegalArgumentException("Pairing request not found or expired.");
        }
        PENDING.put(pair.pairId(), new PendingPair(
                pair.pairId(), pair.nonce(), pair.code(), pair.pluginId(), pair.pluginName(),
                pair.capabilities(), pair.createdAt(), pair.expiresAt(), true
        ));
        return pair.code();
    }

    public static void reject(String pairId) {
        PENDING.remove(normalizeId(pairId));
    }

    public static Map<String, Object> verify(Map<String, Object> body) {
        cleanup();
        String pairId = normalizeId(Json.asString(body.get("pairId"), ""));
        String nonce = Json.asString(body.get("nonce"), "").trim();
        String code = Json.asString(body.get("code"), "").trim();
        PendingPair pair = PENDING.get(pairId);
        if (pair == null || !pair.approved()) {
            throw new IllegalArgumentException("Pairing request is pending, rejected, or expired.");
        }
        if (!pair.nonce().equals(nonce) || !constantEquals(pair.code(), code)) {
            throw new IllegalArgumentException("Pairing nonce or code does not match.");
        }

        Instant now = Instant.now();
        ActiveSession session = new ActiveSession(
                randomHex(32), pair.pluginId(), pair.pluginName(), List.copyOf(pair.capabilities()),
                now, now.plusSeconds(SESSION_TTL_SECONDS)
        );
        SESSIONS.put(session.sessionToken(), session);
        PENDING.remove(pairId);
        return Map.of(
                "sessionToken", session.sessionToken(),
                "id", session.pluginId(),
                "name", session.pluginName(),
                "capabilities", List.copyOf(session.capabilities()),
                "expiresAt", session.expiresAt().toString()
        );
    }

    public static Principal authenticate(String token) {
        cleanup();
        if (token == null || token.isBlank()) {
            return null;
        }
        ActiveSession session = SESSIONS.get(token.trim());
        if (session == null) {
            return null;
        }
        return new Principal(
                session.pluginId(), "pairing", false, true, List.copyOf(session.capabilities())
        );
    }

    public static List<Map<String, Object>> pendingSummaries() {
        cleanup();
        List<Map<String, Object>> out = new ArrayList<>();
        for (PendingPair pair : PENDING.values()) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("pairId", pair.pairId());
            map.put("pluginId", pair.pluginId());
            map.put("pluginName", pair.pluginName());
            map.put("capabilities", List.copyOf(pair.capabilities()));
            map.put("approved", pair.approved());
            map.put("expiresAt", pair.expiresAt().toString());
            out.add(map);
        }
        return out;
    }

    public static List<Map<String, Object>> sessionSummaries() {
        cleanup();
        List<Map<String, Object>> out = new ArrayList<>();
        for (ActiveSession session : SESSIONS.values()) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", session.pluginId());
            map.put("name", session.pluginName());
            map.put("capabilities", List.copyOf(session.capabilities()));
            map.put("expiresAt", session.expiresAt().toString());
            out.add(map);
        }
        return out;
    }

    public static void clearAll() {
        PENDING.clear();
        SESSIONS.clear();
    }

    private static void cleanup() {
        Instant now = Instant.now();
        PENDING.values().removeIf(pair -> pair.expiresAt().isBefore(now));
        SESSIONS.values().removeIf(session -> session.expiresAt().isBefore(now));
    }

    private static String normalizeId(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "-");
    }

    private static List<String> normalizeCapabilities(Object value) {
        List<String> out = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                String capability = Json.asString(item, "").trim().toLowerCase(Locale.ROOT);
                if (!capability.isEmpty() && !out.contains(capability)) {
                    out.add(capability);
                }
            }
        }
        return out;
    }

    private static String randomHex(int bytes) {
        byte[] buffer = new byte[bytes];
        RANDOM.nextBytes(buffer);
        StringBuilder out = new StringBuilder(bytes * 2);
        for (byte b : buffer) {
            out.append(String.format("%02x", b));
        }
        return out.toString();
    }

    private static String randomDigits(int length) {
        StringBuilder out = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            out.append(RANDOM.nextInt(10));
        }
        return out.toString();
    }

    private static boolean constantEquals(String expected, String actual) {
        if (expected == null || actual == null) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }
}
