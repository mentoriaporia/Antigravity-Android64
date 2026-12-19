package com.agy.apiserver;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Multi-provider chat orchestrator implementing:
 *  - MODEL_SWITCH_WITH_CONTEXT_PRESERVATION across Gemini and external servers
 *  - Non-destructive error handling (user messages & history are NEVER wiped or duplicated)
 *  - Explicit opt-in ordered fallback (disabled by default, cycle-safe, reports answering model)
 */
public final class ChatOrchestrator {

    public interface Listener {
        void onContextWarning(String conversationId, String warningMessage);
        void onFallbackNotice(String conversationId, String fromModelRef, String toModelRef, String reason);
        void onStreamDelta(String conversationId, String requestId, String delta);
    }

    public interface NativeGeminiResponder {
        ProviderAdapter.ChatResult respond(String nativeModelRef,
                                           ContextAdapter.AdaptedContext context,
                                           ProviderAdapter.StreamCallback callback,
                                           AtomicBoolean cancelled) throws ProviderError;
    }

    public static final class SendOutcome {
        public String conversationId = "";
        public String requestId = "";
        public boolean success;
        public String requestedModelRef = "";
        public String answeredModelRef = "";
        public String answeredModelDisplayName = "";
        public String answeredProviderId = "";
        public String answeredServerName = "";
        public boolean usedFallback;
        public String contextWarning = "";
        public NeutralMessage assistantMessage;
        public ProviderError error;
        public List<String> attemptedModels = new ArrayList<>();
    }

    private final ApiServerStore serverStore;
    private final CredentialVault vault;
    private final ConversationStore conversationStore;
    private final ProviderAdapterRegistry registry;
    private final HttpTransport transport;
    private final NativeGeminiResponder nativeResponder;

    public ChatOrchestrator(ApiServerStore serverStore,
                            CredentialVault vault,
                            ConversationStore conversationStore,
                            ProviderAdapterRegistry registry,
                            HttpTransport transport,
                            NativeGeminiResponder nativeResponder) {
        this.serverStore = serverStore;
        this.vault = vault;
        this.conversationStore = conversationStore;
        this.registry = registry;
        this.transport = transport;
        this.nativeResponder = nativeResponder;
    }

    /**
     * Sends a user turn (or retries the existing last user turn when {@code retryWithoutAppendingUser} is true)
     * in {@code conversationId} using {@code targetModelRef}.
     * Switching models mid-conversation preserves the exact same conversation ID, messages,
     * system instructions, attachments, and tool records.
     */
    public SendOutcome sendTurn(String conversationId,
                                String targetModelRef,
                                String userText,
                                List<NeutralMessage.Attachment> attachments,
                                boolean retryWithoutAppendingUser,
                                boolean requestStreaming,
                                AtomicBoolean cancelled,
                                Listener listener) throws IOException {
        SendOutcome outcome = new SendOutcome();
        outcome.requestId = "req_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);

        String effectiveModelRef = (targetModelRef != null && !targetModelRef.trim().isEmpty())
                ? targetModelRef.trim() : serverStore.getActiveModelRef();
        outcome.requestedModelRef = effectiveModelRef;

        ConversationStore.Conversation conv = conversationStore.getOrCreate(conversationId, effectiveModelRef);
        outcome.conversationId = conv.id;

        if (!retryWithoutAppendingUser) {
            NeutralMessage userMsg = new NeutralMessage();
            userMsg.id = "msg_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            userMsg.role = "user";
            userMsg.content = userText != null ? userText : "";
            userMsg.timestamp = System.currentTimeMillis();
            if (attachments != null) {
                userMsg.attachments.addAll(attachments);
            }
            conversationStore.appendMessage(conv.id, userMsg, effectiveModelRef);
        } else {
            conversationStore.updateModelSelection(conv.id, effectiveModelRef);
        }

        // Reload fresh snapshot including the preserved user message
        conv = conversationStore.getConversation(conv.id);

        List<String> candidateQueue = buildCandidateQueue(effectiveModelRef);
        ProviderError lastError = null;
        String previousFailedRef = null;

        for (int i = 0; i < candidateQueue.size(); i++) {
            String candidateRef = candidateQueue.get(i);
            if (cancelled != null && cancelled.get()) {
                lastError = new ProviderError(ProviderError.Code.CANCELLED, 0, "Requisição cancelada pelo usuário.", false);
                break;
            }
            if (i > 0 && listener != null && lastError != null) {
                listener.onFallbackNotice(conv.id, previousFailedRef, candidateRef, lastError.userMessage);
            }
            outcome.attemptedModels.add(candidateRef);

            try {
                AttemptSuccess hit = executeSingleModel(conv, candidateRef, requestStreaming, cancelled, listener, outcome.requestId);
                outcome.success = true;
                outcome.answeredModelRef = candidateRef;
                outcome.answeredModelDisplayName = hit.displayName;
                outcome.answeredProviderId = hit.providerId;
                outcome.answeredServerName = hit.serverName;
                outcome.usedFallback = (i > 0);
                outcome.contextWarning = hit.contextWarning;

                NeutralMessage assistantMsg = new NeutralMessage();
                assistantMsg.id = "msg_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
                assistantMsg.role = "assistant";
                assistantMsg.content = hit.result.text;
                assistantMsg.timestamp = System.currentTimeMillis();
                assistantMsg.providerId = hit.providerId;
                assistantMsg.serverId = hit.serverId;
                assistantMsg.modelId = hit.modelId;
                assistantMsg.modelDisplayName = hit.displayName;
                assistantMsg.contextWarning = hit.contextWarning;
                conversationStore.appendMessage(conv.id, assistantMsg, candidateRef);
                outcome.assistantMessage = assistantMsg;
                return outcome;
            } catch (ProviderError pe) {
                lastError = pe;
                previousFailedRef = candidateRef;
                if (!serverStore.isAutoFallbackEnabled() || !pe.retryableWithAnotherModel) {
                    break;
                }
            }
        }

        // Non-destructive failure: conversation and user turn remain 100% intact for manual model switch & retry.
        outcome.success = false;
        outcome.error = lastError != null
                ? lastError
                : new ProviderError(ProviderError.Code.SERVER_UNAVAILABLE, 0,
                        "Nenhum modelo disponível para concluir a requisição.", true);
        return outcome;
    }

    private List<String> buildCandidateQueue(String primaryRef) {
        Set<String> ordered = new LinkedHashSet<>();
        ordered.add(primaryRef);
        if (serverStore.isAutoFallbackEnabled()) {
            for (String ref : serverStore.getFallbackOrder()) {
                if (ref == null || ref.isEmpty() || ordered.contains(ref)) continue;
                if (ref.startsWith("native::")) {
                    ordered.add(ref);
                } else {
                    ApiServerStore.ResolvedModel rm = serverStore.resolveExternalModel(ref);
                    if (rm != null && rm.server.enabled && rm.model.enabled && !rm.model.unavailable) {
                        ordered.add(ref);
                    }
                }
            }
        }
        return new ArrayList<>(ordered);
    }

    private static final class AttemptSuccess {
        ProviderAdapter.ChatResult result;
        String providerId;
        String serverId;
        String serverName;
        String modelId;
        String displayName;
        String contextWarning;
    }

    private AttemptSuccess executeSingleModel(ConversationStore.Conversation conv,
                                              String modelRef,
                                              boolean requestStreaming,
                                              AtomicBoolean cancelled,
                                              Listener listener,
                                              String requestId) throws ProviderError {
        if (modelRef.startsWith("native::")) {
            ModelCapabilities nativeCaps = new ModelCapabilities();
            nativeCaps.text = ModelCapabilities.State.SUPPORTED;
            nativeCaps.streaming = ModelCapabilities.State.SUPPORTED;
            nativeCaps.imageInput = ModelCapabilities.State.SUPPORTED;
            nativeCaps.imageAnalysis = ModelCapabilities.State.SUPPORTED;
            nativeCaps.files = ModelCapabilities.State.SUPPORTED;
            nativeCaps.contextWindow = 128000;

            ContextAdapter.AdaptedContext adapted = ContextAdapter.prepare(conv, nativeCaps);
            if (!adapted.warningMessage.isEmpty() && listener != null) {
                listener.onContextWarning(conv.id, adapted.warningMessage);
            }
            if (nativeResponder == null) {
                throw new ProviderError(ProviderError.Code.SERVER_UNAVAILABLE, 0,
                        "O motor nativo Gemini local não está ativo neste pacote. Configure um servidor Gemini ou outro provedor em Configurações → APIServer.", true);
            }
            ProviderAdapter.ChatResult r = nativeResponder.respond(
                    modelRef,
                    adapted,
                    chunk -> {
                        if (listener != null) listener.onStreamDelta(conv.id, requestId, chunk);
                    },
                    cancelled);
            AttemptSuccess ok = new AttemptSuccess();
            ok.result = r;
            ok.providerId = "gemini_native";
            ok.serverId = "native";
            ok.serverName = "AntiGravity Nativo";
            ok.modelId = modelRef.substring("native::".length());
            ok.displayName = formatNativeModelName(ok.modelId);
            ok.contextWarning = adapted.warningMessage;
            return ok;
        }

        ApiServerStore.ResolvedModel resolved = serverStore.resolveExternalModel(modelRef);
        if (resolved == null) {
            throw new ProviderError(ProviderError.Code.MODEL_NOT_FOUND, 404,
                    "O modelo selecionado não está mais disponível ou seu servidor foi removido. Escolha outro modelo no seletor.", true);
        }
        if (!resolved.server.enabled) {
            throw new ProviderError(ProviderError.Code.SERVER_UNAVAILABLE, 0,
                    "O servidor '" + resolved.server.name + "' está desativado. Ative-o em Configurações → APIServer ou escolha outro modelo.", true);
        }
        if (!resolved.model.enabled || resolved.model.unavailable) {
            throw new ProviderError(ProviderError.Code.MODEL_NOT_FOUND, 0,
                    "O modelo '" + resolved.model.displayName + "' está desativado ou indisponível.", true);
        }

        String apiKey = "";
        if (resolved.server.authType != AuthType.NONE) {
            apiKey = vault.getKey(resolved.server.id);
            if (apiKey == null || apiKey.trim().isEmpty()) {
                throw new ProviderError(ProviderError.Code.INVALID_API_KEY, 401,
                        "Chave de API ausente para o servidor '" + resolved.server.name + "'. Configure em Configurações → APIServer.", true);
            }
        }

        ContextAdapter.AdaptedContext adapted = ContextAdapter.prepare(conv, resolved.model.capabilities);
        if (!adapted.warningMessage.isEmpty() && listener != null) {
            listener.onContextWarning(conv.id, adapted.warningMessage);
        }

        ProviderAdapter adapter = registry.get(resolved.server.protocol);
        ProviderAdapter.ChatResult result = adapter.sendChat(
                resolved.server,
                resolved.model,
                apiKey,
                adapted,
                requestStreaming,
                chunk -> {
                    if (listener != null) listener.onStreamDelta(conv.id, requestId, chunk);
                },
                cancelled != null ? cancelled : new AtomicBoolean(false),
                transport,
                vault);

        AttemptSuccess ok = new AttemptSuccess();
        ok.result = result;
        ok.providerId = resolved.server.providerId;
        ok.serverId = resolved.server.id;
        ok.serverName = resolved.server.name;
        ok.modelId = resolved.model.modelId;
        ok.displayName = resolved.model.displayName;
        ok.contextWarning = adapted.warningMessage;
        return ok;
    }

    public static String formatNativeModelName(String modelId) {
        if ("gemini-4-carbon".equals(modelId)) return "Gemini (Nativo AntiGravity)";
        if ("gemini-2.5-pro".equals(modelId)) return "Gemini 2.5 Pro (Nativo)";
        if ("gemini-2.5-flash".equals(modelId)) return "Gemini 2.5 Flash (Nativo)";
        return modelId;
    }
}
