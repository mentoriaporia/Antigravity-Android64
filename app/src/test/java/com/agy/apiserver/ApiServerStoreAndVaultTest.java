package com.agy.apiserver;

import com.agy.util.IoUtil;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileInputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36)
public class ApiServerStoreAndVaultTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private byte[] fixedAes256Key() {
        byte[] key = new byte[32];
        for (int i = 0; i < key.length; i++) key[i] = (byte) (i + 7);
        return key;
    }

    @Test
    public void vaultEncryptsKeysWithAesGcmAndNeverWritesPlaintextToDisk() throws Exception {
        File vaultFile = new File(tmp.newFolder("vault"), "apiserver_vault.json");
        String secret1 = "sk-ant-api03-SUPERSECRETKEY9876543210";
        String secret2 = "sk-or-v1-ANOTHERSECRETTOKEN1234567890";

        CredentialVault vault = new CredentialVault(vaultFile, fixedAes256Key());
        vault.putKey("srv_1", secret1);
        vault.putKey("srv_2", secret2);

        String diskText = IoUtil.readAll(new FileInputStream(vaultFile), "UTF-8");
        assertEquals("AES/GCM/NoPadding", new org.json.JSONObject(diskText).getString("alg"));
        assertFalse("Vault file must NEVER contain raw API key", diskText.contains(secret1));
        assertFalse("Vault file must NEVER contain raw API key", diskText.contains(secret2));

        // Reload from disk and verify lossless decryption
        CredentialVault reloaded = new CredentialVault(vaultFile, fixedAes256Key());
        assertEquals(secret1, reloaded.getKey("srv_1"));
        assertEquals(secret2, reloaded.getKey("srv_2"));
        assertEquals("sk-a••••3210", reloaded.getMaskedKey("srv_1"));

        // Redaction scrubs known secrets, bearer tokens, and query params
        String leaked = "Error with " + secret1 + " Authorization: Bearer sk-xyz999888777 ?key=AIzaSySecretValue123";
        String scrubbed = reloaded.redactSecrets(leaked);
        assertFalse(scrubbed.contains(secret1));
        assertFalse(scrubbed.contains("sk-xyz999888777"));
        assertFalse(scrubbed.contains("AIzaSySecretValue123"));
        assertTrue(scrubbed.contains("[REDACTED]"));

        // Deleting a key removes it immediately from memory & disk
        reloaded.removeKey("srv_1");
        assertFalse(reloaded.hasKey("srv_1"));
        CredentialVault afterDelete = new CredentialVault(vaultFile, fixedAes256Key());
        assertEquals("", afterDelete.getKey("srv_1"));
        assertEquals(secret2, afterDelete.getKey("srv_2"));
    }

    @Test
    public void multipleIndependentServersOfSameProviderPersistAndAvoidOrphans() throws Exception {
        File cfgFile = new File(tmp.newFolder("cfg"), "apiserver_config.json");
        File convFile = new File(tmp.newFolder("conv"), "apiserver_conversations.json");
        File vaultFile = new File(tmp.newFolder("v2"), "apiserver_vault.json");

        ApiServerStore store = new ApiServerStore(cfgFile);
        ConversationStore convStore = new ConversationStore(convFile);
        CredentialVault vault = new CredentialVault(vaultFile, fixedAes256Key());

        assertFalse("Auto fallback must be OFF by default", store.isAutoFallbackEnabled());

        ApiServerConfig personal = new ApiServerConfig();
        personal.id = "srv_openai_personal";
        personal.name = "OpenAI Pessoal";
        personal.providerId = "openai";
        personal.protocol = ProviderProtocol.OPENAI_COMPATIBLE;
        personal.baseUrl = "https://api.openai.com/v1";
        personal.enabled = true;
        ModelEntry m1 = new ModelEntry();
        m1.modelId = "gpt-4.1";
        m1.displayName = "GPT-4.1 (Pessoal)";
        m1.enabled = true;
        personal.models.add(m1);

        ApiServerConfig work = new ApiServerConfig();
        work.id = "srv_openai_work";
        work.name = "OpenAI Trabalho";
        work.providerId = "openai";
        work.protocol = ProviderProtocol.OPENAI_COMPATIBLE;
        work.baseUrl = "https://api.openai.com/v1";
        work.enabled = true;
        ModelEntry m2 = new ModelEntry();
        m2.modelId = "gpt-4.1";
        m2.displayName = "GPT-4.1 (Trabalho)";
        m2.enabled = true;
        work.models.add(m2);

        vault.putKey(personal.id, "sk-proj-personalkey1111111111");
        vault.putKey(work.id, "sk-proj-workkey2222222222");
        store.upsertServer(personal);
        store.upsertServer(work);

        // Verify config JSON NEVER contains API keys
        String cfgDisk = IoUtil.readAll(new FileInputStream(cfgFile), "UTF-8");
        assertFalse(cfgDisk.contains("sk-proj-personalkey"));
        assertFalse(cfgDisk.contains("sk-proj-workkey"));

        // Verify selector distinguishes both servers unambiguously via composite IDs
        List<ApiServerStore.ResolvedModel> selector = store.listEnabledSelectorModels();
        assertEquals(2, selector.size());
        assertEquals("srv_openai_personal::gpt-4.1", selector.get(0).model.id);
        assertEquals("srv_openai_work::gpt-4.1", selector.get(1).model.id);

        // Create a conversation referencing the personal model
        ConversationStore.Conversation conv = convStore.createConversation("Teste", "", "srv_openai_personal::gpt-4.1");
        NeutralMessage msg = new NeutralMessage();
        msg.role = "user";
        msg.content = "Mensagem importante";
        convStore.appendMessage(conv.id, msg, "srv_openai_personal::gpt-4.1");

        store.setActiveModelRef("srv_openai_personal::gpt-4.1");
        store.setFallbackSettings(true, Arrays.asList("srv_openai_personal::gpt-4.1", "srv_openai_work::gpt-4.1"));

        // Delete personal server & wipe key -> no orphan in selector/active/fallback, conversation preserved!
        vault.removeKey(personal.id);
        assertTrue(store.deleteServer(personal.id));

        assertFalse(vault.hasKey(personal.id));
        assertNull(store.getServer(personal.id));
        assertEquals(1, store.listEnabledSelectorModels().size());
        assertEquals("srv_openai_work::gpt-4.1", store.listEnabledSelectorModels().get(0).model.id);
        assertEquals(ApiServerStore.NATIVE_GEMINI_DEFAULT, store.getActiveModelRef());
        assertEquals(Collections.singletonList("srv_openai_work::gpt-4.1"), store.getFallbackOrder());

        // Conversation history MUST survive server deletion
        ConversationStore.Conversation surviving = convStore.getConversation(conv.id);
        assertNotNull(surviving);
        assertEquals(1, surviving.messages.size());
        assertEquals("Mensagem importante", surviving.messages.get(0).content);

        // Reload store from disk and verify full persistence
        ApiServerStore reloaded = new ApiServerStore(cfgFile);
        assertEquals(1, reloaded.listServers().size());
        assertEquals("OpenAI Trabalho", reloaded.listServers().get(0).name);
    }

    @Test
    public void refreshingDiscoveredModelsPreservesManualOverridesAndManualModels() {
        ApiServerConfig server = new ApiServerConfig();
        server.id = "srv_1";

        ModelEntry manual = new ModelEntry();
        manual.serverId = "srv_1";
        manual.modelId = "my-custom-finetune";
        manual.id = ModelEntry.compositeId("srv_1", "my-custom-finetune");
        manual.displayName = "Meu Modelo Privado";
        manual.registered = true;
        manual.manualOverride = true;
        manual.enabled = true;

        ModelEntry editedDiscovered = new ModelEntry();
        editedDiscovered.serverId = "srv_1";
        editedDiscovered.modelId = "gpt-4o";
        editedDiscovered.id = ModelEntry.compositeId("srv_1", "gpt-4o");
        editedDiscovered.displayName = "GPT-4o Renomeado";
        editedDiscovered.discovered = true;
        editedDiscovered.manualOverride = true;
        editedDiscovered.enabled = true;

        server.models.add(manual);
        server.models.add(editedDiscovered);

        ModelEntry fresh1 = new ModelEntry();
        fresh1.modelId = "gpt-4o";
        fresh1.displayName = "gpt-4o";
        fresh1.discovered = true;
        fresh1.enabled = false;

        ModelEntry fresh2 = new ModelEntry();
        fresh2.modelId = "gpt-4.1-mini";
        fresh2.displayName = "gpt-4.1-mini";
        fresh2.discovered = true;
        fresh2.enabled = false;

        ApiServerManager.mergeDiscoveredModelsPreservingManual(server, Arrays.asList(fresh1, fresh2));

        assertEquals(3, server.models.size());
        ModelEntry keptManual = server.findModel("my-custom-finetune");
        assertNotNull(keptManual);
        assertEquals("Meu Modelo Privado", keptManual.displayName);
        assertTrue(keptManual.enabled);

        ModelEntry keptEdited = server.findModel("gpt-4o");
        assertNotNull(keptEdited);
        assertEquals("GPT-4o Renomeado", keptEdited.displayName);
        assertTrue(keptEdited.enabled);

        ModelEntry newlyFound = server.findModel("gpt-4.1-mini");
        assertNotNull(newlyFound);
        assertFalse("Freshly discovered model must not auto-enable without user choice", newlyFound.enabled);
    }
}
