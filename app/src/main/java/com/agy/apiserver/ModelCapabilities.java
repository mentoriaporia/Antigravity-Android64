package com.agy.apiserver;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Tri-state capability model so unknown capabilities are never falsely reported as supported.
 */
public final class ModelCapabilities {

    public enum State {
        SUPPORTED("supported"),
        UNSUPPORTED("unsupported"),
        UNKNOWN("unknown");

        public final String id;

        State(String id) {
            this.id = id;
        }

        public static State fromId(String id) {
            if (id == null) return UNKNOWN;
            for (State s : values()) {
                if (s.id.equalsIgnoreCase(id.trim()) || s.name().equalsIgnoreCase(id.trim())) {
                    return s;
                }
            }
            return UNKNOWN;
        }
    }

    public State text = State.UNKNOWN;
    public State imageInput = State.UNKNOWN;
    public State imageAnalysis = State.UNKNOWN;
    public State files = State.UNKNOWN;
    public State streaming = State.UNKNOWN;
    public State toolCalls = State.UNKNOWN;
    public State functionCalling = State.UNKNOWN;
    public State structuredOutputs = State.UNKNOWN;
    /** Maximum token context window if known from provider metadata or user config; 0 = unknown. */
    public int contextWindow = 0;

    public ModelCapabilities copy() {
        ModelCapabilities c = new ModelCapabilities();
        c.text = this.text;
        c.imageInput = this.imageInput;
        c.imageAnalysis = this.imageAnalysis;
        c.files = this.files;
        c.streaming = this.streaming;
        c.toolCalls = this.toolCalls;
        c.functionCalling = this.functionCalling;
        c.structuredOutputs = this.structuredOutputs;
        c.contextWindow = this.contextWindow;
        return c;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("text", text.id);
        o.put("imageInput", imageInput.id);
        o.put("imageAnalysis", imageAnalysis.id);
        o.put("files", files.id);
        o.put("streaming", streaming.id);
        o.put("toolCalls", toolCalls.id);
        o.put("functionCalling", functionCalling.id);
        o.put("structuredOutputs", structuredOutputs.id);
        o.put("contextWindow", contextWindow);
        return o;
    }

    public static ModelCapabilities fromJson(JSONObject o) {
        ModelCapabilities c = new ModelCapabilities();
        if (o == null) return c;
        c.text = State.fromId(o.optString("text", "unknown"));
        c.imageInput = State.fromId(o.optString("imageInput", "unknown"));
        c.imageAnalysis = State.fromId(o.optString("imageAnalysis", "unknown"));
        c.files = State.fromId(o.optString("files", "unknown"));
        c.streaming = State.fromId(o.optString("streaming", "unknown"));
        c.toolCalls = State.fromId(o.optString("toolCalls", "unknown"));
        c.functionCalling = State.fromId(o.optString("functionCalling", "unknown"));
        c.structuredOutputs = State.fromId(o.optString("structuredOutputs", "unknown"));
        c.contextWindow = Math.max(0, o.optInt("contextWindow", 0));
        return c;
    }
}
