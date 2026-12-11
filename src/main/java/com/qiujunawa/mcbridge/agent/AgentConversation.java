package com.qiujunawa.mcbridge.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Thread-safe conversation history for one in-game agent session. */
public final class AgentConversation {

    private final List<AgentMessage> messages = new ArrayList<>();

    public synchronized void add(AgentMessage message) {
        if (message != null) {
            messages.add(message);
        }
    }

    public synchronized void clear() {
        messages.clear();
    }

    public synchronized int size() {
        return messages.size();
    }

    /** Messages in OpenAI-compatible order. The system prompt is added by the runtime. */
    public synchronized List<Map<String, Object>> toApiMessages() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (AgentMessage message : messages) {
            out.add(message.toApiModel());
        }
        return out;
    }

    public synchronized List<Map<String, Object>> toViews() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (AgentMessage message : messages) {
            out.add(message.toView());
        }
        return out;
    }
}
