package com.agy.apiserver;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Persisted configuration for a single external AI server.
 * Credentials are NEVER stored in this object; they live exclusively in CredentialVault.
 */
public final class ApiServerConfig {

    public String id = "";
    public String name = "";
    public String providerId = "custom";
    public ProviderProtocol protocol = ProviderProtocol.OPENAI_COMPATIBLE;
    public String baseUrl = "";
    public String chatEndpoint = "";
    public String modelsEndpoint = "";
    public AuthType authType = AuthType.BEARER;
    public String authHeaderName = "Authorization";
    public String authQueryParam = "key";
    public Map<String, String> customHeaders = new LinkedHashMap<>();
    public boolean enabled = true;
    public boolean allowLocalHttp = false;
    public ServerStatus status = ServerStatus.PENDING_TEST;
    public String statusMessage = "";
    public long lastTestedAt = 0L;
    public List<ModelEntry> models = new ArrayList<>();

    public ApiServerConfig copy() {
        ApiServerConfig c = new ApiServerConfig();
        c.id = this.id;
        c.name = this.name;
        c.providerId = this.providerId;
        c.protocol = this.protocol;
        c.baseUrl = this.baseUrl;
        c.chatEndpoint = this.chatEndpoint;
        c.modelsEndpoint = this.modelsEndpoint;
        c.authType = this.authType;
        c.authHeaderName = this.authHeaderName;
        c.authQueryParam = this.authQueryParam;
        c.customHeaders = new LinkedHashMap<>(this.customHeaders);
        c.enabled = this.enabled;
        c.allowLocalHttp = this.allowLocalHttp;
        c.status = this.status;
        c.statusMessage = this.statusMessage;
        c.lastTestedAt = this.lastTestedAt;
        c.models = new ArrayList<>();
        for (ModelEntry m : this.models) {
            c.models.add(m.copy());
        }
        return c;
    }

    public ModelEntry findModel(String modelIdOrComposite) {
        if (modelIdOrComposite == null) return null;
        for (ModelEntry m : models) {
            if (modelIdOrComposite.equals(m.id) || modelIdOrComposite.equals(m.modelId)) {
                return m;
            }
        }
        return null;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("name", name);
        o.put("providerId", providerId);
        o.put("protocol", protocol != null ? protocol.id : ProviderProtocol.OPENAI_COMPATIBLE.id);
        o.put("baseUrl", baseUrl);
        o.put("chatEndpoint", chatEndpoint != null ? chatEndpoint : "");
        o.put("modelsEndpoint", modelsEndpoint != null ? modelsEndpoint : "");
        o.put("authType", authType != null ? authType.id : AuthType.BEARER.id);
        o.put("authHeaderName", authHeaderName != null ? authHeaderName : "Authorization");
        o.put("authQueryParam", authQueryParam != null ? authQueryParam : "key");
        JSONObject hdrs = new JSONObject();
        for (Map.Entry<String, String> e : customHeaders.entrySet()) {
            if (e.getKey() != null && !e.getKey().trim().isEmpty()) {
                hdrs.put(e.getKey().trim(), e.getValue() != null ? e.getValue() : "");
            }
        }
        o.put("customHeaders", hdrs);
        o.put("enabled", enabled);
        o.put("allowLocalHttp", allowLocalHttp);
        o.put("status", status != null ? status.id : ServerStatus.PENDING_TEST.id);
        o.put("statusLabel", status != null ? status.label : ServerStatus.PENDING_TEST.label);
        o.put("statusMessage", statusMessage != null ? statusMessage : "");
        o.put("lastTestedAt", lastTestedAt);
        JSONArray arr = new JSONArray();
        for (ModelEntry m : models) {
            arr.put(m.toJson());
        }
        o.put("models", arr);
        return o;
    }

    public static ApiServerConfig fromJson(JSONObject o) {
        ApiServerConfig c = new ApiServerConfig();
        if (o == null) return c;
        c.id = o.optString("id", "");
        c.name = o.optString("name", "");
        c.providerId = o.optString("providerId", "custom");
        c.protocol = ProviderProtocol.fromId(o.optString("protocol", "openai_compatible"));
        c.baseUrl = o.optString("baseUrl", "").trim();
        c.chatEndpoint = o.optString("chatEndpoint", "").trim();
        c.modelsEndpoint = o.optString("modelsEndpoint", "").trim();
        c.authType = AuthType.fromId(o.optString("authType", "bearer"));
        c.authHeaderName = o.optString("authHeaderName", "Authorization");
        c.authQueryParam = o.optString("authQueryParam", "key");
        JSONObject hdrs = o.optJSONObject("customHeaders");
        if (hdrs != null) {
            Iterator<String> it = hdrs.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (k != null && !k.trim().isEmpty()) {
                    c.customHeaders.put(k.trim(), hdrs.optString(k, ""));
                }
            }
        }
        c.enabled = o.optBoolean("enabled", true);
        c.allowLocalHttp = o.optBoolean("allowLocalHttp", false);
        c.status = ServerStatus.fromId(o.optString("status", "pending_test"));
        c.statusMessage = o.optString("statusMessage", "");
        c.lastTestedAt = o.optLong("lastTestedAt", 0L);
        JSONArray arr = o.optJSONArray("models");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject mo = arr.optJSONObject(i);
                if (mo != null) {
                    ModelEntry entry = ModelEntry.fromJson(mo);
                    entry.serverId = c.id;
                    if (entry.modelId != null && !entry.modelId.isEmpty()) {
                        entry.id = ModelEntry.compositeId(c.id, entry.modelId);
                        c.models.add(entry);
                    }
                }
            }
        }
        return c;
    }
}
