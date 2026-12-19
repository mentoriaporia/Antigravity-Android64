package com.agy.apiserver;

/** Wire protocols supported by the multi-provider adapter layer. */
public enum ProviderProtocol {
    OPENAI_COMPATIBLE("openai_compatible", "OpenAI Compatible"),
    ANTHROPIC("anthropic", "Anthropic Messages"),
    GEMINI_REST("gemini_rest", "Google Gemini REST"),
    OLLAMA("ollama", "Ollama Local"),
    CUSTOM_HTTP("custom_http", "Custom REST");

    public final String id;
    public final String displayName;

    ProviderProtocol(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    public static ProviderProtocol fromId(String id) {
        if (id == null) return OPENAI_COMPATIBLE;
        for (ProviderProtocol p : values()) {
            if (p.id.equalsIgnoreCase(id.trim()) || p.name().equalsIgnoreCase(id.trim())) {
                return p;
            }
        }
        return OPENAI_COMPATIBLE;
    }
}
