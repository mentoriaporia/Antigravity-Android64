package com.agy.apiserver;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Protocol-specific adapter contract separating authentication, model discovery,
 * connection testing, message conversion, streaming, and error mapping.
 */
public interface ProviderAdapter {

    final class TestResult {
        public ServerStatus status = ServerStatus.PENDING_TEST;
        public String message = "";
        public boolean connectivityOk;
        public boolean authOk;
        public boolean discoverySupported;
        public int discoveredCount;
        public List<ModelEntry> discoveredModels = new ArrayList<>();
    }

    final class ChatResult {
        public String text = "";
        public String finishReason = "";
        public boolean streamed;
    }

    interface StreamCallback {
        void onDelta(String chunk);
    }

    ProviderProtocol protocol();

    boolean supportsModelDiscovery(ApiServerConfig server);

    TestResult testConnection(ApiServerConfig server,
                              String apiKey,
                              HttpTransport transport,
                              CredentialVault vault);

    List<ModelEntry> discoverModels(ApiServerConfig server,
                                    String apiKey,
                                    HttpTransport transport,
                                    CredentialVault vault) throws ProviderError;

    void testModel(ApiServerConfig server,
                   ModelEntry model,
                   String apiKey,
                   HttpTransport transport,
                   CredentialVault vault) throws ProviderError;

    ChatResult sendChat(ApiServerConfig server,
                        ModelEntry model,
                        String apiKey,
                        ContextAdapter.AdaptedContext context,
                        boolean requestStreaming,
                        StreamCallback callback,
                        AtomicBoolean cancelled,
                        HttpTransport transport,
                        CredentialVault vault) throws ProviderError;
}
