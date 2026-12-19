package com.agy.apiserver;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Native Ollama HTTP API adapter (/api/tags discovery and /api/chat NDJSON streaming).
 * Works seamlessly with local/LAN Ollama servers without requiring an API key.
 */
public final class OllamaAdapter implements ProviderAdapter {

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 90_000;
    private static final int TEST_TIMEOUT_MS = 15_000;

    @Override
    public ProviderProtocol protocol() {
        return ProviderProtocol.OLLAMA;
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
            res.message = "Informe a URL do servidor Ollama (ex.: http://127.0.0.1:11434).";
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
                res.message = "Ollama conectado, mas nenhum modelo local está instalado (/api/tags vazio).";
            } else {
                res.status = ServerStatus.CONNECTED;
                res.message = "Ollama conectado (" + discovered.size() + " modelos encontrados).";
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
                ? server.modelsEndpoint : "/api/tags";
        String url = OpenAiCompatibleAdapter.applyAuthQuery(
                OpenAiCompatibleAdapter.joinUrl(server.baseUrl, path), server, apiKey);
        Map<String, String> headers = OpenAiCompatibleAdapter.buildHeaders(server, apiKey, false);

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
                        "Resposta do Ollama /api/tags não contém o campo 'models'.", false);
            }
            List<ModelEntry> out = new ArrayList<>();
            for (int i = 0; i < models.length(); i++) {
                JSONObject item = models.optJSONObject(i);
                if (item == null) continue;
                String name = item.optString("name", "").trim();
                if (name.isEmpty()) name = item.optString("model", "").trim();
                if (name.isEmpty()) continue;

                ModelEntry entry = new ModelEntry();
                entry.serverId = server.id;
                entry.modelId = name;
                entry.id = ModelEntry.compositeId(server.id, name);
                entry.displayName = name;
                entry.discovered = true;
                entry.registered = true;
                entry.accessible = ModelCapabilities.State.UNKNOWN;
                entry.enabled = false;
                entry.capabilities = new ModelCapabilities();
                entry.capabilities.text = ModelCapabilities.State.SUPPORTED;
                entry.capabilities.streaming = ModelCapabilities.State.SUPPORTED;
                out.add(entry);
            }
            return out;
        } catch (ProviderError pe) {
            throw pe;
        } catch (JSONException je) {
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 200,
                    "Resposta JSON inválida do Ollama /api/tags.", false);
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
                ? server.chatEndpoint : "/api/chat";
        String url = OpenAiCompatibleAdapter.applyAuthQuery(
                OpenAiCompatibleAdapter.joinUrl(server.baseUrl, path), server, apiKey);
        Map<String, String> headers = OpenAiCompatibleAdapter.buildHeaders(server, apiKey, true);

        boolean useStream = requestStreaming
                && callback != null
                && (model.capabilities == null || model.capabilities.streaming != ModelCapabilities.State.UNSUPPORTED);

        String payload;
        try {
            JSONObject body = new JSONObject();
            body.put("model", model.modelId);
            body.put("stream", useStream);
            body.put("messages", buildMessages(context));
            payload = body.toString();
        } catch (JSONException je) {
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 0,
                    "Falha ao montar payload Ollama: " + je.getMessage(), false);
        }

        if (useStream) {
            StringBuilder fullText = new StringBuilder();
            StringBuilder errBody = new StringBuilder();
            final String[] finish = {""};
            final boolean[] sawChunk = {false};

            try {
                int status = transport.executeStreaming(
                        "POST", url, headers, payload, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS,
                        server.allowLocalHttp, cancelled,
                        line -> {
                            String trimmed = line.trim();
                            if (trimmed.isEmpty()) return;
                            JSONObject obj = new JSONObject(trimmed);
                            sawChunk[0] = true;
                            JSONObject msg = obj.optJSONObject("message");
                            if (msg != null) {
                                String piece = msg.optString("content", "");
                                if (!piece.isEmpty()) {
                                    fullText.append(piece);
                                    callback.onDelta(piece);
                                }
                            }
                            if (obj.optBoolean("done", false)) {
                                finish[0] = obj.optString("done_reason", "stop");
                            }
                        }, errBody);
                if (status < 200 || status >= 300) {
                    throw ProviderError.fromHttp(status, errBody.toString(), vault);
                }
                ChatResult result = new ChatResult();
                result.text = fullText.toString();
                result.finishReason = finish[0];
                result.streamed = sawChunk[0];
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
            JSONObject obj = new JSONObject(resp.body);
            JSONObject msg = obj.optJSONObject("message");
            String text = msg != null ? msg.optString("content", "") : obj.optString("response", "");
            ChatResult res = new ChatResult();
            res.text = text;
            res.finishReason = obj.optString("done_reason", "stop");
            res.streamed = false;
            return res;
        } catch (ProviderError pe) {
            throw pe;
        } catch (JSONException je) {
            throw new ProviderError(ProviderError.Code.INCOMPATIBLE_RESPONSE, 200,
                    "Resposta JSON incompatível do servidor Ollama.", true);
        } catch (Exception e) {
            throw ProviderError.fromException(e, vault);
        }
    }

    private static JSONArray buildMessages(ContextAdapter.AdaptedContext context) throws JSONException {
        JSONArray arr = new JSONArray();
        if (context.systemInstruction != null && !context.systemInstruction.trim().isEmpty()) {
            JSONObject sys = new JSONObject();
            sys.put("role", "system");
            sys.put("content", context.systemInstruction.trim());
            arr.put(sys);
        }
        for (NeutralMessage m : context.messages) {
            JSONObject obj = new JSONObject();
            obj.put("role", "assistant".equals(m.role) ? "assistant" : "user");
            obj.put("content", m.content != null ? m.content : "");
            if (m.attachments != null && !m.attachments.isEmpty()) {
                JSONArray imgs = new JSONArray();
                for (NeutralMessage.Attachment att : m.attachments) {
                    if (att.isImage() && att.base64Data != null && !att.base64Data.isEmpty()) {
                        imgs.put(att.base64Data);
                    }
                }
                if (imgs.length() > 0) {
                    obj.put("images", imgs);
                }
            }
            arr.put(obj);
        }
        return arr;
    }
}
