package com.agy.apiserver;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Native Anthropic Messages API adapter (non-OpenAI format).
 * Uses x-api-key + anthropic-version headers, /v1/models discovery, and
 * Anthropic SSE event streaming (content_block_delta).
 */
public final class AnthropicAdapter implements ProviderAdapter {

    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 60_000;
    private static final int TEST_TIMEOUT_MS = 20_000;
    private static final String DEFAULT_ANTHROPIC_VERSION = "2023-06-01";

    @Override
    public ProviderProtocol protocol() {
        return ProviderProtocol.ANTHROPIC;
    }

    @Override
    public boolean supportsModelDiscovery(ApiServerConfig server) {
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
            res.message = "Informe a URL-base do servidor Anthropic.";
            return res;
        }
        if (server.authType != AuthType.NONE && (apiKey == null || apiKey.trim().isEmpty())) {
            res.status = ServerStatus.UNCONFIGURED;
            res.message = "Chave de API Anthropic não informada.";
            return res;
        }
        try {
            List<ModelEntry> discovered = discoverModels(server, apiKey, transport, vault);
            res.connectivityOk = true;
            res.authOk = true;
            res.discoverySupported = true;
            res.discoveredModels = discovered;
            res.discoveredCount = discovered.size();
            res.status = discovered.isEmpty() ? ServerStatus.CONNECTED_NO_MODELS : ServerStatus.CONNECTED;
            res.message = discovered.isEmpty()
                    ? "Conectado à API Anthropic, mas nenhum modelo foi listado."
                    : "Conectado à API Anthropic (" + discovered.size() + " modelos encontrados).";
            return res;
        } catch (ProviderError pe) {
            res.status = OpenAiCompatibleAdapter.mapErrorToStatus(pe);
            res.message = pe.userMessage;
            return res;
        }
    }

    @Override
    public List<ModelEntry> discoverModels(ApiServerConfig server,
                                           String apiKey,
                                           HttpTransport transport,
                                           CredentialVault vault) throws ProviderError {
        String path = (server.modelsEndpoint != null && !server.modelsEndpoint.isEmpty())
                ? server.modelsEndpoint : "/models";
        String url = OpenAiCompatibleAdapter.applyAuthQuery(
                OpenAiCompatibleAdapter.joinUrl(server.baseUrl, path), server, apiKey);
        Map<String, String> headers = buildAnthropicHeaders(server, apiKey, false);

        try {
            HttpTransport.Response resp = transport.execute(
                    "GET", url, headers, null, CONNECT_TIMEOUT_MS, TEST_TIMEOUT_MS, server.allowLocalHttp);
            if (resp.statusCode < 200 || resp.statusCode >= 300) {
                throw ProviderError.fromHttp(resp.statusCode, resp.body, vault);
            }
            JSONObject root = new JSONObject(resp.body);
            JSONArray data = root.optJSONArray("data");
            if (data == null) {
                throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, resp.statusCode,
                        "Resposta da API Anthropic sem campo 'data'.", false);
            }
            List<ModelEntry> out = new ArrayList<>();
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("id", "").trim();
                if (id.isEmpty()) continue;
                ModelEntry m = new ModelEntry();
                m.serverId = server.id;
                m.modelId = id;
                m.id = ModelEntry.compositeId(server.id, id);
                m.displayName = item.optString("display_name", id);
                m.discovered = true;
                m.registered = true;
                m.enabled = false;
                m.capabilities = new ModelCapabilities();
                m.capabilities.text = ModelCapabilities.State.SUPPORTED;
                m.capabilities.streaming = ModelCapabilities.State.SUPPORTED;
                int ctx = item.optInt("max_input_tokens", 0);
                if (ctx > 0) m.capabilities.contextWindow = ctx;
                out.add(m);
            }
            return out;
        } catch (ProviderError pe) {
            throw pe;
        } catch (JSONException je) {
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 200,
                    "JSON incompatível retornado pela listagem Anthropic.", false);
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
                ? server.chatEndpoint : "/messages";
        String url = OpenAiCompatibleAdapter.applyAuthQuery(
                OpenAiCompatibleAdapter.joinUrl(server.baseUrl, path), server, apiKey);
        Map<String, String> headers = buildAnthropicHeaders(server, apiKey, true);

        boolean useStream = requestStreaming
                && callback != null
                && (model.capabilities == null || model.capabilities.streaming != ModelCapabilities.State.UNSUPPORTED);

        String payload;
        try {
            JSONObject body = new JSONObject();
            body.put("model", model.modelId);
            body.put("max_tokens", 4096);
            if (context.systemInstruction != null && !context.systemInstruction.trim().isEmpty()) {
                body.put("system", context.systemInstruction.trim());
            }
            body.put("messages", buildAnthropicMessages(context));
            if (useStream) {
                body.put("stream", true);
            }
            payload = body.toString();
        } catch (JSONException je) {
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 0,
                    "Falha ao construir requisição Anthropic: " + je.getMessage(), false);
        }

        if (useStream) {
            headers.put("Accept", "text/event-stream");
            StringBuilder full = new StringBuilder();
            StringBuilder errBody = new StringBuilder();
            final String[] stopReason = {""};
            final boolean[] sawSse = {false};
            final StringBuilder rawAccum = new StringBuilder();
            try {
                int status = transport.executeStreaming(
                        "POST", url, headers, payload, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS,
                        server.allowLocalHttp, cancelled,
                        line -> {
                            String trimmed = line.trim();
                            if (trimmed.isEmpty() || trimmed.startsWith("event:")) return;
                            if (trimmed.startsWith("data:")) {
                                sawSse[0] = true;
                                String data = trimmed.substring(5).trim();
                                JSONObject ev = new JSONObject(data);
                                String type = ev.optString("type", "");
                                if ("content_block_delta".equals(type)) {
                                    JSONObject delta = ev.optJSONObject("delta");
                                    if (delta != null && "text_delta".equals(delta.optString("type"))) {
                                        String txt = delta.optString("text", "");
                                        if (!txt.isEmpty()) {
                                            full.append(txt);
                                            callback.onDelta(txt);
                                        }
                                    }
                                } else if ("message_delta".equals(type)) {
                                    JSONObject delta = ev.optJSONObject("delta");
                                    if (delta != null) {
                                        stopReason[0] = delta.optString("stop_reason", stopReason[0]);
                                    }
                                }
                            } else if (!sawSse[0]) {
                                rawAccum.append(trimmed);
                            }
                        }, errBody);
                if (status < 200 || status >= 300) {
                    throw ProviderError.fromHttp(status, errBody.toString(), vault);
                }
                if (!sawSse[0] && rawAccum.length() > 0) {
                    ChatResult fallback = parseAnthropicResponse(rawAccum.toString());
                    if (!fallback.text.isEmpty()) callback.onDelta(fallback.text);
                    return fallback;
                }
                ChatResult res = new ChatResult();
                res.text = full.toString();
                res.finishReason = stopReason[0];
                res.streamed = sawSse[0];
                return res;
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
            return parseAnthropicResponse(resp.body);
        } catch (ProviderError pe) {
            throw pe;
        } catch (Exception e) {
            throw ProviderError.fromException(e, vault);
        }
    }

    /**
     * Anthropic requires strictly alternating user/assistant turns starting with user.
     * Consecutive messages with the same role are cleanly merged without dropping history.
     */
    private static JSONArray buildAnthropicMessages(ContextAdapter.AdaptedContext context) throws JSONException {
        JSONArray arr = new JSONArray();
        String lastRole = null;
        JSONArray lastBlocks = null;

        for (NeutralMessage m : context.messages) {
            String role = "assistant".equals(m.role) ? "assistant" : "user";
            if (arr.length() == 0 && "assistant".equals(role)) {
                // Prepend minimal synthetic bridge if history starts on assistant after compaction
                JSONObject bridge = new JSONObject();
                bridge.put("role", "user");
                bridge.put("content", "[Contexto anterior da conversa]");
                arr.put(bridge);
                lastRole = "user";
                lastBlocks = null;
            }
            if (role.equals(lastRole) && lastBlocks != null) {
                appendMessageBlocks(lastBlocks, m);
            } else {
                JSONArray blocks = new JSONArray();
                appendMessageBlocks(blocks, m);
                JSONObject item = new JSONObject();
                item.put("role", role);
                item.put("content", blocks);
                arr.put(item);
                lastRole = role;
                lastBlocks = blocks;
            }
        }
        return arr;
    }

    private static void appendMessageBlocks(JSONArray blocks, NeutralMessage m) throws JSONException {
        if (m.content != null && !m.content.isEmpty()) {
            JSONObject tb = new JSONObject();
            tb.put("type", "text");
            tb.put("text", m.content);
            blocks.put(tb);
        }
        if (m.attachments != null) {
            for (NeutralMessage.Attachment att : m.attachments) {
                if (att.isImage() && att.base64Data != null && !att.base64Data.isEmpty()) {
                    JSONObject img = new JSONObject();
                    img.put("type", "image");
                    JSONObject src = new JSONObject();
                    src.put("type", "base64");
                    src.put("media_type", att.mimeType);
                    src.put("data", att.base64Data);
                    img.put("source", src);
                    blocks.put(img);
                }
            }
        }
    }

    private static ChatResult parseAnthropicResponse(String body) throws ProviderError {
        try {
            JSONObject root = new JSONObject(body);
            JSONArray content = root.optJSONArray("content");
            if (content == null) {
                throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 200,
                        "Resposta Anthropic sem campo 'content'.", true);
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < content.length(); i++) {
                JSONObject block = content.optJSONObject(i);
                if (block != null && "text".equals(block.optString("type"))) {
                    sb.append(block.optString("text", ""));
                }
            }
            ChatResult res = new ChatResult();
            res.text = sb.toString();
            res.finishReason = root.optString("stop_reason", "");
            res.streamed = false;
            return res;
        } catch (ProviderError pe) {
            throw pe;
        } catch (JSONException je) {
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 200,
                    "Resposta JSON incompatível com a API Anthropic.", true);
        }
    }

    private static Map<String, String> buildAnthropicHeaders(ApiServerConfig server, String apiKey, boolean withBody) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (withBody) {
            headers.put("Content-Type", "application/json; charset=utf-8");
        }
        headers.put("Accept", "application/json");
        headers.put("anthropic-version", DEFAULT_ANTHROPIC_VERSION);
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
                        ? server.authHeaderName.trim() : "x-api-key";
                headers.put(name, apiKey);
            }
        }
        return headers;
    }
}
