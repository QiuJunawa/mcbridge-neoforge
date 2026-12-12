package com.qiujunawa.mcbridge.agent;

import com.qiujunawa.mcbridge.config.BridgeConfig;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * In-game agent runtime.
 *
 * <p>The model request and tool execution happen on a worker thread. Minecraft world
 * actions are dispatched back through the registered game tools; this class itself does
 * not touch the render thread directly.</p>
 */
public final class AgentRuntime {

    public enum State {
        IDLE, RUNNING, DONE, STOPPED, ERROR
    }

    private static final AgentRuntime INSTANCE = new AgentRuntime();

    private final AgentCredentialStore credentials = new AgentCredentialStore();
    private final AgentToolRegistry tools = new AgentToolRegistry();
    private final AgentLlmClient llm = new AgentLlmClient();
    private final AgentConversation conversation = new AgentConversation();

    private volatile State state = State.IDLE;
    private volatile String lastError = "";
    private volatile Thread worker;
    private volatile boolean aborted;
    private int toolCalls;
    private Set<String> lastAvailableTools = Set.of();

    private AgentRuntime() {
    }

    public static AgentRuntime get() {
        return INSTANCE;
    }

    public AgentCredentialStore credentials() {
        return credentials;
    }

    public AgentToolRegistry tools() {
        return tools;
    }

    public void registerTool(AgentTool tool) {
        tools.register(tool);
    }

    public synchronized boolean submit(String userText) {
        if (state == State.RUNNING || state == State.STOPPED) {
            return false;
        }
        if (userText == null || userText.isBlank()) {
            return false;
        }
        aborted = false;
        lastError = "";
        toolCalls = 0;
        conversation.add(AgentMessage.user(userText.trim()));
        state = State.RUNNING;
        worker = new Thread(this::runTask, "mcbridge-agent");
        worker.setDaemon(true);
        worker.start();
        return true;
    }

    public synchronized void stop() {
        aborted = true;
        Thread current = worker;
        if (current != null) {
            current.interrupt();
        }
    }

    public synchronized void clear() {
        aborted = true;
        conversation.clear();
        toolCalls = 0;
        lastError = "";
        lastAvailableTools = Set.of();
        state = State.IDLE;
    }

    public synchronized void onToolsConfigChanged() {
        Set<String> current = new LinkedHashSet<>();
        for (AgentTool tool : tools.availableTools()) {
            current.add(tool.name());
        }
        if (!current.equals(lastAvailableTools)) {
            conversation.add(AgentMessage.system(toolAvailabilityNotice(current)));
            lastAvailableTools = current;
        }
    }

    public State state() {
        return state;
    }

    public Map<String, Object> status() {
        AgentCredential credential = credentials.resolve();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("state", state.name());
        out.put("model", credential.model());
        out.put("source", credential.source());
        out.put("maskedKey", credential.maskedKey());
        out.put("messageCount", conversation.size());
        out.put("toolCalls", toolCalls);
        out.put("lastError", lastError);
        out.put("fsMode", BridgeConfig.CONFIG.fsMode.get().name());
        out.put("cmdMode", BridgeConfig.CONFIG.cmdMode.get().name());
        out.put("hostAccess", BridgeConfig.CONFIG.hostAccessEnabled.get());
        out.put("availability", tools.availability());
        return out;
    }

    public List<Map<String, Object>> views() {
        return conversation.toViews();
    }

    private void runTask() {
        try {
            AgentCredential credential = credentials.resolve();
            if (!credential.usable()) {
                throw new IllegalStateException("No usable LLM profile: configure agent_base_url/agent_api_key/agent_model or pair with AOH.");
            }
            int maxLoops = BridgeConfig.CONFIG.agentMaxLoops.get();
            int maxToolCalls = BridgeConfig.CONFIG.agentMaxToolCalls.get();
            lastAvailableTools = new LinkedHashSet<>();
            for (AgentTool tool : tools.availableTools()) {
                lastAvailableTools.add(tool.name());
            }

            for (int loop = 0; loop < maxLoops; loop++) {
                if (aborted) {
                    break;
                }
                List<Map<String, Object>> apiMessages = new ArrayList<>();
                apiMessages.add(AgentMessage.system(systemPrompt()).toApiModel());
                apiMessages.addAll(conversation.toApiMessages());

                AgentLlmClient.LlmResponse response = llm.chat(credential, apiMessages, tools.specs());
                List<AgentMessage.ToolCall> calls = response.toolCalls() == null ? List.of() : response.toolCalls();
                conversation.add(AgentMessage.assistant(response.content(), calls));

                if (calls.isEmpty()) {
                    state = State.DONE;
                    return;
                }

                for (AgentMessage.ToolCall call : calls) {
                    if (aborted) {
                        break;
                    }
                    toolCalls++;
                    String result;
                    String status;
                    try {
                        result = tools.execute(call.name(), call.arguments());
                        status = "success";
                    } catch (Exception e) {
                        result = "Tool failed: " + e.getMessage();
                        status = "error";
                    }
                    conversation.add(AgentMessage.tool(call.id(), call.name(), call.arguments(), status, result));
                    if (toolCalls >= maxToolCalls) {
                        break;
                    }
                }
                if (toolCalls >= maxToolCalls) {
                    break;
                }
            }
            state = aborted ? State.STOPPED : State.DONE;
        } catch (Exception e) {
            lastError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            state = State.ERROR;
            conversation.add(AgentMessage.assistant("Agent error: " + lastError, List.of()));
        }
    }

    private String toolAvailabilityNotice(Set<String> available) {
        Map<String, Object> availability = tools.availability();
        @SuppressWarnings("unchecked")
        Map<String, List<String>> byGroup = (Map<String, List<String>>) availability.get("availableByGroup");
        @SuppressWarnings("unchecked")
        List<String> disabled = (List<String>) availability.get("disabled");
        List<String> lines = new ArrayList<>();
        lines.add("Tool availability changed. All registered tool definitions remain in the request list; only the following tools may be called:");
        for (Map.Entry<String, List<String>> group : byGroup.entrySet()) {
            lines.add("- " + group.getKey() + ": " + String.join(", ", group.getValue()));
        }
        if (disabled != null && !disabled.isEmpty()) {
            lines.add("Disabled tools: " + String.join(", ", disabled) + ". Do not call them.");
        }
        lines.add("Available tool names for this turn: " + String.join(", ", available) + ".");
        return String.join("\n", lines);
    }

    private String systemPrompt() {
        return String.join("\n",
                "You are an in-game Minecraft assistant running inside the mcbridge NeoForge mod.",
                "The local player's /ai command submitted the current task. Other players' chat is not accepted as input.",
                "Use the provided file tools inside the agent workspace and the game_* tools to inspect or act in Minecraft.",
                "Never repeat or expose API keys, tokens, or credentials. If a requested action requires approval or is unsafe, explain the boundary instead of bypassing it.",
                "Prefer concise final answers, but include the commands or files needed for reproducibility."
        );
    }
}
