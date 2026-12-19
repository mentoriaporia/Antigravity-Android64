package com.agy.apiserver;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Flexible Custom HTTP/REST adapter for non-standard AI gateways and self-hosted endpoints.
 * Supports arbitrary base URLs, custom chat/models endpoints, Bearer/Header/Query/None auth,
 * custom headers, and tolerant response parsing without assuming OpenAI schema.
 */
public final class CustomHttpAdapter implements ProviderAdapter {

    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 60_000;
    private static final int TEST_TIMEOUT_MS = 20_000;

    @Override
    public ProviderProtocol protocol() {
        return ProviderProtocol.CUSTOM_HTTP;
    }

    @Override
    public boolean supportsModelDiscovery(ApiServerConfig server) {
        return server.modelsEndpoint != null && !server.modelsEndpoint.trim().isEmpty();
    }

    @Override
    public TestResult testConnection(ApiServerConfig server,
                                     String apiKey,
                                     HttpTransport transport,
                                     CredentialVault vault) {
        TestResult res = new TestResult();
        if (server.baseUrl == null || server.baseUrl.trim().isEmpty()) {
            res.status = ServerStatus.UNCONFIGURED;
            res.message = "Informe a URL-base do servidor personalizado.";
            return res;
        }
        if (supportsModelDiscovery(server)) {
            try {
                List<ModelEntry> discovered = discoverModels(server, apiKey, transport, vault);
                res.connectivityOk = true;
                res.authOk = true;
                res.discoverySupported = true;
                res.discoveredModels = discovered;
                res.discoveredCount = discovered.size();
                if (discovered.isEmpty()) {
                    res.status = ServerStatus.CONNECTED_NO_MODELS;
                    res.message = "Endpoint de modelos respondeu com sucesso, mas sem modelos identificados.";
                } else {
                    res.status = ServerStatus.CONNECTED;
                    res.message = "Conectado com sucesso (" + discovered.size() + " modelos encontrados).";
                }
                return res;
            } catch (ProviderError pe) {
                res.status = OpenAiCompatibleAdapter.mapErrorToStatus(pe);
                res.message = pe.userMessage;
                return res;
            }
        }
        if (!server.models.isEmpty()) {
            try {
                testModel(server, server.models.get(0), apiKey, transport, vault);
                res.connectivityOk = true;
                res.authOk = true;
                res.discoverySupported = false;
                res.status = ServerStatus.CONNECTED;
                res.message = "Conectado via teste de modelo (descoberta automática não configurada).";
                return res;
            } catch (ProviderError pe) {
                res.status = OpenAiCompatibleAdapter.mapErrorToStatus(pe);
                res.message = pe.userMessage;
                return res;
            }
        }
        res.discoverySupported = false;
        res.status = ServerStatus.DISCOVERY_UNSUPPORTED;
        res.message = "Descoberta automática não configurada. Informe o endpoint de modelos ou cadastre um modelo manualmente para testar.";
        return res;
    }

    @Override
    public List<ModelEntry> discoverModels(ApiServerConfig server,
                                           String apiKey,
                                           HttpTransport transport,
                                           CredentialVault vault) throws ProviderError {
        if (!supportsModelDiscovery(server)) {
            throw new ProviderError(ProviderError.Code.INVALID_ENDPOINT, 0,
                    "Nenhum endpoint de listagem de modelos foi configurado para este servidor personalizado.", false);
        }
        String url = OpenAiCompatibleAdapter.applyAuthQuery(
                OpenAiCompatibleAdapter.joinUrl(server.baseUrl, server.modelsEndpoint), server, apiKey);
        Map<String, String> headers = OpenAiCompatibleAdapter.buildHeaders(server, apiKey, false);

        try {
            HttpTransport.Response resp = transport.execute(
                    "GET", url, headers, null, CONNECT_TIMEOUT_MS, TEST_TIMEOUT_MS, server.allowLocalHttp);
            if (resp.statusCode < 200 || resp.statusCode >= 300) {
                throw ProviderError.fromHttp(resp.statusCode, resp.body, vault);
            }
            return parseModelsTolerantly(server.id, resp.body);
        } catch (ProviderError pe) {
            throw pe;
        } catch (Exception e) {
            throw ProviderError.fromException(e, vault);
        }
    }

    @Override
    public void testModel(ApiServerConfig server,
                          ModelEntry model,
                          String apiKey,
                          HttpTransport transport,
                          CredentialVault vault) throws ProviderError {
        ContextAdapter.AdaptedContext ping = new ContextAdapter.AdaptedContext();
        NeutralMessage msg = new NeutralMessage();
        msg.role = "user";
        msg.content = "Reply with OK";
        ping.messages.add(msg);
        sendChat(server, model, apiKey, ping, false, null, new AtomicBoolean(false), transport, vault);
    }

    @Override
    public ChatResult sendChat(ApiServerConfig server,
                               ModelEntry model,
                               String apiKey,
                               ContextAdapter.AdaptedContext context,
                               boolean requestStreaming,
                               StreamCallback callback,
                               AtomicBoolean cancelled,
                               HttpTransport transport,
                               CredentialVault vault) throws ProviderError {
        String path = (server.chatEndpoint != null && !server.chatEndpoint.trim().isEmpty())
                ? server.chatEndpoint.trim() : "";
        String url = OpenAiCompatibleAdapter.applyAuthQuery(
                OpenAiCompatibleAdapter.joinUrl(server.baseUrl, path), server, apiKey);
        Map<String, String> headers = OpenAiCompatibleAdapter.buildHeaders(server, apiKey, true);

        String payload;
        try {
            JSONObject body = new JSONObject();
            body.put("model", model.modelId);
            if (context.systemInstruction != null && !context.systemInstruction.trim().isEmpty()) {
                body.put("system", context.systemInstruction.trim());
            }
            JSONArray msgs = new JSONArray();
            for (NeutralMessage m : context.messages) {
                JSONObject o = new JSONObject();
                o.put("role", "assistant".equals(m.role) ? "assistant" : "user");
                o.put("content", m.content != null ? m.content : "");
                msgs.put(o);
            }
            body.put("messages", msgs);
            body.put("stream", false);
            payload = body.toString();
        } catch (JSONException je) {
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 0,
                    "Falha ao construir requisição JSON personalizada: " + je.getMessage(), false);
        }

        try {
            HttpTransport.Response resp = transport.execute(
                    "POST", url, headers, payload, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, server.allowLocalHttp);
            if (resp.statusCode < 200 || resp.statusCode >= 300) {
                throw ProviderError.fromHttp(resp.statusCode, resp.body, vault);
            }
            String text = extractTextTolerantly(resp.body);
            if (callback != null && !text.isEmpty()) {
                callback.onDelta(text);
            }
            ChatResult res = new ChatResult();
            res.text = text;
            res.finishReason = "stop";
            res.streamed = false;
            return res;
        } catch (ProviderError pe) {
            throw pe;
        } catch (Exception e) {
            throw ProviderError.fromException(e, vault);
        }
    }

    private static List<ModelEntry> parseModelsTolerantly(String serverId, String body) throws ProviderError {
        List<ModelEntry> out = new ArrayList<>();
        String trimmed = body != null ? body.trim() : "";
        if (trimmed.isEmpty()) return out;
        try {
            JSONArray arr = null;
            if (trimmed.startsWith("[")) {
                arr = new JSONArray(trimmed);
            } else {
                JSONObject root = new JSONObject(trimmed);
                arr = root.optJSONArray("data");
                if (arr == null) arr = root.optJSONArray("models");
                if (arr == null) arr = root.optJSONArray("items");
            }
            if (arr == null) return out;
            for (int i = 0; i < arr.length(); i++) {
                Object item = arr.opt(i);
                String id = "";
                String name = "";
                if (item instanceof String) {
                    id = ((String) item).trim();
                    name = id;
                } else if (item instanceof JSONObject) {
                    JSONObject jo = (JSONObject) item;
                    id = jo.optString("id", jo.optString("name", jo.optString("model", ""))).trim();
                    name = jo.optString("displayName", jo.optString("name", id)).trim();
                }
                if (id.isEmpty()) continue;
                ModelEntry entry = new ModelEntry();
                entry.serverId = serverId;
                entry.modelId = id;
                entry.id = ModelEntry.compositeId(serverId, id);
                entry.displayName = name.isEmpty() ? id : name;
                entry.discovered = true;
                entry.registered = true;
                entry.accessible = ModelCapabilities.State.UNKNOWN;
                entry.enabled = false;
                entry.capabilities = new ModelCapabilities();
                entry.capabilities.text = ModelCapabilities.State.SUPPORTED;
                out.add(entry);
            }
            return out;
        } catch (JSONException je) {
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 200,
                    "Resposta do endpoint personalizado de modelos não é um JSON reconhecível.", false);
        }
    }

    static String extractTextTolerantly(String body) throws ProviderError {
        String trimmed = body != null ? body.trim() : "";
        if (trimmed.isEmpty()) {
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 200,
                    "Resposta vazia do servidor personalizado.", true);
        }
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) {
            return trimmed;
        }
        try {
            JSONObject root = new JSONObject(trimmed);
            // OpenAI-like choices[0].message.content
            JSONArray choices = root.optJSONArray("choices");
            if (choices != null && choices.length() > 0) {
                JSONObject first = choices.optJSONObject(0);
                if (first != null) {
                    JSONObject msg = first.optJSONObject("message");
                    if (msg != null && msg.has("content")) {
                        return msg.optString("content", "");
                    }
                    if (first.has("text")) {
                        return first.optString("text", "");
                    }
                }
            }
            // Anthropic-like content[] blocks
            JSONArray contentArr = root.optJSONArray("content");
            if (contentArr != null) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < contentArr.length(); i++) {
                    JSONObject block = contentArr.optJSONObject(i);
                    if (block != null && block.has("text")) {
                        sb.append(block.optString("text", ""));
                    }
                }
                if (sb.length() > 0) return sb.toString();
            }
            // Ollama / generic fields
            JSONObject message = root.optJSONObject("message");
            if (message != null && message.has("content")) {
                return message.optString("content", "");
            }
            for (String key : new String[]{"output", "response", "text", "reply", "answer", "content"}) {
                if (root.has(key) && root.opt(key) instanceof String) {
                    return root.optString(key, "");
                }
            }
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 200,
                    "Resposta JSON do servidor personalizado não contém campo de texto reconhecido.", true);
        } catch (ProviderError pe) {
            throw pe;
        } catch (JSONException je) {
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 200,
                    "Resposta JSON inválida do servidor personalizado.", true);
        }
    }
}
