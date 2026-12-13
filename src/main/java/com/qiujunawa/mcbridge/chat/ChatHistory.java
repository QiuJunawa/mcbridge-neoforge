package com.qiujunawa.mcbridge.chat;

import com.qiujunawa.mcbridge.config.BridgeConfig;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-memory chat history exposed to the authenticated external AOH plugin.
 *
 * <p>Records are kept only for the current process. The history is bounded, so a long
 * session cannot grow without limit. Sensitive pairing or session tokens are never
 * stored here.</p>
 */
public final class ChatHistory {

    private static final int MAX_MESSAGE_CHARS = 500;

    public record Entry(
            long id,
            long time,
            String side,
            String sender,
            String uuid,
            String message,
            boolean system,
            String target,
            String source
    ) {
        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", id);
            out.put("time", time);
            out.put("side", side);
            out.put("sender", sender);
            out.put("uuid", uuid);
            out.put("message", message);
            out.put("system", system);
            out.put("target", target == null ? "" : target);
            out.put("source", source == null ? "" : source);
            return out;
        }
    }

    private static final ChatHistory INSTANCE = new ChatHistory();
    private final ConcurrentLinkedDeque<Entry> entries = new ConcurrentLinkedDeque<>();
    private final AtomicLong ids = new AtomicLong(0);

    private ChatHistory() {
    }

    public static ChatHistory get() {
        return INSTANCE;
    }

    public Entry record(String side, String sender, String uuid, String message, boolean system, String target, String source) {
        BridgeConfig config = BridgeConfig.CONFIG;
        if (!config.chatEnabled.get()) {
            return null;
        }
        if (system && !config.includeSystemMessages.get()) {
            return null;
        }
        if (!system && !matchesPlayerFilter(sender)) {
            return null;
        }

        String normalizedSender = sender == null ? "" : sender.trim();
        String normalizedMessage = sanitize(message);
        if (normalizedMessage.isEmpty()) {
            return null;
        }

        Entry entry = new Entry(
                ids.incrementAndGet(),
                System.currentTimeMillis(),
                side,
                normalizedSender,
                uuid == null ? "" : uuid,
                normalizedMessage,
                system,
                target == null ? "" : target.trim(),
                source == null ? "" : source.trim()
        );
        entries.addLast(entry);
        trim(config.maxHistory.get());
        return entry;
    }

    public List<Map<String, Object>> recent(long sinceId, int limit) {
        int effectiveLimit = Math.max(1, Math.min(limit <= 0 ? 200 : limit, 2000));
        List<Entry> matching = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.id() > sinceId) {
                matching.add(entry);
            }
        }
        if (matching.size() > effectiveLimit) {
            matching = new ArrayList<>(matching.subList(matching.size() - effectiveLimit, matching.size()));
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Entry entry : matching) {
            out.add(entry.toMap());
        }
        return out;
    }

    public long latestId() {
        Entry last = entries.peekLast();
        return last == null ? 0 : last.id();
    }

    public void clear() {
        entries.clear();
    }

    public Map<String, Object> snapshot() {
        BridgeConfig config = BridgeConfig.CONFIG;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("chatEnabled", config.chatEnabled.get());
        out.put("watchOtherPlayers", config.watchOtherPlayers.get());
        out.put("ignoreSelf", config.ignoreSelf.get());
        out.put("includeSystemMessages", config.includeSystemMessages.get());
        out.put("replyPrefix", config.replyPrefix.get());
        out.put("replyStyle", config.replyStyle.get().name());
        out.put("filterMode", config.filterMode.get().name());
        out.put("filteredPlayers", List.copyOf(config.filteredPlayers.get()));
        out.put("maxHistory", config.maxHistory.get());
        out.put("latestId", latestId());
        out.put("count", entries.size());
        return out;
    }

    private boolean matchesPlayerFilter(String sender) {
        BridgeConfig config = BridgeConfig.CONFIG;
        String name = sender == null ? "" : sender.trim().toLowerCase(Locale.ROOT);
        if (name.isEmpty()) {
            return false;
        }
        List<String> filtered = new ArrayList<>();
        for (String item : config.filteredPlayers.get()) {
            if (item != null && !item.isBlank()) {
                filtered.add(item.trim().toLowerCase(Locale.ROOT));
            }
        }
        return switch (config.filterMode.get()) {
            case ALL -> true;
            case WHITELIST -> filtered.contains(name);
            case BLACKLIST -> !filtered.contains(name);
        };
    }

    private void trim(int maxHistory) {
        int limit = Math.max(1, maxHistory);
        while (entries.size() > limit) {
            entries.pollFirst();
        }
    }

    private String sanitize(String message) {
        if (message == null) {
            return "";
        }
        String normalized = message.replace('\r', ' ').replace('\n', ' ').trim();
        if (normalized.length() > MAX_MESSAGE_CHARS) {
            normalized = normalized.substring(0, MAX_MESSAGE_CHARS);
        }
        return normalized;
    }
}
