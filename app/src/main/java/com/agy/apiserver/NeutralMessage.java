package com.agy.apiserver;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Provider-neutral conversation message format enabling lossless
 * MODEL_SWITCH_WITH_CONTEXT_PRESERVATION across Gemini and external providers.
 */
public final class NeutralMessage {

    public static final class Attachment {
        public String name = "";
        public String mimeType = "application/octet-stream";
        public String path = "";
        public String textExcerpt = "";
        public String base64Data = "";
        public long sizeBytes = 0L;

        public JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("name", name);
            o.put("mimeType", mimeType);
            o.put("path", path);
            o.put("textExcerpt", textExcerpt);
            o.put("base64Data", base64Data);
            o.put("sizeBytes", sizeBytes);
            return o;
        }

        public static Attachment fromJson(JSONObject o) {
            Attachment a = new Attachment();
            if (o == null) return a;
            a.name = o.optString("name", "");
            a.mimeType = o.optString("mimeType", "application/octet-stream");
            a.path = o.optString("path", "");
            a.textExcerpt = o.optString("textExcerpt", "");
            a.base64Data = o.optString("base64Data", "");
            a.sizeBytes = o.optLong("sizeBytes", 0L);
            return a;
        }

        public boolean isImage() {
            return mimeType != null && mimeType.toLowerCase().startsWith("image/");
        }
    }

    public static final class ToolRecord {
        public String toolCallId = "";
        public String toolName = "";
        public String argumentsJson = "";
        public String resultText = "";

        public JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("toolCallId", toolCallId);
            o.put("toolName", toolName);
            o.put("argumentsJson", argumentsJson);
            o.put("resultText", resultText);
            return o;
        }

        public static ToolRecord fromJson(JSONObject o) {
            ToolRecord t = new ToolRecord();
            if (o == null) return t;
            t.toolCallId = o.optString("toolCallId", "");
            t.toolName = o.optString("toolName", "");
            t.argumentsJson = o.optString("argumentsJson", "");
            t.resultText = o.optString("resultText", "");
            return t;
        }
    }

    public String id = "";
    /** "system", "user", "assistant", or "tool" */
    public String role = "user";
    public String content = "";
    public long timestamp = 0L;
    public String providerId = "";
    public String serverId = "";
    public String modelId = "";
    public String modelDisplayName = "";
    public List<Attachment> attachments = new ArrayList<>();
    public List<ToolRecord> toolRecords = new ArrayList<>();
    public String contextWarning = "";

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("role", role);
        o.put("content", content);
        o.put("timestamp", timestamp);
        o.put("providerId", providerId);
        o.put("serverId", serverId);
        o.put("modelId", modelId);
        o.put("modelDisplayName", modelDisplayName);
        o.put("contextWarning", contextWarning);
        JSONArray attArr = new JSONArray();
        for (Attachment a : attachments) {
            attArr.put(a.toJson());
        }
        o.put("attachments", attArr);
        JSONArray toolArr = new JSONArray();
        for (ToolRecord t : toolRecords) {
            toolArr.put(t.toJson());
        }
        o.put("toolRecords", toolArr);
        return o;
    }

    public static NeutralMessage fromJson(JSONObject o) {
        NeutralMessage m = new NeutralMessage();
        if (o == null) return m;
        m.id = o.optString("id", "");
        m.role = o.optString("role", "user");
        m.content = o.optString("content", "");
        m.timestamp = o.optLong("timestamp", 0L);
        m.providerId = o.optString("providerId", "");
        m.serverId = o.optString("serverId", "");
        m.modelId = o.optString("modelId", "");
        m.modelDisplayName = o.optString("modelDisplayName", "");
        m.contextWarning = o.optString("contextWarning", "");
        JSONArray attArr = o.optJSONArray("attachments");
        if (attArr != null) {
            for (int i = 0; i < attArr.length(); i++) {
                JSONObject ao = attArr.optJSONObject(i);
                if (ao != null) m.attachments.add(Attachment.fromJson(ao));
            }
        }
        JSONArray toolArr = o.optJSONArray("toolRecords");
        if (toolArr != null) {
            for (int i = 0; i < toolArr.length(); i++) {
                JSONObject to = toolArr.optJSONObject(i);
                if (to != null) m.toolRecords.add(ToolRecord.fromJson(to));
            }
        }
        return m;
    }

    public int estimateTokens() {
        int chars = content != null ? content.length() : 0;
        for (Attachment a : attachments) {
            chars += (a.name != null ? a.name.length() : 0) + (a.textExcerpt != null ? a.textExcerpt.length() : 0) + 40;
            if (a.isImage() && a.base64Data != null && !a.base64Data.isEmpty()) {
                chars += 1024; // approximate image token overhead
            }
        }
        for (ToolRecord t : toolRecords) {
            chars += (t.toolName != null ? t.toolName.length() : 0)
                    + (t.argumentsJson != null ? t.argumentsJson.length() : 0)
                    + (t.resultText != null ? t.resultText.length() : 0);
        }
        return Math.max(4, chars / 4);
    }
}
