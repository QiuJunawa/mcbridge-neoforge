package com.qiujunawa.mcbridge.agent;

import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.qiujunawa.mcbridge.http.Json;

import java.util.Map;

/**
 * Resolves the active LLM profile.
 *
 * <p>An AOH-pushed profile wins; local config values are the fallback. Secrets are kept
 * out of logs and HUD summaries.</p>
 */
public final class AgentCredentialStore {

    private volatile AgentCredential pushed;

    public synchronized void push(Map<String, Object> body) {
        if (body == null) {
            return;
        }
        String baseUrl = Json.asString(body.get("baseUrl"), Json.asString(body.get("base_url"), "")).trim();
        String apiKey = Json.asString(body.get("apiKey"), Json.asString(body.get("api_key"), "")).trim();
        String model = Json.asString(body.get("model"), "").trim();
        double temperature = Json.asDouble(body.get("temperature"), BridgeConfig.CONFIG.agentTemperature.get());
        this.pushed = new AgentCredential(baseUrl, apiKey, model, temperature, "aoh");
    }

    public AgentCredential resolve() {
        AgentCredential local = new AgentCredential(
                BridgeConfig.CONFIG.agentBaseUrl.get().trim(),
                BridgeConfig.CONFIG.agentApiKey.get().trim(),
                BridgeConfig.CONFIG.agentModel.get().trim(),
                BridgeConfig.CONFIG.agentTemperature.get(),
                "local"
        );
        AgentCredential active = pushed;
        if (active != null && active.usable()) {
            return active;
        }
        return local;
    }

    public boolean hasUsableProfile() {
        return resolve().usable();
    }
}
