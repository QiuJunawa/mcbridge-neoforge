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
 * session cannot grow without limit. Pending batch messages are held separately and are
 * not visible to {@code /chat/messages} until they are flushed. Sensitive pairing or
 * session tokens are never stored here.</p>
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
            String source,
            String kind,
            String batchId,
            int batchIndex,
            int batchSize,
            String batchReason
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
            out.put("kind", kind == null || kind.isBlank() ? "chat" : kind);
            out.put("batchId", batchId == null ? "" : batchId);
            out.put("batchIndex", batchIndex);
            out.put("batchSize", batchSize);
            out.put("batchReason", batchReason == null ? "" : batchReason);
            return out;
        }
    }

    private record Pending(
            long time,
            String side,
            String sender,
            String uuid,
            String message,
            boolean system,
            String target,
            String source,
            String kind
    ) {
        Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("time", time);
            out.put("side", side);
            out.put("sender", sender);
            out.put("uuid", uuid);
            out.put("message", message);
            out.put("system", system);
            out.put("target", target == null ? "" : target);
            out.put("source", source == null ? "" : source);
            out.put("kind", kind == null || kind.isBlank() ? "chat" : kind);
            return out;
        }
    }

    private static final ChatHistory INSTANCE = new ChatHistory();
    private final ConcurrentLinkedDeque<Entry> entries = new ConcurrentLinkedDeque<>();
    private final ConcurrentLinkedDeque<Pending> pending = new ConcurrentLinkedDeque<>();
    private final AtomicLong ids = new AtomicLong(0);
    private final AtomicLong batchIds = new AtomicLong(0);
    private final AtomicLong revision = new AtomicLong(0);
    private static volatile Runnable changeListener;

    private ChatHistory() {
    }

    public static ChatHistory get() {
        return INSTANCE;
    }

    /** Registers a non-blocking listener invoked whenever chat state changes. */
    public static void setChangeListener(Runnable listener) {
        changeListener = listener;
    }

    /** Monotonic revision bumped on every visible mutation (messages, pending, clear, config). */
    public long revision() {
        return revision.get();
    }

    /** Marks the chat state as changed so WebSocket subscribers receive a fresh snapshot. */
    public void touch() {
        notifyChanged();
    }

    private void notifyChanged() {
        revision.incrementAndGet();
        Runnable listener = changeListener;
        if (listener != null) {
            try {
                listener.run();
            } catch (RuntimeException ignored) {
                // A failing listener must never break chat capture.
            }
        }
    }

    public Entry record(String side, String sender, String uuid, String message, boolean system, String target, String source) {
        return record(side, sender, uuid, message, system, target, source, "chat");
    }

    public Entry record(String side, String sender, String uuid, String message, boolean system, String target, String source, String kind) {
        BridgeConfig config = BridgeConfig.CONFIG;
        if (!config.chatEnabled.get()) {
            return null;
        }
        String normalizedKind = kind == null || kind.isBlank() ? "chat" : kind.trim();
        boolean uiMessage = !"chat".equals(normalizedKind);
        if (system && !uiMessage && !config.includeSystemMessages.get()) {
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

        boolean bufferSystem = system && config.chatBatchIncludeSystem.get();
        if (config.chatBatchMode.get() == BridgeConfig.ChatBatchMode.BUFFERED && (!system || bufferSystem)) {
            addPending(new Pending(
                    System.currentTimeMillis(),
                    side,
                    normalizedSender,
                    uuid == null ? "" : uuid,
                    normalizedMessage,
                    system,
                    target == null ? "" : target.trim(),
                    source == null ? "" : source.trim(),
                    normalizedKind
            ));
            notifyChanged();
            return null;
        }

        return addEntry(
                System.currentTimeMillis(),
                side,
                normalizedSender,
                uuid == null ? "" : uuid,
                normalizedMessage,
                system,
                target == null ? "" : target.trim(),
                source == null ? "" : source.trim(),
                normalizedKind,
                "",
                0,
                1,
                "single"
        );
    }

    private void addPending(Pending item) {
        pending.addLast(item);
        BridgeConfig config = BridgeConfig.CONFIG;
        int pendingLimit = Math.max(10, config.chatBatchPendingLimit.get());
        if (pending.size() > pendingLimit) {
            flushPending("limit");
            return;
        }
        int threshold = Math.max(1, config.chatBatchThreshold.get());
        if (pending.size() >= threshold) {
            flushPending("threshold");
        }
    }

    public Map<String, Object> flushPending(String reason) {
        List<Pending> drained = new ArrayList<>();
        Pending item;
        while ((item = pending.pollFirst()) != null) {
            drained.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("flushed", !drained.isEmpty());
        out.put("reason", reason == null || reason.isBlank() ? "manual" : reason.trim());
        out.put("messageCount", drained.size());

        if (drained.isEmpty()) {
            out.put("batchId", "");
            out.put("messages", List.of());
            return out;
        }

        String batchId = "b-" + System.currentTimeMillis() + "-" + batchIds.incrementAndGet();
        int size = drained.size();
        List<Map<String, Object>> messages = new ArrayList<>();
        for (int index = 0; index < size; index++) {
            Pending p = drained.get(index);
            Entry entry = addEntry(
                    p.time(),
                    p.side(),
                    p.sender(),
                    p.uuid(),
                    p.message(),
                    p.system(),
                    p.target(),
                    p.source(),
                    p.kind(),
                    batchId,
                    index,
                    size,
                    String.valueOf(out.get("reason"))
            );
            messages.add(entry.toMap());
        }

        out.put("batchId", batchId);
        out.put("messages", messages);
        return out;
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
        pending.clear();
        notifyChanged();
    }

    public Map<String, Object> pendingSnapshot() {
        BridgeConfig config = BridgeConfig.CONFIG;
        List<Map<String, Object>> messages = new ArrayList<>();
        long oldestTime = 0;
        for (Pending item : pending) {
            if (oldestTime == 0 || item.time() < oldestTime) {
                oldestTime = item.time();
            }
            messages.add(item.toMap());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("mode", config.chatBatchMode.get().name());
        out.put("threshold", config.chatBatchThreshold.get());
        out.put("pendingLimit", config.chatBatchPendingLimit.get());
        out.put("includeSystem", config.chatBatchIncludeSystem.get());
        out.put("pendingCount", pending.size());
        out.put("oldestTime", oldestTime);
        out.put("messages", messages);
        return out;
    }

    public Map<String, Object> snapshot() {
        BridgeConfig config = BridgeConfig.CONFIG;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("chatEnabled", config.chatEnabled.get());
        out.put("watchOtherPlayers", config.watchOtherPlayers.get());
        out.put("ignoreSelf", config.ignoreSelf.get());
        out.put("includeSystemMessages", config.includeSystemMessages.get());
        out.put("captureActionbar", config.captureActionbar.get());
        out.put("captureTitles", config.captureTitles.get());
        out.put("captureToasts", config.captureToasts.get());
        out.put("captureLocalChat", config.captureLocalChat.get());
        out.put("replyPrefix", config.replyPrefix.get());
        out.put("replyStyle", config.replyStyle.get().name());
        out.put("filterMode", config.filterMode.get().name());
        out.put("filteredPlayers", List.copyOf(config.filteredPlayers.get()));
        out.put("maxHistory", config.maxHistory.get());
        out.put("chatBatchMode", config.chatBatchMode.get().name());
        out.put("chatBatchThreshold", config.chatBatchThreshold.get());
        out.put("chatBatchIncludeSystem", config.chatBatchIncludeSystem.get());
        out.put("chatBatchPendingLimit", config.chatBatchPendingLimit.get());
        out.put("latestId", latestId());
        out.put("count", entries.size());
        out.put("pendingCount", pending.size());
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

    private Entry addEntry(long time, String side, String sender, String uuid, String message, boolean system,
                           String target, String source, String kind, String batchId, int batchIndex, int batchSize, String batchReason) {
        Entry entry = new Entry(
                ids.incrementAndGet(),
                time,
                side,
                sender,
                uuid,
                message,
                system,
                target,
                source,
                kind == null || kind.isBlank() ? "chat" : kind,
                batchId,
                batchIndex,
                batchSize,
                batchReason
        );
        entries.addLast(entry);
        trim(BridgeConfig.CONFIG.maxHistory.get());
        notifyChanged();
        return entry;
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
