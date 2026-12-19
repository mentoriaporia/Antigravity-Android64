package com.agy.apiserver;

import android.content.Context;
import android.util.Log;

import com.agy.util.AtomicFileWriter;
import com.agy.util.IoUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Atomic JSON persistence for APIServer configurations, enabled models,
 * active model selection, and opt-in fallback preferences.
 *
 * Never stores API keys; keys are owned exclusively by CredentialVault.
 */
public final class ApiServerStore {

    private static final String TAG = "ApiServerStore";
    private static final String CONFIG_FILE = "apiserver_config.json";
    private static final int SCHEMA_VERSION = 1;

    public static final String NATIVE_GEMINI_DEFAULT = "native::gemini-4-carbon";

    private final File configFile;
    private final Object lock = new Object();

    private final Map<String, ApiServerConfig> servers = new LinkedHashMap<>();
    private String activeModelRef = NATIVE_GEMINI_DEFAULT;
    private boolean autoFallbackEnabled = false; // Explicitly OFF by default per spec
    private final List<String> fallbackOrder = new ArrayList<>();
    private boolean loaded = false;

    public ApiServerStore(Context context) {
        this(new File(new File(context.getFilesDir(), ".agy_apiserver"), CONFIG_FILE));
    }

    /** Package-private constructor for deterministic unit tests. */
    ApiServerStore(File configFile) {
        this.configFile = configFile;
    }

    public List<ApiServerConfig> listServers() {
        synchronized (lock) {
            ensureLoadedLocked();
            List<ApiServerConfig> out = new ArrayList<>();
            for (ApiServerConfig s : servers.values()) {
                out.add(s.copy());
            }
            return out;
        }
    }

    public ApiServerConfig getServer(String serverId) {
        if (serverId == null || serverId.isEmpty()) return null;
        synchronized (lock) {
            ensureLoadedLocked();
            ApiServerConfig s = servers.get(serverId);
            return s != null ? s.copy() : null;
        }
    }

    public void upsertServer(ApiServerConfig server) throws IOException {
        if (server == null || server.id == null || server.id.trim().isEmpty()) {
            throw new IllegalArgumentException("server id required");
        }
        synchronized (lock) {
            ensureLoadedLocked();
            ApiServerConfig copy = server.copy();
            for (ModelEntry m : copy.models) {
                m.serverId = copy.id;
                m.id = ModelEntry.compositeId(copy.id, m.modelId);
            }
            servers.put(copy.id, copy);
            sanitizeReferencesLocked();
            persistLocked();
        }
    }

    public boolean deleteServer(String serverId) throws IOException {
        if (serverId == null || serverId.isEmpty()) return false;
        synchronized (lock) {
            ensureLoadedLocked();
            ApiServerConfig removed = servers.remove(serverId);
            if (removed == null) return false;
            sanitizeReferencesLocked();
            persistLocked();
            return true;
        }
    }

    public String getActiveModelRef() {
        synchronized (lock) {
            ensureLoadedLocked();
            return activeModelRef;
        }
    }

    public void setActiveModelRef(String modelRef) throws IOException {
        synchronized (lock) {
            ensureLoadedLocked();
            if (modelRef == null || modelRef.trim().isEmpty()) {
                activeModelRef = NATIVE_GEMINI_DEFAULT;
            } else {
                activeModelRef = modelRef.trim();
            }
            sanitizeReferencesLocked();
            persistLocked();
        }
    }

    public boolean isAutoFallbackEnabled() {
        synchronized (lock) {
            ensureLoadedLocked();
            return autoFallbackEnabled;
        }
    }

    public List<String> getFallbackOrder() {
        synchronized (lock) {
            ensureLoadedLocked();
            return new ArrayList<>(fallbackOrder);
        }
    }

    public void setFallbackSettings(boolean enabled, List<String> order) throws IOException {
        synchronized (lock) {
            ensureLoadedLocked();
            this.autoFallbackEnabled = enabled;
            this.fallbackOrder.clear();
            if (order != null) {
                for (String ref : order) {
                    if (ref != null && !ref.trim().isEmpty() && !this.fallbackOrder.contains(ref.trim())) {
                        this.fallbackOrder.add(ref.trim());
                    }
                }
            }
            sanitizeReferencesLocked();
            persistLocked();
        }
    }

    /**
     * Returns only consistent, enabled models whose owning server exists and is enabled.
     * Guarantees no orphan model ever appears in the chat model selector.
     */
    public List<ResolvedModel> listEnabledSelectorModels() {
        synchronized (lock) {
            ensureLoadedLocked();
            List<ResolvedModel> out = new ArrayList<>();
            for (ApiServerConfig s : servers.values()) {
                if (!s.enabled || s.baseUrl == null || s.baseUrl.isEmpty()) continue;
                for (ModelEntry m : s.models) {
                    if (m.enabled && !m.unavailable) {
                        out.add(new ResolvedModel(s.copy(), m.copy()));
                    }
                }
            }
            return out;
        }
    }

    public ResolvedModel resolveExternalModel(String compositeModelRef) {
        if (compositeModelRef == null || compositeModelRef.startsWith("native::")) {
            return null;
        }
        int sep = compositeModelRef.indexOf("::");
        if (sep <= 0) return null;
        String serverId = compositeModelRef.substring(0, sep);
        String modelId = compositeModelRef.substring(sep + 2);
        synchronized (lock) {
            ensureLoadedLocked();
            ApiServerConfig s = servers.get(serverId);
            if (s == null) return null;
            ModelEntry m = s.findModel(modelId);
            if (m == null) return null;
            return new ResolvedModel(s.copy(), m.copy());
        }
    }

    public static final class ResolvedModel {
        public final ApiServerConfig server;
        public final ModelEntry model;

        public ResolvedModel(ApiServerConfig server, ModelEntry model) {
            this.server = server;
            this.model = model;
        }
    }

    private void sanitizeReferencesLocked() {
        // Remove any fallback refs pointing to deleted/missing external models
        List<String> validFallback = new ArrayList<>();
        for (String ref : fallbackOrder) {
            if (ref.startsWith("native::") || resolveExternalModelLocked(ref) != null) {
                validFallback.add(ref);
            }
        }
        fallbackOrder.clear();
        fallbackOrder.addAll(validFallback);

        if (activeModelRef != null && !activeModelRef.startsWith("native::")) {
            ResolvedModel rm = resolveExternalModelLocked(activeModelRef);
            if (rm == null || !rm.server.enabled || !rm.model.enabled) {
                activeModelRef = NATIVE_GEMINI_DEFAULT;
            }
        }
    }

    private ResolvedModel resolveExternalModelLocked(String ref) {
        int sep = ref.indexOf("::");
        if (sep <= 0) return null;
        String serverId = ref.substring(0, sep);
        String modelId = ref.substring(sep + 2);
        ApiServerConfig s = servers.get(serverId);
        if (s == null) return null;
        ModelEntry m = s.findModel(modelId);
        if (m == null) return null;
        return new ResolvedModel(s, m);
    }

    private void ensureLoadedLocked() {
        if (loaded) return;
        loaded = true;
        if (!configFile.isFile() || configFile.length() == 0) return;
        try (FileInputStream fis = new FileInputStream(configFile)) {
            String raw = IoUtil.readAll(fis, "UTF-8").trim();
            if (raw.isEmpty()) return;
            JSONObject root = new JSONObject(raw);
            activeModelRef = root.optString("activeModelRef", NATIVE_GEMINI_DEFAULT);
            autoFallbackEnabled = root.optBoolean("autoFallbackEnabled", false);
            JSONArray fb = root.optJSONArray("fallbackOrder");
            if (fb != null) {
                for (int i = 0; i < fb.length(); i++) {
                    String r = fb.optString(i, "").trim();
                    if (!r.isEmpty()) fallbackOrder.add(r);
                }
            }
            JSONArray arr = root.optJSONArray("servers");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject so = arr.optJSONObject(i);
                    if (so != null) {
                        ApiServerConfig cfg = ApiServerConfig.fromJson(so);
                        if (!cfg.id.isEmpty()) {
                            servers.put(cfg.id, cfg);
                        }
                    }
                }
            }
            sanitizeReferencesLocked();
        } catch (Exception e) {
            Log.w(TAG, "failed to load apiserver config: " + e.getMessage());
        }
    }

    private void persistLocked() throws IOException {
        try {
            File parent = configFile.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            JSONObject root = new JSONObject();
            root.put("schema", SCHEMA_VERSION);
            root.put("activeModelRef", activeModelRef);
            root.put("autoFallbackEnabled", autoFallbackEnabled);
            JSONArray fb = new JSONArray();
            for (String ref : fallbackOrder) {
                fb.put(ref);
            }
            root.put("fallbackOrder", fb);
            JSONArray arr = new JSONArray();
            for (ApiServerConfig s : servers.values()) {
                arr.put(s.toJson());
            }
            root.put("servers", arr);
            AtomicFileWriter.writeText(configFile, root.toString(2) + "\n");
        } catch (JSONException je) {
            throw new IOException("failed to serialize apiserver config", je);
        }
    }
}
