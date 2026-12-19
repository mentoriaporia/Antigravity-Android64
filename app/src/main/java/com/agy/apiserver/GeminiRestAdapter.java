package com.agy.apiserver;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Native Google Gemini REST API adapter (v1beta/models, generateContent, streamGenerateContent).
 * Supports both x-goog-api-key header and query-param authentication without forcing OpenAI emulation.
 */
public final class GeminiRestAdapter implements ProviderAdapter {

    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 60_000;
    private static final int TEST_TIMEOUT_MS = 20_000;

    @Override
    public ProviderProtocol protocol() {
        return ProviderProtocol.GEMINI_REST;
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
            res.message = "Informe a URL-base do servidor Gemini.";
            return res;
        }
        if (server.authType != AuthType.NONE && (apiKey == null || apiKey.trim().isEmpty())) {
            res.status = ServerStatus.UNCONFIGURED;
            res.message = "Chave de API Gemini não informada.";
            return res;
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
                res.message = "Conectado ao Gemini REST, mas nenhum modelo compatível com geração de conteúdo foi retornado.";
            } else {
                res.status = ServerStatus.CONNECTED;
                res.message = "Conectado ao Gemini REST (" + discovered.size() + " modelos encontrados).";
            }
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
        Map<String, String> headers = buildGeminiHeaders(server, apiKey, false);

        try {
            HttpTransport.Response resp = transport.execute(
                    "GET", url, headers, null, CONNECT_TIMEOUT_MS, TEST_TIMEOUT_MS, server.allowLocalHttp);
            if (resp.statusCode < 200 || resp.statusCode >= 300) {
                throw ProviderError.fromHttp(resp.statusCode, resp.body, vault);
            }
            JSONObject root = new JSONObject(resp.body);
            JSONArray models = root.optJSONArray("models");
            if (models == null) {
                throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, resp.statusCode,
                        "Resposta do endpoint Gemini /models não contém o campo 'models'.", false);
            }
            List<ModelEntry> out = new ArrayList<>();
            for (int i = 0; i < models.length(); i++) {
                JSONObject item = models.optJSONObject(i);
                if (item == null) continue;
                String rawName = item.optString("name", "").trim();
                if (rawName.isEmpty()) continue;
                String modelId = rawName.startsWith("models/") ? rawName.substring("models/".length()) : rawName;

                // Only include models that support generateContent when methods metadata is provided
                JSONArray methods = item.optJSONArray("supportedGenerationMethods");
                if (methods != null && methods.length() > 0 && !containsMethod(methods, "generateContent")) {
                    continue;
                }

                ModelEntry entry = new ModelEntry();
                entry.serverId = server.id;
                entry.modelId = modelId;
                entry.id = ModelEntry.compositeId(server.id, modelId);
                entry.displayName = item.optString("displayName", modelId);
                entry.discovered = true;
                entry.registered = true;
                entry.accessible = ModelCapabilities.State.UNKNOWN;
                entry.enabled = false;
                entry.capabilities = inferCapabilities(item);
                out.add(entry);
            }
            return out;
        } catch (ProviderError pe) {
            throw pe;
        } catch (JSONException je) {
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 200,
                    "Resposta JSON inválida do endpoint Gemini /models.", false);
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
        boolean useStream = requestStreaming
                && callback != null
                && (model.capabilities == null || model.capabilities.streaming != ModelCapabilities.State.UNSUPPORTED);

        String url = buildGenerateUrl(server, model.modelId, useStream, apiKey);
        Map<String, String> headers = buildGeminiHeaders(server, apiKey, true);

        String payload;
        try {
            JSONObject body = buildRequestBody(context);
            payload = body.toString();
        } catch (JSONException je) {
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 0,
                    "Falha ao serializar requisição Gemini: " + je.getMessage(), false);
        }

        if (useStream) {
            headers.put("Accept", "text/event-stream");
            StringBuilder fullText = new StringBuilder();
            StringBuilder errBody = new StringBuilder();
            StringBuilder nonSseAccum = new StringBuilder();
            final String[] finishReason = {""};
            final boolean[] sawSse = {false};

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
                                if (data.isEmpty() || "[DONE]".equals(data)) return;
                                JSONObject ev = new JSONObject(data);
                                String piece = extractTextFromGeminiJson(ev, finishReason);
                                if (!piece.isEmpty()) {
                                    fullText.append(piece);
                                    callback.onDelta(piece);
                                }
                            } else if (!sawSse[0]) {
                                nonSseAccum.append(trimmed);
                            }
                        }, errBody);
                if (status < 200 || status >= 300) {
                    throw ProviderError.fromHttp(status, errBody.toString(), vault);
                }
                if (!sawSse[0] && nonSseAccum.length() > 0) {
                    ChatResult fallback = parseNonStreaming(nonSseAccum.toString());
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
            return parseNonStreaming(resp.body);
        } catch (ProviderError pe) {
            throw pe;
        } catch (Exception e) {
            throw ProviderError.fromException(e, vault);
        }
    }

    private static String buildGenerateUrl(ApiServerConfig server, String modelId,
                                           boolean stream, String apiKey) {
        String encodedModel;
        try {
            encodedModel = URLEncoder.encode(modelId, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Exception e) {
            encodedModel = modelId;
        }
        String path;
        if (server.chatEndpoint != null && !server.chatEndpoint.trim().isEmpty()) {
            path = server.chatEndpoint.trim().replace("{model}", encodedModel);
            if (stream && path.endsWith(":generateContent")) {
                path = path.substring(0, path.length() - ":generateContent".length()) + ":streamGenerateContent";
            }
        } else {
            path = "/models/" + encodedModel + (stream ? ":streamGenerateContent" : ":generateContent");
        }
        String url = OpenAiCompatibleAdapter.joinUrl(server.baseUrl, path);
        if (stream && !url.contains("alt=sse")) {
            url += (url.contains("?") ? "&" : "?") + "alt=sse";
        }
        return OpenAiCompatibleAdapter.applyAuthQuery(url, server, apiKey);
    }

    private static Map<String, String> buildGeminiHeaders(ApiServerConfig server, String apiKey, boolean jsonBody) {
        Map<String, String> headers = OpenAiCompatibleAdapter.buildHeaders(server, apiKey, jsonBody);
        if (server.authType == AuthType.HEADER && apiKey != null && !apiKey.isEmpty()
                && (server.authHeaderName == null || server.authHeaderName.trim().isEmpty())) {
            headers.put("x-goog-api-key", apiKey);
        }
        return headers;
    }

    private static JSONObject buildRequestBody(ContextAdapter.AdaptedContext context) throws JSONException {
        JSONObject root = new JSONObject();
        if (context.systemInstruction != null && !context.systemInstruction.trim().isEmpty()) {
            JSONObject sys = new JSONObject();
            JSONArray parts = new JSONArray();
            JSONObject p = new JSONObject();
            p.put("text", context.systemInstruction.trim());
            parts.put(p);
            sys.put("parts", parts);
            root.put("systemInstruction", sys);
        }
        JSONArray contents = new JSONArray();
        for (NeutralMessage m : context.messages) {
            String role = "assistant".equals(m.role) ? "model" : "user";
            JSONArray parts = new JSONArray();
            if (m.content != null && !m.content.isEmpty()) {
                JSONObject tp = new JSONObject();
                tp.put("text", m.content);
                parts.put(tp);
            }
            if (m.attachments != null) {
                for (NeutralMessage.Attachment att : m.attachments) {
                    if (att.isImage() && att.base64Data != null && !att.base64Data.isEmpty()) {
                        JSONObject inline = new JSONObject();
                        inline.put("mimeType", att.mimeType);
                        inline.put("data", att.base64Data);
                        JSONObject imgPart = new JSONObject();
                        imgPart.put("inlineData", inline);
                        parts.put(imgPart);
                    }
                }
            }
            if (parts.length() == 0) {
                JSONObject empty = new JSONObject();
                empty.put("text", " ");
                parts.put(empty);
            }
            // Merge consecutive identical roles cleanly for Gemini API strictness
            if (contents.length() > 0) {
                JSONObject prev = contents.optJSONObject(contents.length() - 1);
                if (prev != null && role.equals(prev.optString("role", ""))) {
                    JSONArray prevParts = prev.optJSONArray("parts");
                    if (prevParts != null) {
                        for (int i = 0; i < parts.length(); i++) {
                            prevParts.put(parts.get(i));
                        }
                        continue;
                    }
                }
            }
            JSONObject turn = new JSONObject();
            turn.put("role", role);
            turn.put("parts", parts);
            contents.put(turn);
        }
        root.put("contents", contents);
        return root;
    }

    private static ChatResult parseNonStreaming(String body) throws ProviderError {
        try {
            JSONObject root = new JSONObject(body);
            String[] finish = {""};
            String text = extractTextFromGeminiJson(root, finish);
            ChatResult res = new ChatResult();
            res.text = text;
            res.finishReason = finish[0];
            res.streamed = false;
            return res;
        } catch (JSONException je) {
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 200,
                    "Resposta JSON incompatível com o formato Gemini.", true);
        }
    }

    private static String extractTextFromGeminiJson(JSONObject root, String[] finishReasonOut) {
        JSONArray candidates = root.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) return "";
        JSONObject first = candidates.optJSONObject(0);
        if (first == null) return "";
        String fr = first.optString("finishReason", "");
        if (!fr.isEmpty() && finishReasonOut != null && finishReasonOut.length > 0) {
            finishReasonOut[0] = fr;
        }
        JSONObject content = first.optJSONObject("content");
        if (content == null) return "";
        JSONArray parts = content.optJSONArray("parts");
        if (parts == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject p = parts.optJSONObject(i);
            if (p != null && p.has("text")) {
                sb.append(p.optString("text", ""));
            }
        }
        return sb.toString();
    }

    private static boolean containsMethod(JSONArray methods, String needle) {
        for (int i = 0; i < methods.length(); i++) {
            if (needle.equalsIgnoreCase(methods.optString(i, ""))) return true;
        }
        return false;
    }

    private static ModelCapabilities inferCapabilities(JSONObject item) {
        ModelCapabilities caps = new ModelCapabilities();
        caps.text = ModelCapabilities.State.SUPPORTED;
        caps.streaming = ModelCapabilities.State.SUPPORTED;
        int inputLimit = item.optInt("inputTokenLimit", 0);
        if (inputLimit > 0) {
            caps.contextWindow = inputLimit;
        }
        String name = item.optString("name", "").toLowerCase(Locale.US);
        if (name.contains("gemini-1.5") || name.contains("gemini-2.") || name.contains("gemini-2.5") || name.contains("gemini-3")) {
            caps.imageInput = ModelCapabilities.State.SUPPORTED;
            caps.imageAnalysis = ModelCapabilities.State.SUPPORTED;
            caps.toolCalls = ModelCapabilities.State.SUPPORTED;
            caps.functionCalling = ModelCapabilities.State.SUPPORTED;
            caps.structuredOutputs = ModelCapabilities.State.SUPPORTED;
        }
        return caps;
    }
}
