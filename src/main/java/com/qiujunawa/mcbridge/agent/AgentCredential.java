package com.qiujunawa.mcbridge.agent;

/** Resolved LLM profile used by the in-game agent. */
public record AgentCredential(String baseUrl, String apiKey, String model, double temperature,
                              String source) {

    public boolean usable() {
        return baseUrl != null && !baseUrl.isBlank()
                && apiKey != null && !apiKey.isBlank()
                && model != null && !model.isBlank();
    }

    public String maskedKey() {
        if (apiKey == null || apiKey.isBlank()) return "";
        if (apiKey.length() <= 6) return "******";
        return apiKey.substring(0, 3) + "…" + apiKey.substring(apiKey.length() - 3);
    }
}
