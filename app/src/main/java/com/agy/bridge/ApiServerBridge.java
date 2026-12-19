package com.agy.bridge;

import android.content.Context;

import com.agy.apiserver.ApiServerManager;

/**
 * Thin native bridge facade delegating APIServer operations from AndroidBridge
 * to ApiServerManager without exposing secrets.
 */
public final class ApiServerBridge {

    private final Context appContext;

    public ApiServerBridge(Context appContext) {
        this.appContext = appContext.getApplicationContext();
    }

    private ApiServerManager mgr() {
        return ApiServerManager.getInstance(appContext);
    }

    public String getStateJson() {
        return mgr().getStateJson();
    }

    public String detectProvider(String apiKey, String baseUrlHint) {
        return mgr().detectProviderJson(apiKey, baseUrlHint);
    }

    public String saveServer(String payloadJson) {
        return mgr().saveServerJson(payloadJson);
    }

    public String deleteServer(String serverId) {
        return mgr().deleteServerJson(serverId);
    }

    public String toggleServer(String serverId, boolean enabled) {
        return mgr().toggleServerJson(serverId, enabled);
    }

    public void testServer(String serverId, String requestId) {
        mgr().testServerAsync(serverId, requestId);
    }

    public void discoverModels(String serverId, String requestId) {
        mgr().discoverModelsAsync(serverId, requestId);
    }

    public String upsertModel(String serverId, String modelJson) {
        return mgr().upsertModelJson(serverId, modelJson);
    }

    public String toggleModel(String serverId, String modelId, boolean enabled) {
        return mgr().toggleModelJson(serverId, modelId, enabled);
    }

    public String deleteModel(String serverId, String modelId) {
        return mgr().deleteModelJson(serverId, modelId);
    }

    public void testModel(String serverId, String modelId, String requestId) {
        mgr().testModelAsync(serverId, modelId, requestId);
    }

    public String setActiveModel(String modelRef, String conversationId) {
        return mgr().setActiveModelJson(modelRef, conversationId);
    }

    public String setFallbackSettings(boolean enabled, String orderJson) {
        return mgr().setFallbackSettingsJson(enabled, orderJson);
    }

    public String listConversations() {
        return mgr().listConversationsJson();
    }

    public String createConversation(String title, String systemInstruction, String initialModelRef) {
        return mgr().createConversationJson(title, systemInstruction, initialModelRef);
    }

    public String getConversation(String conversationId) {
        return mgr().getConversationJson(conversationId);
    }

    public String deleteConversation(String conversationId) {
        return mgr().deleteConversationJson(conversationId);
    }

    public String updateSystemInstruction(String conversationId, String systemInstruction) {
        return mgr().updateSystemInstructionJson(conversationId, systemInstruction);
    }

    public String sendChatMessage(String payloadJson) {
        return mgr().sendChatMessageAsync(payloadJson);
    }

    public boolean cancelChatRequest(String requestId) {
        return mgr().cancelChatRequest(requestId);
    }
}
