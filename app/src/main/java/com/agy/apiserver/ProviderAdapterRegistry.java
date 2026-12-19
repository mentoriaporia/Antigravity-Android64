package com.agy.apiserver;

import java.util.EnumMap;
import java.util.Map;

/**
 * Extensible registry mapping each ProviderProtocol to its dedicated ProviderAdapter.
 * New protocols can be registered without modifying core chat orchestration or UI.
 */
public final class ProviderAdapterRegistry {

    private final Map<ProviderProtocol, ProviderAdapter> adapters = new EnumMap<>(ProviderProtocol.class);

    public ProviderAdapterRegistry() {
        register(new OpenAiCompatibleAdapter());
        register(new AnthropicAdapter());
        register(new GeminiRestAdapter());
        register(new OllamaAdapter());
        register(new CustomHttpAdapter());
    }

    public void register(ProviderAdapter adapter) {
        if (adapter != null && adapter.protocol() != null) {
            adapters.put(adapter.protocol(), adapter);
        }
    }

    public ProviderAdapter get(ProviderProtocol protocol) {
        ProviderAdapter found = protocol != null ? adapters.get(protocol) : null;
        return found != null ? found : adapters.get(ProviderProtocol.CUSTOM_HTTP);
    }
}
