package com.agy.apiserver;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36)
public class ProviderAdaptersTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    static final class MockTransport implements HttpTransport {
        String lastMethod;
        String lastUrl;
        Map<String, String> lastHeaders;
        String lastBody;
        int nextStatus = 200;
        String nextBody = "{}";
        List<String> nextStreamLines = new ArrayList<>();

        @Override
        public Response execute(String method, String url, Map<String, String> headers,
                                String body, int connectTimeoutMs, int readTimeoutMs,
                                boolean allowLocalHttp) throws IOException, ProviderError {
            DefaultHttpTransport.validateUrlSecurity(url, allowLocalHttp);
            this.lastMethod = method;
            this.lastUrl = url;
            this.lastHeaders = headers;
            this.lastBody = body;
            return new Response(nextStatus, nextBody, "application/json");
        }

        @Override
        public int executeStreaming(String method, String url, Map<String, String> headers,
                                    String body, int connectTimeoutMs, int readTimeoutMs,
                                    boolean allowLocalHttp, AtomicBoolean cancelled,
                                    LineConsumer onLine, StringBuilder errorBodyOut) throws IOException, ProviderError {
            DefaultHttpTransport.validateUrlSecurity(url, allowLocalHttp);
            this.lastMethod = method;
            this.lastUrl = url;
            this.lastHeaders = headers;
            this.lastBody = body;
            if (nextStatus < 200 || nextStatus >= 300) {
                errorBodyOut.append(nextBody);
                return nextStatus;
            }
            try {
                for (String l : nextStreamLines) {
                    if (cancelled != null && cancelled.get()) break;
                    onLine.onLine(l);
                }
            } catch (Exception e) {
                throw new IOException(e);
            }
            return nextStatus;
        }
    }

    private CredentialVault makeVault() throws Exception {
        byte[] k = new byte[32];
        for (int i = 0; i < 32; i++) k[i] = (byte) (i + 3);
        return new CredentialVault(new File(tmp.newFolder(), "vault.json"), k);
    }

    @Test
    public void openAiAdapterDiscoversModelsStreamsSseAndAppliesCustomHeaders() throws Exception {
        MockTransport mock = new MockTransport();
        CredentialVault vault = makeVault();
        OpenAiCompatibleAdapter adapter = new OpenAiCompatibleAdapter();

        ApiServerConfig server = new ApiServerConfig();
        server.id = "srv_or";
        server.providerId = "openrouter";
        server.protocol = ProviderProtocol.OPENAI_COMPATIBLE;
        server.baseUrl = "https://openrouter.ai/api/v1";
        server.authType = AuthType.BEARER;
        server.customHeaders.put("HTTP-Referer", "https://antigravity.local");

        mock.nextBody = "{\"data\":[{\"id\":\"openai/gpt-4.1\",\"name\":\"GPT-4.1\",\"context_length\":128000,\"architecture\":{\"input_modalities\":[\"text\",\"image\"]}}]}";
        ProviderAdapter.TestResult tr = adapter.testConnection(server, "sk-or-testkey", mock, vault);
        assertEquals(ServerStatus.CONNECTED, tr.status);
        assertEquals(1, tr.discoveredCount);
        assertEquals("Bearer sk-or-testkey", mock.lastHeaders.get("Authorization"));
        assertEquals("https://antigravity.local", mock.lastHeaders.get("HTTP-Referer"));
        assertEquals(ModelCapabilities.State.SUPPORTED, tr.discoveredModels.get(0).capabilities.imageInput);
        assertEquals(128000, tr.discoveredModels.get(0).capabilities.contextWindow);

        // Streaming SSE test
        mock.nextStreamLines.clear();
        mock.nextStreamLines.add("data: {\"choices\":[{\"delta\":{\"content\":\"Olá \"},\"finish_reason\":null}]}");
        mock.nextStreamLines.add("data: {\"choices\":[{\"delta\":{\"content\":\"mundo!\"},\"finish_reason\":\"stop\"}]}");
        mock.nextStreamLines.add("data: [DONE]");

        ContextAdapter.AdaptedContext ctx = new ContextAdapter.AdaptedContext();
        ctx.systemInstruction = "Seja conciso";
        NeutralMessage u = new NeutralMessage();
        u.role = "user";
        u.content = "Diga olá";
        ctx.messages.add(u);

        StringBuilder streamed = new StringBuilder();
        ProviderAdapter.ChatResult res = adapter.sendChat(
                server, tr.discoveredModels.get(0), "sk-or-testkey", ctx, true,
                streamed::append, new AtomicBoolean(false), mock, vault);

        assertTrue(res.streamed);
        assertEquals("Olá mundo!", res.text);
        assertEquals("Olá mundo!", streamed.toString());
        assertTrue(mock.lastBody.contains("\"system\""));
        assertTrue(mock.lastBody.contains("Seja conciso"));
    }

    @Test
    public void anthropicNativeAdapterUsesXApiKeyVersionHeaderAndMessagesSchema() throws Exception {
        MockTransport mock = new MockTransport();
        CredentialVault vault = makeVault();
        AnthropicAdapter adapter = new AnthropicAdapter();

        ApiServerConfig server = new ApiServerConfig();
        server.id = "srv_ant";
        server.providerId = "anthropic";
        server.protocol = ProviderProtocol.ANTHROPIC;
        server.baseUrl = "https://api.anthropic.com/v1";
        server.authType = AuthType.HEADER;
        server.authHeaderName = "x-api-key";

        mock.nextStreamLines.add("event: content_block_delta");
        mock.nextStreamLines.add("data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"Claude \"}}");
        mock.nextStreamLines.add("data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"respondeu!\"}}");
        mock.nextStreamLines.add("data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"}}");

        ModelEntry model = new ModelEntry();
        model.modelId = "claude-sonnet-4-20250514";
        model.capabilities.streaming = ModelCapabilities.State.SUPPORTED;

        ContextAdapter.AdaptedContext ctx = new ContextAdapter.AdaptedContext();
        ctx.systemInstruction = "Responda em PT-BR";
        NeutralMessage u1 = new NeutralMessage();
        u1.role = "user";
        u1.content = "Parte 1";
        NeutralMessage u2 = new NeutralMessage();
        u2.role = "user";
        u2.content = "Parte 2";
        ctx.messages.add(u1);
        ctx.messages.add(u2);

        StringBuilder streamed = new StringBuilder();
        ProviderAdapter.ChatResult res = adapter.sendChat(
                server, model, "sk-ant-testkey", ctx, true,
                streamed::append, new AtomicBoolean(false), mock, vault);

        assertEquals("https://api.anthropic.com/v1/messages", mock.lastUrl);
        assertEquals("sk-ant-testkey", mock.lastHeaders.get("x-api-key"));
        assertEquals("2023-06-01", mock.lastHeaders.get("anthropic-version"));
        // Verify consecutive user turns were merged into a single Anthropic user turn
        JSONObject sent = new JSONObject(mock.lastBody);
        assertEquals("Responda em PT-BR", sent.getString("system"));
        assertEquals(1, sent.getJSONArray("messages").length());
        assertEquals("Claude respondeu!", res.text);
        assertEquals("end_turn", res.finishReason);
    }

    @Test
    public void geminiRestAdapterDiscoversModelsAndStreamsSse() throws Exception {
        MockTransport mock = new MockTransport();
        CredentialVault vault = makeVault();
        GeminiRestAdapter adapter = new GeminiRestAdapter();

        ApiServerConfig server = new ApiServerConfig();
        server.id = "srv_gem";
        server.providerId = "gemini";
        server.protocol = ProviderProtocol.GEMINI_REST;
        server.baseUrl = "https://generativelanguage.googleapis.com/v1beta";
        server.authType = AuthType.HEADER;
        server.authHeaderName = "x-goog-api-key";

        mock.nextBody = "{\"models\":[{\"name\":\"models/gemini-2.5-flash\",\"displayName\":\"Gemini 2.5 Flash\",\"inputTokenLimit\":1048576,\"supportedGenerationMethods\":[\"generateContent\"]},{\"name\":\"models/embedding-001\",\"supportedGenerationMethods\":[\"embedContent\"]}]}";
        List<ModelEntry> discovered = adapter.discoverModels(server, "AIzaTestKey1234567890", mock, vault);
        assertEquals(1, discovered.size());
        assertEquals("gemini-2.5-flash", discovered.get(0).modelId);
        assertEquals(1048576, discovered.get(0).capabilities.contextWindow);

        mock.nextStreamLines.add("data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Gemini OK\"}]},\"finishReason\":\"STOP\"}]}");
        ContextAdapter.AdaptedContext ctx = new ContextAdapter.AdaptedContext();
        ctx.systemInstruction = "Sistema Gemini";
        NeutralMessage u = new NeutralMessage();
        u.role = "user";
        u.content = "Oi";
        ctx.messages.add(u);

        ProviderAdapter.ChatResult res = adapter.sendChat(
                server, discovered.get(0), "AIzaTestKey1234567890", ctx, true,
                chunk -> {}, new AtomicBoolean(false), mock, vault);
        assertTrue(mock.lastUrl.contains("/models/gemini-2.5-flash:streamGenerateContent?alt=sse"));
        assertEquals("AIzaTestKey1234567890", mock.lastHeaders.get("x-goog-api-key"));
        assertEquals("Gemini OK", res.text);
    }

    @Test
    public void ollamaAndCustomAdaptersWorkWithLocalHttpOptInAndHttpsSecurity() throws Exception {
        MockTransport mock = new MockTransport();
        CredentialVault vault = makeVault();

        // 1. Remote HTTP MUST ALWAYS BE REJECTED
        try {
            DefaultHttpTransport.validateUrlSecurity("http://api.example.com/v1/models", true);
            fail("Remote HTTP must be rejected even if allowLocalHttp is true");
        } catch (ProviderError pe) {
            assertEquals(ProviderError.Code.INSECURE_URL, pe.code);
        }

        // 2. Local HTTP rejected without explicit opt-in
        try {
            DefaultHttpTransport.validateUrlSecurity("http://127.0.0.1:11434/api/tags", false);
            fail("Local HTTP must require explicit allowLocalHttp opt-in");
        } catch (ProviderError pe) {
            assertEquals(ProviderError.Code.INSECURE_URL, pe.code);
        }

        // 3. Ollama local HTTP works when allowLocalHttp=true
        OllamaAdapter ollama = new OllamaAdapter();
        ApiServerConfig ollamaSrv = new ApiServerConfig();
        ollamaSrv.id = "srv_oll";
        ollamaSrv.providerId = "ollama";
        ollamaSrv.protocol = ProviderProtocol.OLLAMA;
        ollamaSrv.baseUrl = "http://127.0.0.1:11434";
        ollamaSrv.authType = AuthType.NONE;
        ollamaSrv.allowLocalHttp = true;

        mock.nextBody = "{\"models\":[{\"name\":\"llama3.2:latest\"}]}";
        List<ModelEntry> oModels = ollama.discoverModels(ollamaSrv, "", mock, vault);
        assertEquals(1, oModels.size());
        assertEquals("llama3.2:latest", oModels.get(0).modelId);

        mock.nextStreamLines.add("{\"message\":{\"role\":\"assistant\",\"content\":\"Local \"},\"done\":false}");
        mock.nextStreamLines.add("{\"message\":{\"role\":\"assistant\",\"content\":\"Ollama!\"},\"done\":true,\"done_reason\":\"stop\"}");
        ContextAdapter.AdaptedContext ctx = new ContextAdapter.AdaptedContext();
        NeutralMessage m = new NeutralMessage();
        m.role = "user";
        m.content = "Ping";
        ctx.messages.add(m);
        ProviderAdapter.ChatResult oRes = ollama.sendChat(
                ollamaSrv, oModels.get(0), "", ctx, true,
                chunk -> {}, new AtomicBoolean(false), mock, vault);
        assertEquals("Local Ollama!", oRes.text);

        // 4. Custom HTTP adapter tolerant response extraction
        CustomHttpAdapter custom = new CustomHttpAdapter();
        ApiServerConfig customSrv = new ApiServerConfig();
        customSrv.id = "srv_custom";
        customSrv.protocol = ProviderProtocol.CUSTOM_HTTP;
        customSrv.baseUrl = "https://gateway.internal.example/infer";
        customSrv.authType = AuthType.QUERY_PARAM;
        customSrv.authQueryParam = "api_key";

        mock.nextBody = "{\"output\":\"Resposta customizada\"}";
        ModelEntry cm = new ModelEntry();
        cm.modelId = "custom-v1";
        ProviderAdapter.ChatResult cRes = custom.sendChat(
                customSrv, cm, "mysecret", ctx, false, null, new AtomicBoolean(false), mock, vault);
        assertTrue(mock.lastUrl.contains("api_key=mysecret"));
        assertEquals("Resposta customizada", cRes.text);
        assertFalse(vault.redactSecrets(mock.lastUrl).contains("mysecret"));
    }
}
