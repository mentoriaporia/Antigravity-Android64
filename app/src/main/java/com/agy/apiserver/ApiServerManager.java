package com.agy.apiserver;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.WebView;

import com.agy.core.CoreRuntimeState;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Central coordinator for the AntiGravity Multi-Provider APIServer subsystem.
 * Owns CredentialVault, ApiServerStore, ConversationStore, ProviderAdapterRegistry,
 * ChatOrchestrator, async execution, and WebView event dispatching.
 *
 * Security invariant: API keys NEVER leave native memory in plaintext to JS/WebView/logs.
 */
public final class ApiServerManager {

    private static final String TAG = "ApiServerManager";
    private static volatile ApiServerManager instance;

    private final Context appContext;
    private final CredentialVault vault;
    private final ApiServerStore serverStore;
    private final ConversationStore conversationStore;
    private final ProviderAdapterRegistry registry;
    private final HttpTransport transport;
    private final ChatOrchestrator orchestrator;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ConcurrentHashMap<String, AtomicBoolean> activeRequests = new ConcurrentHashMap<>();

    private WeakReference<WebView> webViewRef = new WeakReference<>(null);

    public static ApiServerManager getInstance(Context context) {
        if (instance == null) {
            synchronized (ApiServerManager.class) {
                if (instance == null) {
                    instance = new ApiServerManager(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private ApiServerManager(Context appContext) {
        this.appContext = appContext;
        this.vault = new CredentialVault(appContext);
        this.serverStore = new ApiServerStore(appContext);
        this.conversationStore = new ConversationStore(appContext);
        this.registry = new ProviderAdapterRegistry();
        this.transport = new DefaultHttpTransport();
        this.orchestrator = new ChatOrchestrator(
                serverStore,
                vault,
                conversationStore,
                registry,
                transport,
                buildNativeResponder());
    }

    private ChatOrchestrator.NativeGeminiResponder buildNativeResponder() {
        return (nativeModelRef, context, callback, cancelled) -> {
            // If the user has an enabled Gemini REST server configured in APIServer and the vendor
            // binary is not active, be honest instead of silently pretending it is the vendor binary.
            if (!CoreRuntimeState.nativeBinaryRunning) {
                throw new ProviderError(
                        ProviderError.Code.SERVER_UNAVAILABLE,
                        0,
                        "O núcleo nativo Gemini não está ativo neste pacote. Adicione uma chave Gemini ou outro provedor em Configurações → APIServer e selecione o modelo no seletor do chat.",
                        true);
            }
            throw new ProviderError(
                    ProviderError.Code.SERVER_UNAVAILABLE,
                    0,
                    "Use o fluxo nativo Gemini para modelos nativos quando o motor local estiver ativo.",
                    true);
        };
    }

    public void attachWebView(WebView webView) {
        this.webViewRef = new WeakReference<>(webView);
    }

    public void detachWebView(WebView webView) {
        WebView cur = this.webViewRef.get();
        if (cur == null || cur == webView) {
            this.webViewRef = new WeakReference<>(null);
        }
    }

    public ApiServerStore getServerStore() {
        return serverStore;
    }

    public CredentialVault getVault() {
        return vault;
    }

    public ConversationStore getConversationStore() {
        return conversationStore;
    }

    public String detectProviderJson(String apiKey, String baseUrlHint) {
        try {
            return ProviderDetector.detect(apiKey, baseUrlHint).toJson().toString();
        } catch (Exception e) {
            return "{\"providerId\":\"custom\",\"displayName\":\"Servidor Personalizado\",\"confidence\":\"unknown\"}";
        }
    }

    /**
     * Returns full UI state JSON containing servers (with masked keys only, never raw keys),
     * enabled selector models, active model ref, fallback settings, and native engine status.
     */
    public String getStateJson() {
        try {
            JSONObject root = new JSONObject();
            root.put("activeModelRef", serverStore.getActiveModelRef());
            root.put("autoFallbackEnabled", serverStore.isAutoFallbackEnabled());
            root.put("nativeBinaryRunning", CoreRuntimeState.nativeBinaryRunning);

            JSONArray fb = new JSONArray();
            for (String ref : serverStore.getFallbackOrder()) {
                fb.put(ref);
            }
            root.put("fallbackOrder", fb);

            JSONArray serversArr = new JSONArray();
            for (ApiServerConfig s : serverStore.listServers()) {
                JSONObject sj = s.toJson();
                sj.put("hasApiKey", vault.hasKey(s.id));
                sj.put("maskedApiKey", vault.getMaskedKey(s.id));
                serversArr.put(sj);
            }
            root.put("servers", serversArr);

            JSONArray selectorArr = new JSONArray();
            // Always keep native AntiGravity Gemini option available in the selector
            JSONObject nativeOpt = new JSONObject();
            nativeOpt.put("ref", ApiServerStore.NATIVE_GEMINI_DEFAULT);
            nativeOpt.put("isNative", true);
            nativeOpt.put("providerId", "gemini_native");
            nativeOpt.put("serverId", "native");
            nativeOpt.put("serverName", "AntiGravity Nativo");
            nativeOpt.put("modelId", "gemini-4-carbon");
            nativeOpt.put("displayName", "Gemini (Nativo AntiGravity)");
            nativeOpt.put("status", CoreRuntimeState.nativeBinaryRunning ? "connected" : "unavailable");
            selectorArr.put(nativeOpt);

            for (ApiServerStore.ResolvedModel rm : serverStore.listEnabledSelectorModels()) {
                JSONObject item = new JSONObject();
                item.put("ref", rm.model.id);
                item.put("isNative", false);
                item.put("providerId", rm.server.providerId);
                item.put("protocol", rm.server.protocol.id);
                item.put("serverId", rm.server.id);
                item.put("serverName", rm.server.name);
                item.put("modelId", rm.model.modelId);
                item.put("displayName", rm.model.displayName);
                item.put("tested", rm.model.tested);
                item.put("accessible", rm.model.accessible.id);
                item.put("capabilities", rm.model.capabilities.toJson());
                selectorArr.put(item);
            }
            root.put("selectorModels", selectorArr);
            return root.toString();
        } catch (Exception e) {
            Log.e(TAG, "getStateJson failed: " + e.getMessage());
            return "{\"servers\":[],\"selectorModels\":[],\"activeModelRef\":\"native::gemini-4-carbon\",\"autoFallbackEnabled\":false,\"fallbackOrder\":[]}";
        }
    }

    public String saveServerJson(String payloadJson) {
        try {
            JSONObject in = new JSONObject(payloadJson);
            String existingId = in.optString("id", "").trim();
            boolean isNew = existingId.isEmpty();
            ApiServerConfig existing = isNew ? null : serverStore.getServer(existingId);

            ApiServerConfig cfg = existing != null ? existing.copy() : new ApiServerConfig();
            cfg.id = isNew ? ("srv_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10)) : existingId;

            String newKey = in.has("apiKey") ? in.optString("apiKey", "") : null;
            boolean clearKey = in.optBoolean("clearApiKey", false);

            // Auto-fill defaults from local offline detection when simplified flow supplies only key/baseUrl
            String baseUrlInput = in.optString("baseUrl", cfg.baseUrl).trim();
            if ((baseUrlInput.isEmpty() || isNew) && newKey != null && !newKey.trim().isEmpty()) {
                ProviderDetector.DetectionResult det = ProviderDetector.detect(newKey, baseUrlInput);
                if (in.optString("providerId", "").isEmpty()) {
                    cfg.providerId = det.providerId;
                }
                if (in.optString("protocol", "").isEmpty()) {
                    cfg.protocol = det.protocol;
                }
                if (baseUrlInput.isEmpty() && !det.baseUrl.isEmpty()) {
                    baseUrlInput = det.baseUrl;
                }
                if (in.optString("authType", "").isEmpty()) {
                    cfg.authType = det.authType;
                    cfg.authHeaderName = det.authHeaderName;
                }
                if (in.optString("chatEndpoint", "").isEmpty() && !det.chatEndpoint.isEmpty()) {
                    cfg.chatEndpoint = det.chatEndpoint;
                }
                if (in.optString("modelsEndpoint", "").isEmpty() && !det.modelsEndpoint.isEmpty()) {
                    cfg.modelsEndpoint = det.modelsEndpoint;
                }
                if (in.optString("name", "").trim().isEmpty()) {
                    cfg.name = det.suggestedName;
                }
                if (!in.has("customHeaders") && det.defaultHeaders != null && !det.defaultHeaders.isEmpty()) {
                    cfg.customHeaders.putAll(det.defaultHeaders);
                }
            }

            if (in.has("name") && !in.optString("name", "").trim().isEmpty()) {
                cfg.name = in.optString("name", "").trim();
            }
            if (cfg.name.isEmpty()) {
                cfg.name = "Servidor " + cfg.id.substring(4, Math.min(8, cfg.id.length()));
            }
            if (in.has("providerId") && !in.optString("providerId", "").trim().isEmpty()) {
                cfg.providerId = in.optString("providerId", "custom").trim();
            }
            if (in.has("protocol") && !in.optString("protocol", "").trim().isEmpty()) {
                cfg.protocol = ProviderProtocol.fromId(in.optString("protocol"));
            }
            cfg.baseUrl = baseUrlInput;
            if (in.has("chatEndpoint")) cfg.chatEndpoint = in.optString("chatEndpoint", "").trim();
            if (in.has("modelsEndpoint")) cfg.modelsEndpoint = in.optString("modelsEndpoint", "").trim();
            if (in.has("authType") && !in.optString("authType", "").trim().isEmpty()) {
                cfg.authType = AuthType.fromId(in.optString("authType"));
            }
            if (in.has("authHeaderName")) cfg.authHeaderName = in.optString("authHeaderName", "Authorization").trim();
            if (in.has("authQueryParam")) cfg.authQueryParam = in.optString("authQueryParam", "key").trim();
            if (in.has("enabled")) cfg.enabled = in.optBoolean("enabled", true);
            if (in.has("allowLocalHttp")) cfg.allowLocalHttp = in.optBoolean("allowLocalHttp", false);

            if (in.has("customHeaders")) {
                cfg.customHeaders = new LinkedHashMap<>();
                JSONObject hdrs = in.optJSONObject("customHeaders");
                if (hdrs != null) {
                    java.util.Iterator<String> it = hdrs.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        if (k != null && !k.trim().isEmpty()) {
                            cfg.customHeaders.put(k.trim(), hdrs.optString(k, ""));
                        }
                    }
                }
            }

            // Validate URL security before saving (rejects remote http://, allows localhost http only with explicit opt-in)
            if (!cfg.baseUrl.isEmpty()) {
                DefaultHttpTransport.validateUrlSecurity(cfg.baseUrl, cfg.allowLocalHttp);
            }

            if (clearKey) {
                vault.removeKey(cfg.id);
            } else if (newKey != null && !newKey.trim().isEmpty()) {
                vault.putKey(cfg.id, newKey.trim());
            }

            if (cfg.baseUrl.isEmpty() || (cfg.authType != AuthType.NONE && !vault.hasKey(cfg.id))) {
                cfg.status = ServerStatus.UNCONFIGURED;
                cfg.statusMessage = cfg.baseUrl.isEmpty()
                        ? "Informe a URL-base do servidor."
                        : "Informe a chave de API do servidor.";
            } else {
                cfg.status = ServerStatus.PENDING_TEST;
                cfg.statusMessage = "Configuração salva. Aguardando teste de conexão.";
            }

            serverStore.upsertServer(cfg);
            emitStateUpdated();

            JSONObject resp = new JSONObject();
            resp.put("ok", true);
            resp.put("serverId", cfg.id);
            resp.put("state", new JSONObject(getStateJson()));
            return resp.toString();
        } catch (ProviderError pe) {
            return errorJson(pe.userMessage);
        } catch (Exception e) {
            return errorJson(vault.redactSecrets(e.getMessage() != null ? e.getMessage() : "Erro ao salvar servidor."));
        }
    }

    public String deleteServerJson(String serverId) {
        try {
            // 1. Wipe stored credentials immediately
            vault.removeKey(serverId);
            // 2. Remove server and sanitize active/fallback model references (conversations remain intact!)
            boolean removed = serverStore.deleteServer(serverId);
            emitStateUpdated();
            JSONObject resp = new JSONObject();
            resp.put("ok", removed);
            resp.put("state", new JSONObject(getStateJson()));
            return resp.toString();
        } catch (Exception e) {
            return errorJson("Erro ao remover servidor: " + vault.redactSecrets(String.valueOf(e.getMessage())));
        }
    }

    public String toggleServerJson(String serverId, boolean enabled) {
        try {
            ApiServerConfig cfg = serverStore.getServer(serverId);
            if (cfg == null) return errorJson("Servidor não encontrado.");
            cfg.enabled = enabled;
            serverStore.upsertServer(cfg);
            emitStateUpdated();
            JSONObject resp = new JSONObject();
            resp.put("ok", true);
            resp.put("state", new JSONObject(getStateJson()));
            return resp.toString();
        } catch (Exception e) {
            return errorJson("Erro ao alterar estado do servidor.");
        }
    }

    public void testServerAsync(final String serverId, final String requestId) {
        executor.execute(() -> {
            JSONObject event = new JSONObject();
            try {
                event.put("type", "server_test_result");
                event.put("requestId", requestId != null ? requestId : "");
                event.put("serverId", serverId);

                ApiServerConfig cfg = serverStore.getServer(serverId);
                if (cfg == null) {
                    event.put("ok", false);
                    event.put("message", "Servidor não encontrado.");
                    emitEvent(event);
                    return;
                }
                String apiKey = vault.getKey(serverId);
                ProviderAdapter adapter = registry.get(cfg.protocol);
                ProviderAdapter.TestResult result = adapter.testConnection(cfg, apiKey, transport, vault);

                cfg.status = result.status;
                cfg.statusMessage = result.message;
                cfg.lastTestedAt = System.currentTimeMillis();
                if (result.discoveredModels != null && !result.discoveredModels.isEmpty()) {
                    mergeDiscoveredModelsPreservingManual(cfg, result.discoveredModels);
                }
                serverStore.upsertServer(cfg);

                event.put("ok", result.connectivityOk && result.authOk);
                event.put("status", result.status.id);
                event.put("statusLabel", result.status.label);
                event.put("message", result.message);
                event.put("discoveredCount", result.discoveredCount);
                event.put("discoverySupported", result.discoverySupported);
                event.put("state", new JSONObject(getStateJson()));
                emitEvent(event);
                emitStateUpdated();
            } catch (Exception e) {
                try {
                    event.put("ok", false);
                    event.put("message", vault.redactSecrets(String.valueOf(e.getMessage())));
                    emitEvent(event);
                } catch (JSONException ignored) {
                }
            }
        });
    }

    public void discoverModelsAsync(final String serverId, final String requestId) {
        executor.execute(() -> {
            JSONObject event = new JSONObject();
            try {
                event.put("type", "models_discovered");
                event.put("requestId", requestId != null ? requestId : "");
                event.put("serverId", serverId);

                ApiServerConfig cfg = serverStore.getServer(serverId);
                if (cfg == null) {
                    event.put("ok", false);
                    event.put("message", "Servidor não encontrado.");
                    emitEvent(event);
                    return;
                }
                ProviderAdapter adapter = registry.get(cfg.protocol);
                if (!adapter.supportsModelDiscovery(cfg)) {
                    cfg.status = ServerStatus.DISCOVERY_UNSUPPORTED;
                    cfg.statusMessage = "Este provedor/endpoint não suporta descoberta automática. Cadastre os modelos manualmente.";
                    serverStore.upsertServer(cfg);
                    event.put("ok", false);
                    event.put("discoverySupported", false);
                    event.put("message", cfg.statusMessage);
                    event.put("state", new JSONObject(getStateJson()));
                    emitEvent(event);
                    emitStateUpdated();
                    return;
                }
                String apiKey = vault.getKey(serverId);
                List<ModelEntry> discovered = adapter.discoverModels(cfg, apiKey, transport, vault);
                mergeDiscoveredModelsPreservingManual(cfg, discovered);
                cfg.lastTestedAt = System.currentTimeMillis();
                cfg.status = discovered.isEmpty() ? ServerStatus.CONNECTED_NO_MODELS : ServerStatus.CONNECTED;
                cfg.statusMessage = discovered.isEmpty()
                        ? "Conectado, mas nenhum modelo foi identificado automaticamente."
                        : "Descoberta concluída (" + discovered.size() + " modelos encontrados; edições manuais preservadas).";
                serverStore.upsertServer(cfg);

                event.put("ok", true);
                event.put("discoveredCount", discovered.size());
                event.put("message", cfg.statusMessage);
                event.put("state", new JSONObject(getStateJson()));
                emitEvent(event);
                emitStateUpdated();
            } catch (ProviderError pe) {
                try {
                    ApiServerConfig cfg = serverStore.getServer(serverId);
                    if (cfg != null) {
                        cfg.status = OpenAiCompatibleAdapter.mapErrorToStatus(pe);
                        cfg.statusMessage = pe.userMessage;
                        serverStore.upsertServer(cfg);
                    }
                    event.put("ok", false);
                    event.put("message", pe.userMessage);
                    event.put("state", new JSONObject(getStateJson()));
                    emitEvent(event);
                    emitStateUpdated();
                } catch (Exception ignored) {
                }
            } catch (Exception e) {
                try {
                    event.put("ok", false);
                    event.put("message", vault.redactSecrets(String.valueOf(e.getMessage())));
                    emitEvent(event);
                } catch (JSONException ignored) {
                }
            }
        });
    }

    /**
     * Merges freshly discovered models into {@code cfg.models} WITHOUT overwriting
     * manually registered models, manual display names, manual capability edits, or enabled flags.
     */
    public static void mergeDiscoveredModelsPreservingManual(ApiServerConfig cfg, List<ModelEntry> discovered) {
        Map<String, ModelEntry> existingByModelId = new LinkedHashMap<>();
        for (ModelEntry m : cfg.models) {
            existingByModelId.put(m.modelId, m);
        }
        for (ModelEntry fresh : discovered) {
            ModelEntry prev = existingByModelId.get(fresh.modelId);
            if (prev == null) {
                fresh.serverId = cfg.id;
                fresh.id = ModelEntry.compositeId(cfg.id, fresh.modelId);
                existingByModelId.put(fresh.modelId, fresh);
            } else {
                prev.discovered = true;
                prev.unavailable = false;
                if (!prev.manualOverride) {
                    if (fresh.displayName != null && !fresh.displayName.isEmpty()) {
                        prev.displayName = fresh.displayName;
                    }
                    if (prev.capabilities == null) {
                        prev.capabilities = fresh.capabilities;
                    } else if (fresh.capabilities != null) {
                        mergeCapabilitiesOnlyWhereUnknown(prev.capabilities, fresh.capabilities);
                    }
                }
            }
        }
        cfg.models = new ArrayList<>(existingByModelId.values());
    }

    private static void mergeCapabilitiesOnlyWhereUnknown(ModelCapabilities target, ModelCapabilities fresh) {
        if (target.text == ModelCapabilities.State.UNKNOWN) target.text = fresh.text;
        if (target.streaming == ModelCapabilities.State.UNKNOWN) target.streaming = fresh.streaming;
        if (target.imageInput == ModelCapabilities.State.UNKNOWN) target.imageInput = fresh.imageInput;
        if (target.imageAnalysis == ModelCapabilities.State.UNKNOWN) target.imageAnalysis = fresh.imageAnalysis;
        if (target.files == ModelCapabilities.State.UNKNOWN) target.files = fresh.files;
        if (target.toolCalls == ModelCapabilities.State.UNKNOWN) target.toolCalls = fresh.toolCalls;
        if (target.functionCalling == ModelCapabilities.State.UNKNOWN) target.functionCalling = fresh.functionCalling;
        if (target.structuredOutputs == ModelCapabilities.State.UNKNOWN) target.structuredOutputs = fresh.structuredOutputs;
        if (target.contextWindow <= 0 && fresh.contextWindow > 0) target.contextWindow = fresh.contextWindow;
    }

    public String upsertModelJson(String serverId, String modelJson) {
        try {
            ApiServerConfig cfg = serverStore.getServer(serverId);
            if (cfg == null) return errorJson("Servidor não encontrado.");
            JSONObject jo = new JSONObject(modelJson);
            String modelId = jo.optString("modelId", "").trim();
            if (modelId.isEmpty()) return errorJson("Informe o ID do modelo.");

            ModelEntry existing = cfg.findModel(modelId);
            ModelEntry entry = existing != null ? existing : new ModelEntry();
            entry.serverId = cfg.id;
            entry.modelId = modelId;
            entry.id = ModelEntry.compositeId(cfg.id, modelId);
            entry.displayName = jo.optString("displayName", modelId).trim();
            if (entry.displayName.isEmpty()) entry.displayName = modelId;
            entry.registered = true;
            entry.manualOverride = true;
            if (jo.has("enabled")) entry.enabled = jo.optBoolean("enabled", entry.enabled);
            if (jo.has("capabilities")) {
                entry.capabilities = ModelCapabilities.fromJson(jo.optJSONObject("capabilities"));
            }
            if (existing == null) {
                cfg.models.add(entry);
            }
            serverStore.upsertServer(cfg);
            emitStateUpdated();
            JSONObject resp = new JSONObject();
            resp.put("ok", true);
            resp.put("state", new JSONObject(getStateJson()));
            return resp.toString();
        } catch (Exception e) {
            return errorJson("Erro ao salvar modelo: " + e.getMessage());
        }
    }

    public String toggleModelJson(String serverId, String modelId, boolean enabled) {
        try {
            ApiServerConfig cfg = serverStore.getServer(serverId);
            if (cfg == null) return errorJson("Servidor não encontrado.");
            ModelEntry m = cfg.findModel(modelId);
            if (m == null) return errorJson("Modelo não encontrado.");
            m.enabled = enabled;
            serverStore.upsertServer(cfg);
            emitStateUpdated();
            JSONObject resp = new JSONObject();
            resp.put("ok", true);
            resp.put("state", new JSONObject(getStateJson()));
            return resp.toString();
        } catch (Exception e) {
            return errorJson("Erro ao atualizar modelo.");
        }
    }

    public String deleteModelJson(String serverId, String modelId) {
        try {
            ApiServerConfig cfg = serverStore.getServer(serverId);
            if (cfg == null) return errorJson("Servidor não encontrado.");
            List<ModelEntry> kept = new ArrayList<>();
            for (ModelEntry m : cfg.models) {
                if (!modelId.equals(m.modelId) && !modelId.equals(m.id)) {
                    kept.add(m);
                }
            }
            cfg.models = kept;
            serverStore.upsertServer(cfg);
            emitStateUpdated();
            JSONObject resp = new JSONObject();
            resp.put("ok", true);
            resp.put("state", new JSONObject(getStateJson()));
            return resp.toString();
        } catch (Exception e) {
            return errorJson("Erro ao remover modelo.");
        }
    }

    public void testModelAsync(final String serverId, final String modelId, final String requestId) {
        executor.execute(() -> {
            JSONObject event = new JSONObject();
            try {
                event.put("type", "model_test_result");
                event.put("requestId", requestId != null ? requestId : "");
                event.put("serverId", serverId);
                event.put("modelId", modelId);

                ApiServerConfig cfg = serverStore.getServer(serverId);
                if (cfg == null) {
                    event.put("ok", false);
                    event.put("message", "Servidor não encontrado.");
                    emitEvent(event);
                    return;
                }
                ModelEntry model = cfg.findModel(modelId);
                if (model == null) {
                    event.put("ok", false);
                    event.put("message", "Modelo não encontrado.");
                    emitEvent(event);
                    return;
                }
                String apiKey = vault.getKey(serverId);
                ProviderAdapter adapter = registry.get(cfg.protocol);
                try {
                    adapter.testModel(cfg, model, apiKey, transport, vault);
                    model.tested = true;
                    model.accessible = ModelCapabilities.State.SUPPORTED;
                    model.unavailable = false;
                    model.lastError = "";
                    model.lastTestedAt = System.currentTimeMillis();
                    model.capabilities.text = ModelCapabilities.State.SUPPORTED;
                    serverStore.upsertServer(cfg);

                    event.put("ok", true);
                    event.put("message", "Modelo '" + model.displayName + "' testado e acessível.");
                    event.put("state", new JSONObject(getStateJson()));
                } catch (ProviderError pe) {
                    model.tested = true;
                    model.accessible = ModelCapabilities.State.UNSUPPORTED;
                    model.unavailable = (pe.code == ProviderError.Code.MODEL_NOT_FOUND);
                    model.lastError = pe.userMessage;
                    model.lastTestedAt = System.currentTimeMillis();
                    serverStore.upsertServer(cfg);

                    event.put("ok", false);
                    event.put("message", pe.userMessage);
                    event.put("state", new JSONObject(getStateJson()));
                }
                emitEvent(event);
                emitStateUpdated();
            } catch (Exception e) {
                try {
                    event.put("ok", false);
                    event.put("message", vault.redactSecrets(String.valueOf(e.getMessage())));
                    emitEvent(event);
                } catch (JSONException ignored) {
                }
            }
        });
    }

    public String setActiveModelJson(String modelRef, String conversationId) {
        try {
            serverStore.setActiveModelRef(modelRef);
            if (conversationId != null && !conversationId.trim().isEmpty()) {
                conversationStore.updateModelSelection(conversationId.trim(), serverStore.getActiveModelRef());
            }
            emitStateUpdated();
            JSONObject resp = new JSONObject();
            resp.put("ok", true);
            resp.put("activeModelRef", serverStore.getActiveModelRef());
            resp.put("state", new JSONObject(getStateJson()));
            return resp.toString();
        } catch (Exception e) {
            return errorJson("Erro ao selecionar modelo.");
        }
    }

    public String setFallbackSettingsJson(boolean enabled, String orderJson) {
        try {
            List<String> order = new ArrayList<>();
            if (orderJson != null && !orderJson.trim().isEmpty()) {
                JSONArray arr = new JSONArray(orderJson);
                for (int i = 0; i < arr.length(); i++) {
                    String s = arr.optString(i, "").trim();
                    if (!s.isEmpty()) order.add(s);
                }
            }
            serverStore.setFallbackSettings(enabled, order);
            emitStateUpdated();
            JSONObject resp = new JSONObject();
            resp.put("ok", true);
            resp.put("state", new JSONObject(getStateJson()));
            return resp.toString();
        } catch (Exception e) {
            return errorJson("Erro ao salvar configuração de fallback.");
        }
    }

    // --------------------------------------------------------- Conversations & Chat

    public String listConversationsJson() {
        try {
            JSONArray arr = new JSONArray();
            for (ConversationStore.Conversation c : conversationStore.listConversations()) {
                JSONObject item = new JSONObject();
                item.put("id", c.id);
                item.put("title", c.title);
                item.put("lastModelRef", c.lastModelRef);
                item.put("messageCount", c.messages.size());
                item.put("updatedAt", c.updatedAt);
                arr.put(item);
            }
            return arr.toString();
        } catch (Exception e) {
            return "[]";
        }
    }

    public String createConversationJson(String title, String systemInstruction, String initialModelRef) {
        try {
            ConversationStore.Conversation c = conversationStore.createConversation(
                    title, systemInstruction, initialModelRef != null ? initialModelRef : serverStore.getActiveModelRef());
            return c.toJson().toString();
        } catch (Exception e) {
            return errorJson("Erro ao criar conversa.");
        }
    }

    public String getConversationJson(String conversationId) {
        try {
            ConversationStore.Conversation c = conversationStore.getConversation(conversationId);
            if (c == null) return "{\"error\":\"not_found\"}";
            return c.toJson().toString();
        } catch (Exception e) {
            return errorJson("Erro ao carregar conversa.");
        }
    }

    public String deleteConversationJson(String conversationId) {
        try {
            boolean ok = conversationStore.deleteConversation(conversationId);
            JSONObject o = new JSONObject();
            o.put("ok", ok);
            return o.toString();
        } catch (Exception e) {
            return errorJson("Erro ao excluir conversa.");
        }
    }

    public String updateSystemInstructionJson(String conversationId, String systemInstruction) {
        try {
            conversationStore.updateSystemInstruction(conversationId, systemInstruction);
            JSONObject o = new JSONObject();
            o.put("ok", true);
            return o.toString();
        } catch (Exception e) {
            return errorJson("Erro ao atualizar instrução de sistema.");
        }
    }

    public String sendChatMessageAsync(String payloadJson) {
        try {
            JSONObject req = new JSONObject(payloadJson);
            String conversationId = req.optString("conversationId", "");
            String modelRef = req.optString("modelRef", serverStore.getActiveModelRef());
            String text = req.optString("text", "");
            boolean retry = req.optBoolean("retry", false);
            boolean stream = req.optBoolean("stream", true);
            String clientReqId = req.optString("requestId", "req_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10));

            List<NeutralMessage.Attachment> attachments = new ArrayList<>();
            JSONArray attArr = req.optJSONArray("attachments");
            if (attArr != null) {
                for (int i = 0; i < attArr.length(); i++) {
                    JSONObject ao = attArr.optJSONObject(i);
                    if (ao != null) attachments.add(NeutralMessage.Attachment.fromJson(ao));
                }
            }

            AtomicBoolean cancelled = new AtomicBoolean(false);
            activeRequests.put(clientReqId, cancelled);

            executor.execute(() -> {
                try {
                    ChatOrchestrator.SendOutcome out = orchestrator.sendTurn(
                            conversationId, modelRef, text, attachments, retry, stream, cancelled,
                            new ChatOrchestrator.Listener() {
                                @Override
                                public void onContextWarning(String convId, String warningMessage) {
                                    emitSimple("chat_context_warning", clientReqId, convId, "warning", warningMessage);
                                }

                                @Override
                                public void onFallbackNotice(String convId, String fromRef, String toRef, String reason) {
                                    try {
                                        JSONObject ev = new JSONObject();
                                        ev.put("type", "chat_fallback_notice");
                                        ev.put("requestId", clientReqId);
                                        ev.put("conversationId", convId);
                                        ev.put("fromModelRef", fromRef);
                                        ev.put("toModelRef", toRef);
                                        ev.put("reason", reason);
                                        emitEvent(ev);
                                    } catch (JSONException ignored) {
                                    }
                                }

                                @Override
                                public void onStreamDelta(String convId, String reqId, String delta) {
                                    emitSimple("chat_delta", clientReqId, convId, "delta", delta);
                                }
                            });

                    JSONObject done = new JSONObject();
                    done.put("type", "chat_done");
                    done.put("requestId", clientReqId);
                    done.put("conversationId", out.conversationId);
                    done.put("success", out.success);
                    done.put("requestedModelRef", out.requestedModelRef);
                    done.put("answeredModelRef", out.answeredModelRef);
                    done.put("answeredModelDisplayName", out.answeredModelDisplayName);
                    done.put("answeredProviderId", out.answeredProviderId);
                    done.put("answeredServerName", out.answeredServerName);
                    done.put("usedFallback", out.usedFallback);
                    done.put("contextWarning", out.contextWarning);
                    if (out.assistantMessage != null) {
                        done.put("assistantMessage", out.assistantMessage.toJson());
                    }
                    if (out.error != null) {
                        done.put("error", out.error.toJson());
                    }
                    ConversationStore.Conversation latest = conversationStore.getConversation(out.conversationId);
                    if (latest != null) {
                        done.put("conversation", latest.toJson());
                    }
                    emitEvent(done);
                } catch (Exception e) {
                    try {
                        JSONObject err = new JSONObject();
                        err.put("type", "chat_done");
                        err.put("requestId", clientReqId);
                        err.put("conversationId", conversationId);
                        err.put("success", false);
                        JSONObject errObj = new JSONObject();
                        errObj.put("code", "network_error");
                        errObj.put("message", vault.redactSecrets(String.valueOf(e.getMessage())));
                        errObj.put("retryableWithAnotherModel", true);
                        err.put("error", errObj);
                        emitEvent(err);
                    } catch (JSONException ignored) {
                    }
                } finally {
                    activeRequests.remove(clientReqId);
                }
            });

            JSONObject ack = new JSONObject();
            ack.put("ok", true);
            ack.put("requestId", clientReqId);
            return ack.toString();
        } catch (Exception e) {
            return errorJson("Requisição de chat inválida.");
        }
    }

    public boolean cancelChatRequest(String requestId) {
        AtomicBoolean flag = requestId != null ? activeRequests.get(requestId) : null;
        if (flag != null) {
            flag.set(true);
            return true;
        }
        return false;
    }

    private void emitStateUpdated() {
        try {
            JSONObject ev = new JSONObject();
            ev.put("type", "state_updated");
            ev.put("state", new JSONObject(getStateJson()));
            emitEvent(ev);
        } catch (Exception ignored) {
        }
    }

    private void emitSimple(String type, String requestId, String convId, String key, String value) {
        try {
            JSONObject ev = new JSONObject();
            ev.put("type", type);
            ev.put("requestId", requestId);
            ev.put("conversationId", convId);
            ev.put(key, value);
            emitEvent(ev);
        } catch (JSONException ignored) {
        }
    }

    private void emitEvent(final JSONObject event) {
        final WebView wv = webViewRef.get();
        if (wv == null) return;
        final String jsPayload = JSONObject.quote(event.toString());
        mainHandler.post(() -> {
            try {
                wv.evaluateJavascript(
                        "window.__agOnApiServerEvent && window.__agOnApiServerEvent(JSON.parse(" + jsPayload + "));",
                        null);
            } catch (Throwable ignored) {
            }
        });
    }

    private static String errorJson(String message) {
        try {
            JSONObject o = new JSONObject();
            o.put("ok", false);
            o.put("error", message != null ? message : "Erro desconhecido");
            return o.toString();
        } catch (JSONException e) {
            return "{\"ok\":false,\"error\":\"Erro desconhecido\"}";
        }
    }
}
