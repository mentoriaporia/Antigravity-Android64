package com.agy.apiserver;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Adapter for OpenAI-compatible REST APIs (OpenAI, OpenRouter, DeepSeek, Groq,
 * xAI, Mistral, Together, Fireworks, Perplexity, LM Studio, vLLM, custom servers).
 */
public final class OpenAiCompatibleAdapter implements ProviderAdapter {

    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 60_000;
    private static final int TEST_TIMEOUT_MS = 20_000;

    @Override
    public ProviderProtocol protocol() {
        return ProviderProtocol.OPENAI_COMPATIBLE;
    }

    @Override
    public boolean supportsModelDiscovery(ApiServerConfig server) {
        if ("perplexity".equalsIgnoreCase(server.providerId) && (server.modelsEndpoint == null || server.modelsEndpoint.isEmpty())) {
            return false;
        }
        return true;
    }

    @Override
    public TestResult testConnection(ApiServerConfig server,
                                     String apiKey,
                                     HttpTransport transport,
                                     CredentialVault vault) {
        TestResult res = new TestResult();
        if (server.baseUrl == null || server.baseUrl.trim().isEmpty()) {
            res.status = ServerStatus.UNCONFIGURED;
            res.message = "Informe a URL-base do servidor.";
            return res;
        }
        if (server.authType != AuthType.NONE && (apiKey == null || apiKey.trim().isEmpty())) {
            res.status = ServerStatus.UNCONFIGURED;
            res.message = "Chave de API não informada.";
            return res;
        }

        if (!supportsModelDiscovery(server)) {
            res.discoverySupported = false;
            return probeViaChatFallback(server, apiKey, transport, vault, res);
        }

        try {
            List<ModelEntry> discovered = discoverModels(server, apiKey, transport, vault);
            res.connectivityOk = true;
            res.authOk = true;
            res.discoverySupported = true;
            res.discoveredModels = discovered;
            res.discoveredCount = discovered.size();
            if (discovered.isEmpty()) {
                res.status = ServerStatus.CONNECTED_NO_MODELS;
                res.message = "Conectado com sucesso, mas nenhum modelo foi retornado pela listagem.";
            } else {
                res.status = ServerStatus.CONNECTED;
                res.message = "Conectado com sucesso (" + discovered.size() + " modelos encontrados).";
            }
            return res;
        } catch (ProviderError pe) {
            if (pe.code == ProviderError.Code.INVALID_ENDPOINT && (pe.httpStatus == 404 || pe.httpStatus == 405)) {
                res.discoverySupported = false;
                return probeViaChatFallback(server, apiKey, transport, vault, res);
            }
            res.status = mapErrorToStatus(pe);
            res.message = pe.userMessage;
            return res;
        }
    }

    private TestResult probeViaChatFallback(ApiServerConfig server,
                                            String apiKey,
                                            HttpTransport transport,
                                            CredentialVault vault,
                                            TestResult res) {
        if (!server.models.isEmpty()) {
            try {
                testModel(server, server.models.get(0), apiKey, transport, vault);
                res.connectivityOk = true;
                res.authOk = true;
                res.status = ServerStatus.DISCOVERY_UNSUPPORTED;
                res.message = "Autenticação confirmada via teste de modelo, mas este servidor não suporta listagem automática.";
                return res;
            } catch (ProviderError pe) {
                res.status = mapErrorToStatus(pe);
                res.message = pe.userMessage;
                return res;
            }
        }
        res.status = ServerStatus.DISCOVERY_UNSUPPORTED;
        res.message = "Listagem automática de modelos não suportada neste endpoint. Cadastre ao menos um modelo manualmente e teste-o.";
        return res;
    }

    @Override
    public List<ModelEntry> discoverModels(ApiServerConfig server,
                                           String apiKey,
                                           HttpTransport transport,
                                           CredentialVault vault) throws ProviderError {
        String path = (server.modelsEndpoint != null && !server.modelsEndpoint.isEmpty())
                ? server.modelsEndpoint : "/models";
        String url = applyAuthQuery(joinUrl(server.baseUrl, path), server, apiKey);
        Map<String, String> headers = buildHeaders(server, apiKey, false);

        try {
            HttpTransport.Response resp = transport.execute(
                    "GET", url, headers, null, CONNECT_TIMEOUT_MS, TEST_TIMEOUT_MS, server.allowLocalHttp);
            if (resp.statusCode < 200 || resp.statusCode >= 300) {
                throw ProviderError.fromHttp(resp.statusCode, resp.body, vault);
            }
            JSONObject root = new JSONObject(resp.body);
            JSONArray data = root.optJSONArray("data");
            if (data == null) {
                data = root.optJSONArray("models");
            }
            if (data == null) {
                throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, resp.statusCode,
                        "Resposta do endpoint /models não segue o formato esperado (campo 'data' ausente).", false);
            }
            List<ModelEntry> out = new ArrayList<>();
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("id", "").trim();
                if (id.isEmpty()) continue;
                ModelEntry entry = new ModelEntry();
                entry.serverId = server.id;
                entry.modelId = id;
                entry.id = ModelEntry.compositeId(server.id, id);
                entry.displayName = item.optString("name", id);
                entry.discovered = true;
                entry.registered = true;
                entry.accessible = ModelCapabilities.State.UNKNOWN;
                entry.enabled = false; // discovery != automatic enable or tested confirmation
                entry.capabilities = inferCapabilitiesFromMetadata(item);
                out.add(entry);
            }
            return out;
        } catch (ProviderError pe) {
            throw pe;
        } catch (JSONException je) {
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 200,
                    "Resposta inválida (JSON incompatível) ao listar modelos.", false);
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
        String path = (server.chatEndpoint != null && !server.chatEndpoint.isEmpty())
                ? server.chatEndpoint : "/chat/completions";
        String url = applyAuthQuery(joinUrl(server.baseUrl, path), server, apiKey);
        Map<String, String> headers = buildHeaders(server, apiKey, true);

        boolean useStream = requestStreaming
                && callback != null
                && (model.capabilities == null || model.capabilities.streaming != ModelCapabilities.State.UNSUPPORTED);

        String payload;
        try {
            JSONObject body = new JSONObject();
            body.put("model", model.modelId);
            body.put("messages", buildMessagesArray(context));
            if (useStream) {
                body.put("stream", true);
            }
            payload = body.toString();
        } catch (JSONException je) {
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 0,
                    "Falha ao montar requisição JSON: " + je.getMessage(), false);
        }

        if (useStream) {
            headers.put("Accept", "text/event-stream");
            StringBuilder fullText = new StringBuilder();
            StringBuilder errBody = new StringBuilder();
            final String[] finishReason = {""};
            final boolean[] sawSse = {false};
            final StringBuilder nonSseAccum = new StringBuilder();
            try {
                int status = transport.executeStreaming(
                        "POST", url, headers, payload, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS,
                        server.allowLocalHttp, cancelled,
                        line -> {
                            String trimmed = line.trim();
                            if (trimmed.isEmpty()) return;
                            if (trimmed.startsWith("data:")) {
                                sawSse[0] = true;
                                String data = trimmed.substring(5).trim();
                                if ("[DONE]".equals(data)) return;
                                JSONObject chunk = new JSONObject(data);
                                JSONArray choices = chunk.optJSONArray("choices");
                                if (choices != null && choices.length() > 0) {
                                    JSONObject ch = choices.optJSONObject(0);
                                    if (ch != null) {
                                        JSONObject delta = ch.optJSONObject("delta");
                                        if (delta != null && !delta.isNull("content")) {
                                            String piece = delta.optString("content", "");
                                            if (!piece.isEmpty()) {
                                                fullText.append(piece);
                                                callback.onDelta(piece);
                                            }
                                        }
                                        if (!ch.isNull("finish_reason")) {
                                            finishReason[0] = ch.optString("finish_reason", "");
                                        }
                                    }
                                }
                            } else if (!sawSse[0]) {
                                nonSseAccum.append(trimmed);
                            }
                        }, errBody);
                if (status < 200 || status >= 300) {
                    throw ProviderError.fromHttp(status, errBody.toString(), vault);
                }
                if (!sawSse[0] && nonSseAccum.length() > 0) {
                    ChatResult fallback = parseNonStreamingResponse(nonSseAccum.toString());
                    if (!fallback.text.isEmpty()) callback.onDelta(fallback.text);
                    return fallback;
                }
                ChatResult result = new ChatResult();
                result.text = fullText.toString();
                result.finishReason = finishReason[0];
                result.streamed = sawSse[0];
                return result;
            } catch (ProviderError pe) {
                throw pe;
            } catch (Exception e) {
                throw ProviderError.fromException(e, vault);
            }
        }

        try {
            HttpTransport.Response resp = transport.execute(
                    "POST", url, headers, payload, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, server.allowLocalHttp);
            if (resp.statusCode < 200 || resp.statusCode >= 300) {
                throw ProviderError.fromHttp(resp.statusCode, resp.body, vault);
            }
            return parseNonStreamingResponse(resp.body);
        } catch (ProviderError pe) {
            throw pe;
        } catch (Exception e) {
            throw ProviderError.fromException(e, vault);
        }
    }

    private static ChatResult parseNonStreamingResponse(String body) throws ProviderError {
        try {
            JSONObject root = new JSONObject(body);
            JSONArray choices = root.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 200,
                        "Resposta do provedor não contém campo 'choices'.", true);
            }
            JSONObject first = choices.optJSONObject(0);
            JSONObject msg = first != null ? first.optJSONObject("message") : null;
            String text = msg != null ? msg.optString("content", "") : "";
            ChatResult res = new ChatResult();
            res.text = text;
            res.finishReason = first != null ? first.optString("finish_reason", "") : "";
            res.streamed = false;
            return res;
        } catch (ProviderError pe) {
            throw pe;
        } catch (JSONException je) {
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 200,
                    "Resposta JSON incompatível com o formato OpenAI.", true);
        }
    }

    private static JSONArray buildMessagesArray(ContextAdapter.AdaptedContext context) throws JSONException {
        JSONArray arr = new JSONArray();
        if (context.systemInstruction != null && !context.systemInstruction.trim().isEmpty()) {
            JSONObject sys = new JSONObject();
            sys.put("role", "system");
            sys.put("content", context.systemInstruction.trim());
            arr.put(sys);
        }
        for (NeutralMessage m : context.messages) {
            JSONObject obj = new JSONObject();
            String role = "assistant".equals(m.role) ? "assistant"
                    : ("system".equals(m.role) ? "system" : "user");
            obj.put("role", role);
            if (m.attachments != null && !m.attachments.isEmpty()) {
                JSONArray parts = new JSONArray();
                if (m.content != null && !m.content.isEmpty()) {
                    JSONObject tp = new JSONObject();
                    tp.put("type", "text");
                    tp.put("text", m.content);
                    parts.put(tp);
                }
                for (NeutralMessage.Attachment att : m.attachments) {
                    if (att.isImage() && att.base64Data != null && !att.base64Data.isEmpty()) {
                        JSONObject imgPart = new JSONObject();
                        imgPart.put("type", "image_url");
                        JSONObject iu = new JSONObject();
                        iu.put("url", "data:" + att.mimeType + ";base64," + att.base64Data);
                        imgPart.put("image_url", iu);
                        parts.put(imgPart);
                    }
                }
                obj.put("content", parts);
            } else {
                obj.put("content", m.content != null ? m.content : "");
            }
            arr.put(obj);
        }
        return arr;
    }

    private static ModelCapabilities inferCapabilitiesFromMetadata(JSONObject item) {
        ModelCapabilities caps = new ModelCapabilities();
        // Text & streaming are standard for chat models, but only set when metadata confirms or remain UNKNOWN.
        caps.text = ModelCapabilities.State.SUPPORTED;
        int ctx = item.optInt("context_length", 0);
        if (ctx <= 0) ctx = item.optInt("context_window", 0);
        if (ctx > 0) caps.contextWindow = ctx;

        JSONObject arch = item.optJSONObject("architecture");
        if (arch != null) {
            String modality = arch.optString("modality", "").toLowerCase(Locale.US);
            if (modality.contains("image")) {
                caps.imageInput = ModelCapabilities.State.SUPPORTED;
                caps.imageAnalysis = ModelCapabilities.State.SUPPORTED;
            }
            JSONArray inputMods = arch.optJSONArray("input_modalities");
            if (inputMods != null) {
                for (int i = 0; i < inputMods.length(); i++) {
                    String mod = inputMods.optString(i, "").toLowerCase(Locale.US);
                    if ("image".equals(mod)) {
                        caps.imageInput = ModelCapabilities.State.SUPPORTED;
                        caps.imageAnalysis = ModelCapabilities.State.SUPPORTED;
                    } else if ("file".equals(mod)) {
                        caps.files = ModelCapabilities.State.SUPPORTED;
                    }
                }
            }
        }
        JSONArray supportedParams = item.optJSONArray("supported_parameters");
        if (supportedParams != null) {
            for (int i = 0; i < supportedParams.length(); i++) {
                String p = supportedParams.optString(i, "").toLowerCase(Locale.US);
                if ("tools".equals(p)) {
                    caps.toolCalls = ModelCapabilities.State.SUPPORTED;
                    caps.functionCalling = ModelCapabilities.State.SUPPORTED;
                } else if ("structured_outputs".equals(p) || "response_format".equals(p)) {
                    caps.structuredOutputs = ModelCapabilities.State.SUPPORTED;
                }
            }
        }
        return caps;
    }

    static Map<String, String> buildHeaders(ApiServerConfig server, String apiKey, boolean withJsonBody) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (withJsonBody) {
            headers.put("Content-Type", "application/json; charset=utf-8");
        }
        headers.put("Accept", "application/json");
        if (server.customHeaders != null) {
            for (Map.Entry<String, String> e : server.customHeaders.entrySet()) {
                if (e.getKey() != null && !e.getKey().trim().isEmpty()) {
                    headers.put(e.getKey().trim(), e.getValue() != null ? e.getValue() : "");
                }
            }
        }
        if (apiKey != null && !apiKey.isEmpty()) {
            if (server.authType == AuthType.BEARER) {
                headers.put("Authorization", "Bearer " + apiKey);
            } else if (server.authType == AuthType.HEADER) {
                String name = (server.authHeaderName != null && !server.authHeaderName.trim().isEmpty())
                        ? server.authHeaderName.trim() : "Authorization";
                headers.put(name, apiKey);
            }
        }
        return headers;
    }

    static String applyAuthQuery(String url, ApiServerConfig server, String apiKey) {
        if (server.authType != AuthType.QUERY_PARAM || apiKey == null || apiKey.isEmpty()) {
            return url;
        }
        String param = (server.authQueryParam != null && !server.authQueryParam.trim().isEmpty())
                ? server.authQueryParam.trim() : "key";
        try {
            String sep = url.contains("?") ? "&" : "?";
            return url + sep + URLEncoder.encode(param, StandardCharsets.UTF_8.name())
                    + "=" + URLEncoder.encode(apiKey, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return url;
        }
    }

    static String joinUrl(String base, String path) {
        String b = base != null ? base.trim() : "";
        String p = path != null ? path.trim() : "";
        if (p.startsWith("http://") || p.startsWith("https://")) {
            return p;
        }
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        if (p.isEmpty()) return b;
        if (!p.startsWith("/")) p = "/" + p;
        return b + p;
    }

    static ServerStatus mapErrorToStatus(ProviderError pe) {
        switch (pe.code) {
            case AUTH_FAILED:
            case INVALID_API_KEY:
                return ServerStatus.AUTH_FAILED;
            case INVALID_ENDPOINT:
            case INSECURE_URL:
                return ServerStatus.INVALID_ENDPOINT;
            case SERVER_UNAVAILABLE:
            case NETWORK_ERROR:
            case TIMEOUT:
                return ServerStatus.UNAVAILABLE;
            default:
                return ServerStatus.UNAVAILABLE;
        }
    }
}
