package com.agy.apiserver;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Individual model bound unambiguously to a single ApiServerConfig.
 * Tracks separate lifecycle states: discovered, registered, accessible, tested, enabled, unavailable.
 */
public final class ModelEntry {

    public String id;
    public String serverId;
    public String modelId;
    public String displayName;

    public boolean discovered;
    public boolean registered;
    public ModelCapabilities.State accessible = ModelCapabilities.State.UNKNOWN;
    public boolean tested;
    public boolean enabled;
    public boolean unavailable;
    public boolean manualOverride;
    public String lastError = "";
    public long lastTestedAt = 0L;
    public ModelCapabilities capabilities = new ModelCapabilities();

    public static String compositeId(String serverId, String modelId) {
        return serverId + "::" + modelId;
    }

    public ModelEntry copy() {
        ModelEntry m = new ModelEntry();
        m.id = this.id;
        m.serverId = this.serverId;
        m.modelId = this.modelId;
        m.displayName = this.displayName;
        m.discovered = this.discovered;
        m.registered = this.registered;
        m.accessible = this.accessible;
        m.tested = this.tested;
        m.enabled = this.enabled;
        m.unavailable = this.unavailable;
        m.manualOverride = this.manualOverride;
        m.lastError = this.lastError;
        m.lastTestedAt = this.lastTestedAt;
        m.capabilities = this.capabilities != null ? this.capabilities.copy() : new ModelCapabilities();
        return m;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id != null ? id : compositeId(serverId, modelId));
        o.put("serverId", serverId != null ? serverId : "");
        o.put("modelId", modelId != null ? modelId : "");
        o.put("displayName", displayName != null && !displayName.isEmpty() ? displayName : modelId);
        o.put("discovered", discovered);
        o.put("registered", registered);
        o.put("accessible", accessible != null ? accessible.id : "unknown");
        o.put("tested", tested);
        o.put("enabled", enabled);
        o.put("unavailable", unavailable);
        o.put("manualOverride", manualOverride);
        o.put("lastError", lastError != null ? lastError : "");
        o.put("lastTestedAt", lastTestedAt);
        o.put("capabilities", (capabilities != null ? capabilities : new ModelCapabilities()).toJson());
        return o;
    }

    public static ModelEntry fromJson(JSONObject o) {
        ModelEntry m = new ModelEntry();
        if (o == null) return m;
        m.serverId = o.optString("serverId", "");
        m.modelId = o.optString("modelId", "");
        m.id = o.optString("id", compositeId(m.serverId, m.modelId));
        m.displayName = o.optString("displayName", m.modelId);
        m.discovered = o.optBoolean("discovered", false);
        m.registered = o.optBoolean("registered", true);
        m.accessible = ModelCapabilities.State.fromId(o.optString("accessible", "unknown"));
        m.tested = o.optBoolean("tested", false);
        m.enabled = o.optBoolean("enabled", false);
        m.unavailable = o.optBoolean("unavailable", false);
        m.manualOverride = o.optBoolean("manualOverride", false);
        m.lastError = o.optString("lastError", "");
        m.lastTestedAt = o.optLong("lastTestedAt", 0L);
        m.capabilities = ModelCapabilities.fromJson(o.optJSONObject("capabilities"));
        return m;
    }
}
