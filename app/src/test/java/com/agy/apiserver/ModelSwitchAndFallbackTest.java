package com.agy.apiserver;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * End-to-end tests for MODEL_SWITCH_WITH_CONTEXT_PRESERVATION:
 * Gemini -> External 1 (OpenAI) -> External 2 (Anthropic) -> Gemini,
 * plus context compaction warnings, non-destructive quota/error handling,
 * manual retry without duplication, and opt-in cycle-free fallback.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36)
public class ModelSwitchAndFallbackTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static final class RoutingTransport implements HttpTransport {
        final List<String> receivedBodies = new ArrayList<>();
        int openAiStatus = 200;
        String openAiResponse = "{\"choices\":[{\"message\":{\"content\":\"Resposta OpenAI\"},\"finish_reason\":\"stop\"}]}";
        int anthropicStatus = 200;
        String anthropicResponse = "{\"content\":[{\"type\":\"text\",\"text\":\"Resposta Anthropic\"}],\"stop_reason\":\"end_turn\"}";

        @Override
        public Response execute(String method, String url, Map<String, String> headers,
                                String body, int connectTimeoutMs, int readTimeoutMs,
                                boolean allowLocalHttp) throws IOException, ProviderError {
            DefaultHttpTransport.validateUrlSecurity(url, allowLocalHttp);
            receivedBodies.add(body != null ? body : "");
            if (url.contains("api.openai.com")) {
                return new Response(openAiStatus, openAiResponse, "application/json");
            }
            if (url.contains("api.anthropic.com")) {
                return new Response(anthropicStatus, anthropicResponse, "application/json");
            }
            return new Response(404, "{\"error\":{\"message\":\"not found\"}}", "application/json");
        }

        @Override
        public int executeStreaming(String method, String url, Map<String, String> headers,
                                    String body, int connectTimeoutMs, int readTimeoutMs,
                                    boolean allowLocalHttp, AtomicBoolean cancelled,
                                    LineConsumer onLine, StringBuilder errorBodyOut) throws IOException, ProviderError {
            Response r = execute(method, url, headers, body, connectTimeoutMs, readTimeoutMs, allowLocalHttp);
            if (r.statusCode < 200 || r.statusCode >= 300) {
                errorBodyOut.append(r.body);
                return r.statusCode;
            }
            try {
                onLine.onLine(r.body);
            } catch (Exception e) {
                throw new IOException(e);
            }
            return r.statusCode;
        }
    }

    private CredentialVault makeVault() throws Exception {
        byte[] k = new byte[32];
        for (int i = 0; i < 32; i++) k[i] = (byte) (i + 11);
        return new CredentialVault(new File(tmp.newFolder(), "vault.json"), k);
    }

    private ApiServerStore setupTwoExternalServers(CredentialVault vault) throws Exception {
        ApiServerStore store = new ApiServerStore(new File(tmp.newFolder(), "cfg.json"));

        ApiServerConfig oai = new ApiServerConfig();
        oai.id = "srv_oai";
        oai.name = "OpenAI";
        oai.providerId = "openai";
        oai.protocol = ProviderProtocol.OPENAI_COMPATIBLE;
        oai.baseUrl = "https://api.openai.com/v1";
        oai.enabled = true;
        ModelEntry gpt = new ModelEntry();
        gpt.modelId = "gpt-4.1";
        gpt.displayName = "GPT-4.1";
        gpt.enabled = true;
        gpt.capabilities.text = ModelCapabilities.State.SUPPORTED;
        gpt.capabilities.imageInput = ModelCapabilities.State.UNKNOWN; // forces image downgrade warning
        oai.models.add(gpt);

        ApiServerConfig ant = new ApiServerConfig();
        ant.id = "srv_ant";
        ant.name = "Anthropic";
        ant.providerId = "anthropic";
        ant.protocol = ProviderProtocol.ANTHROPIC;
        ant.baseUrl = "https://api.anthropic.com/v1";
        ant.authType = AuthType.HEADER;
        ant.authHeaderName = "x-api-key";
        ant.enabled = true;
        ModelEntry claude = new ModelEntry();
        claude.modelId = "claude-sonnet-4-20250514";
        claude.displayName = "Claude Sonnet 4";
        claude.enabled = true;
        claude.capabilities.text = ModelCapabilities.State.SUPPORTED;
        claude.capabilities.contextWindow = 1024; // small window to test transparent compaction
        ant.models.add(claude);

        vault.putKey(oai.id, "sk-proj-oai-test-key");
        vault.putKey(ant.id, "sk-ant-test-key");
        store.upsertServer(oai);
        store.upsertServer(ant);
        return store;
    }

    @Test
    public void midConversationModelSwitchPreservesConversationIdHistorySystemPromptAndAttachments() throws Exception {
        CredentialVault vault = makeVault();
        ApiServerStore store = setupTwoExternalServers(vault);
        ConversationStore convStore = new ConversationStore(new File(tmp.newFolder(), "conv.json"));
        RoutingTransport transport = new RoutingTransport();

        final List<ContextAdapter.AdaptedContext> nativeContexts = new ArrayList<>();
        ChatOrchestrator orchestrator = new ChatOrchestrator(
                store, vault, convStore, new ProviderAdapterRegistry(), transport,
                (nativeRef, ctx, cb, cancelled) -> {
                    nativeContexts.add(ctx);
                    ProviderAdapter.ChatResult r = new ProviderAdapter.ChatResult();
                    r.text = "Resposta Gemini Nativo";
                    return r;
                });

        // Turn 1: Native Gemini with system instruction + image attachment
        ConversationStore.Conversation conv = convStore.createConversation(
                "Arquitetura", "Responda sempre em português técnico.", ApiServerStore.NATIVE_GEMINI_DEFAULT);
        NeutralMessage.Attachment img = new NeutralMessage.Attachment();
        img.name = "diagrama.png";
        img.mimeType = "image/png";
        img.base64Data = "iVBORw0KGgo=";

        ChatOrchestrator.SendOutcome t1 = orchestrator.sendTurn(
                conv.id, ApiServerStore.NATIVE_GEMINI_DEFAULT,
                "Analise o diagrama inicial.", Collections.singletonList(img),
                false, false, new AtomicBoolean(false), null);
        assertTrue(t1.success);
        assertEquals(conv.id, t1.conversationId);

        // Turn 2: Switch mid-conversation to OpenAI (srv_oai::gpt-4.1)
        ChatOrchestrator.SendOutcome t2 = orchestrator.sendTurn(
                conv.id, "srv_oai::gpt-4.1",
                "Agora sugira melhorias em Kotlin.", null,
                false, false, new AtomicBoolean(false), null);
        assertTrue(t2.success);
        assertEquals(conv.id, t2.conversationId);
        // OpenAI model did not have verified image support -> explicit warning & textual reference preserved
        assertTrue(t2.contextWarning.contains("imagem"));
        String oaiBody = transport.receivedBodies.get(0);
        assertTrue(oaiBody.contains("Responda sempre em português técnico."));
        assertTrue(oaiBody.contains("Analise o diagrama inicial."));
        assertTrue(oaiBody.contains("diagrama.png"));
        assertTrue(oaiBody.contains("Resposta Gemini Nativo"));

        // Turn 3: Switch mid-conversation to Anthropic (srv_ant::claude-sonnet-4-20250514)
        ChatOrchestrator.SendOutcome t3 = orchestrator.sendTurn(
                conv.id, "srv_ant::claude-sonnet-4-20250514",
                "Revise a segurança da solução.", null,
                false, false, new AtomicBoolean(false), null);
        assertTrue(t3.success);
        assertEquals(conv.id, t3.conversationId);
        String antBody = transport.receivedBodies.get(1);
        assertTrue(antBody.contains("Responda sempre em português técnico."));
        assertTrue(antBody.contains("Resposta OpenAI"));
        assertTrue(antBody.contains("Revise a segurança da solução."));

        // Turn 4: Switch back to Native Gemini
        ChatOrchestrator.SendOutcome t4 = orchestrator.sendTurn(
                conv.id, ApiServerStore.NATIVE_GEMINI_DEFAULT,
                "Resuma tudo em 3 tópicos.", null,
                false, false, new AtomicBoolean(false), null);
        assertTrue(t4.success);
        assertEquals(conv.id, t4.conversationId);
        assertEquals(2, nativeContexts.size());
        // Native Gemini receives the complete 7-message history across all 3 providers!
        assertEquals(7, nativeContexts.get(1).messages.size());

        ConversationStore.Conversation finalConv = convStore.getConversation(conv.id);
        assertNotNull(finalConv);
        assertEquals(8, finalConv.messages.size()); // 4 user + 4 assistant, zero duplication
        assertEquals("gemini_native", finalConv.messages.get(1).providerId);
        assertEquals("openai", finalConv.messages.get(3).providerId);
        assertEquals("anthropic", finalConv.messages.get(5).providerId);
        assertEquals("gemini_native", finalConv.messages.get(7).providerId);
    }

    @Test
    public void quotaErrorPreservesConversationAllowsManualSwitchRetryAndOptInFallback() throws Exception {
        CredentialVault vault = makeVault();
        ApiServerStore store = setupTwoExternalServers(vault);
        ConversationStore convStore = new ConversationStore(new File(tmp.newFolder(), "conv2.json"));
        RoutingTransport transport = new RoutingTransport();

        // Simulate OpenAI HTTP 429 insufficient_quota
        transport.openAiStatus = 429;
        transport.openAiResponse = "{\"error\":{\"message\":\"You exceeded your current quota\",\"type\":\"insufficient_quota\"}}";

        ChatOrchestrator orchestrator = new ChatOrchestrator(
                store, vault, convStore, new ProviderAdapterRegistry(), transport, null);

        // 1. Default behavior: auto-fallback is OFF -> returns structured QUOTA_EXCEEDED without losing user message
        assertFalse(store.isAutoFallbackEnabled());
        ChatOrchestrator.SendOutcome failOut = orchestrator.sendTurn(
                "", "srv_oai::gpt-4.1", "Explique coroutines.", null,
                false, false, new AtomicBoolean(false), null);
        assertFalse(failOut.success);
        assertEquals(ProviderError.Code.QUOTA_EXCEEDED, failOut.error.code);
        assertTrue(failOut.error.retryableWithAnotherModel);
        assertEquals(1, failOut.attemptedModels.size());

        ConversationStore.Conversation afterError = convStore.getConversation(failOut.conversationId);
        assertEquals(1, afterError.messages.size());
        assertEquals("Explique coroutines.", afterError.messages.get(0).content);

        // 2. Manual switch to Anthropic + retry WITHOUT duplicating user turn
        ChatOrchestrator.SendOutcome retryOut = orchestrator.sendTurn(
                failOut.conversationId, "srv_ant::claude-sonnet-4-20250514", "", null,
                true, false, new AtomicBoolean(false), null);
        assertTrue(retryOut.success);
        assertEquals("srv_ant::claude-sonnet-4-20250514", retryOut.answeredModelRef);
        assertFalse(retryOut.usedFallback);

        ConversationStore.Conversation afterRetry = convStore.getConversation(failOut.conversationId);
        assertEquals("User turn must NOT be duplicated on retry", 2, afterRetry.messages.size());
        assertEquals("Explique coroutines.", afterRetry.messages.get(0).content);
        assertEquals("Resposta Anthropic", afterRetry.messages.get(1).content);

        // 3. Opt-in automatic fallback enabled with duplicate entry to test cycle prevention
        store.setFallbackSettings(true, Arrays.asList(
                "srv_oai::gpt-4.1", "srv_ant::claude-sonnet-4-20250514", "srv_oai::gpt-4.1"));
        List<String> notices = new ArrayList<>();
        ChatOrchestrator.SendOutcome fbOut = orchestrator.sendTurn(
                failOut.conversationId, "srv_oai::gpt-4.1", "Próxima pergunta.", null,
                false, false, new AtomicBoolean(false),
                new ChatOrchestrator.Listener() {
                    @Override public void onContextWarning(String cid, String w) {}
                    @Override public void onFallbackNotice(String cid, String f, String t, String r) {
                        notices.add(f + "->" + t);
                    }
                    @Override public void onStreamDelta(String cid, String rid, String d) {}
                });
        assertTrue(fbOut.success);
        assertTrue(fbOut.usedFallback);
        assertEquals("srv_ant::claude-sonnet-4-20250514", fbOut.answeredModelRef);
        assertEquals(Arrays.asList("srv_oai::gpt-4.1", "srv_ant::claude-sonnet-4-20250514"), fbOut.attemptedModels);
        assertEquals(1, notices.size());
    }

    @Test
    public void contextAdapterCompactsTransparentlyWhenSwitchingToSmallerContextWindow() {
        ConversationStore.Conversation conv = new ConversationStore.Conversation();
        conv.id = "conv_big";
        conv.systemInstruction = "Instrução crítica";
        String bigBlock = new String(new char[1800]).replace('\0', 'A');
        for (int i = 0; i < 6; i++) {
            NeutralMessage m = new NeutralMessage();
            m.id = "m_" + i;
            m.role = (i % 2 == 0) ? "user" : "assistant";
            m.content = "Turno " + i + ": " + bigBlock;
            conv.messages.add(m);
        }

        ModelCapabilities smallCaps = new ModelCapabilities();
        smallCaps.contextWindow = 1024;
        ContextAdapter.AdaptedContext adapted = ContextAdapter.prepare(conv, smallCaps);

        assertTrue(adapted.compacted);
        assertTrue(adapted.omittedMessages > 0);
        assertEquals("Instrução crítica", adapted.systemInstruction);
        assertTrue(adapted.warningMessage.contains("compactadas"));
        // Latest message is ALWAYS preserved verbatim
        assertTrue(adapted.messages.get(adapted.messages.size() - 1).content.startsWith("Turno 5:"));
    }
}
