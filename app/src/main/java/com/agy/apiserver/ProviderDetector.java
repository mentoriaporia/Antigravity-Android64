package com.agy.apiserver;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Strictly local, offline provider detector based on API key format and/or base URL.
 * NEVER sends API keys to any third-party service for identification.
 */
public final class ProviderDetector {

    public static final class DetectionResult {
        public boolean detected;
        public String confidence = "none"; // high, medium, low, none
        public boolean ambiguous;
        public String providerId = "custom";
        public String suggestedName = "Custom Server";
        public ProviderProtocol protocol = ProviderProtocol.OPENAI_COMPATIBLE;
        public String baseUrl = "";
        public String chatEndpoint = "";
        public String modelsEndpoint = "";
        public AuthType authType = AuthType.BEARER;
        public String authHeaderName = "Authorization";
        public String authQueryParam = "key";
        public Map<String, String> defaultHeaders = new LinkedHashMap<>();
        public boolean discoverySupported = true;
        public boolean needsManualBaseUrl = true;
        public String note = "";

        public JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("detected", detected);
            o.put("confidence", confidence);
            o.put("ambiguous", ambiguous);
            o.put("providerId", providerId);
            o.put("suggestedName", suggestedName);
            o.put("protocol", protocol.id);
            o.put("baseUrl", baseUrl);
            o.put("chatEndpoint", chatEndpoint);
            o.put("modelsEndpoint", modelsEndpoint);
            o.put("authType", authType.id);
            o.put("authHeaderName", authHeaderName);
            o.put("authQueryParam", authQueryParam);
            JSONObject h = new JSONObject();
            for (Map.Entry<String, String> e : defaultHeaders.entrySet()) {
                h.put(e.getKey(), e.getValue());
            }
            o.put("defaultHeaders", h);
            o.put("discoverySupported", discoverySupported);
            o.put("needsManualBaseUrl", needsManualBaseUrl);
            o.put("note", note);
            return o;
        }
    }

    private ProviderDetector() {
    }

    public static DetectionResult detect(String apiKey, String optionalBaseUrl) {
        String key = apiKey != null ? apiKey.trim() : "";
        String url = optionalBaseUrl != null ? optionalBaseUrl.trim() : "";

        // 1. High-confidence URL match takes precedence if user explicitly supplied a base URL.
        if (!url.isEmpty()) {
            DetectionResult byUrl = detectFromUrl(url);
            if (byUrl != null) {
                return byUrl;
            }
        }

        // 2. Local offline prefix analysis (strictly local, zero network calls).
        if (!key.isEmpty()) {
            if (key.startsWith("sk-ant-")) {
                DetectionResult r = new DetectionResult();
                r.detected = true;
                r.confidence = "high";
                r.providerId = "anthropic";
                r.suggestedName = "Anthropic";
                r.protocol = ProviderProtocol.ANTHROPIC;
                r.baseUrl = "https://api.anthropic.com/v1";
                r.chatEndpoint = "/messages";
                r.modelsEndpoint = "/models";
                r.authType = AuthType.HEADER;
                r.authHeaderName = "x-api-key";
                r.defaultHeaders.put("anthropic-version", "2023-06-01");
                r.discoverySupported = true;
                r.needsManualBaseUrl = false;
                r.note = "Detectado localmente como Anthropic (prefixo sk-ant-).";
                return r;
            }
            if (key.startsWith("sk-or-v1-") || key.startsWith("sk-or-")) {
                DetectionResult r = new DetectionResult();
                r.detected = true;
                r.confidence = "high";
                r.providerId = "openrouter";
                r.suggestedName = "OpenRouter";
                r.protocol = ProviderProtocol.OPENAI_COMPATIBLE;
                r.baseUrl = "https://openrouter.ai/api/v1";
                r.chatEndpoint = "/chat/completions";
                r.modelsEndpoint = "/models";
                r.authType = AuthType.BEARER;
                r.discoverySupported = true;
                r.needsManualBaseUrl = false;
                r.note = "Detectado localmente como OpenRouter (prefixo sk-or-).";
                return r;
            }
            if (key.startsWith("AIza") && key.length() >= 30) {
                DetectionResult r = new DetectionResult();
                r.detected = true;
                r.confidence = "high";
                r.providerId = "gemini";
                r.suggestedName = "Google Gemini API";
                r.protocol = ProviderProtocol.GEMINI_REST;
                r.baseUrl = "https://generativelanguage.googleapis.com/v1beta";
                r.chatEndpoint = "";
                r.modelsEndpoint = "/models";
                r.authType = AuthType.HEADER;
                r.authHeaderName = "x-goog-api-key";
                r.discoverySupported = true;
                r.needsManualBaseUrl = false;
                r.note = "Detectado localmente como Google Gemini API (prefixo AIza).";
                return r;
            }
            if (key.startsWith("gsk_")) {
                DetectionResult r = new DetectionResult();
                r.detected = true;
                r.confidence = "high";
                r.providerId = "groq";
                r.suggestedName = "Groq";
                r.protocol = ProviderProtocol.OPENAI_COMPATIBLE;
                r.baseUrl = "https://api.groq.com/openai/v1";
                r.chatEndpoint = "/chat/completions";
                r.modelsEndpoint = "/models";
                r.authType = AuthType.BEARER;
                r.discoverySupported = true;
                r.needsManualBaseUrl = false;
                r.note = "Detectado localmente como Groq (prefixo gsk_).";
                return r;
            }
            if (key.startsWith("xai-")) {
                DetectionResult r = new DetectionResult();
                r.detected = true;
                r.confidence = "high";
                r.providerId = "xai";
                r.suggestedName = "xAI (Grok)";
                r.protocol = ProviderProtocol.OPENAI_COMPATIBLE;
                r.baseUrl = "https://api.x.ai/v1";
                r.chatEndpoint = "/chat/completions";
                r.modelsEndpoint = "/models";
                r.authType = AuthType.BEARER;
                r.discoverySupported = true;
                r.needsManualBaseUrl = false;
                r.note = "Detectado localmente como xAI (prefixo xai-).";
                return r;
            }
            if (key.startsWith("pplx-")) {
                DetectionResult r = new DetectionResult();
                r.detected = true;
                r.confidence = "high";
                r.providerId = "perplexity";
                r.suggestedName = "Perplexity";
                r.protocol = ProviderProtocol.OPENAI_COMPATIBLE;
                r.baseUrl = "https://api.perplexity.ai";
                r.chatEndpoint = "/chat/completions";
                r.modelsEndpoint = "";
                r.authType = AuthType.BEARER;
                r.discoverySupported = false;
                r.needsManualBaseUrl = false;
                r.note = "Detectado localmente como Perplexity (prefixo pplx-). Listagem automática indisponível; cadastre modelos manualmente.";
                return r;
            }
            if (key.startsWith("sk-proj-") || key.startsWith("sk-svcacct-")) {
                DetectionResult r = new DetectionResult();
                r.detected = true;
                r.confidence = "high";
                r.providerId = "openai";
                r.suggestedName = "OpenAI";
                r.protocol = ProviderProtocol.OPENAI_COMPATIBLE;
                r.baseUrl = "https://api.openai.com/v1";
                r.chatEndpoint = "/chat/completions";
                r.modelsEndpoint = "/models";
                r.authType = AuthType.BEARER;
                r.discoverySupported = true;
                r.needsManualBaseUrl = false;
                r.note = "Detectado localmente como OpenAI (prefixo sk-proj-/sk-svcacct-).";
                return r;
            }
            if (key.startsWith("sk-") && key.length() >= 20) {
                DetectionResult r = new DetectionResult();
                r.detected = true;
                r.confidence = "medium";
                r.ambiguous = true;
                r.providerId = "openai";
                r.suggestedName = "OpenAI (ou compatível sk-)";
                r.protocol = ProviderProtocol.OPENAI_COMPATIBLE;
                r.baseUrl = "https://api.openai.com/v1";
                r.chatEndpoint = "/chat/completions";
                r.modelsEndpoint = "/models";
                r.authType = AuthType.BEARER;
                r.discoverySupported = true;
                r.needsManualBaseUrl = false;
                r.note = "Prefixo sk- pode ser OpenAI, DeepSeek ou outro provedor compatível. Confirme ou edite a URL-base antes de testar.";
                return r;
            }
        }

        // Unknown format: never guess blindly, request only necessary manual fields.
        DetectionResult r = new DetectionResult();
        r.detected = false;
        r.confidence = "none";
        r.providerId = "custom";
        r.suggestedName = "Servidor Personalizado";
        r.protocol = ProviderProtocol.OPENAI_COMPATIBLE;
        r.baseUrl = url;
        r.chatEndpoint = "/chat/completions";
        r.modelsEndpoint = "/models";
        r.authType = key.isEmpty() ? AuthType.NONE : AuthType.BEARER;
        r.discoverySupported = true;
        r.needsManualBaseUrl = url.isEmpty();
        r.note = "Não foi possível identificar o provedor automaticamente pela chave. Informe a URL-base e confirme o protocolo.";
        return r;
    }

    private static DetectionResult detectFromUrl(String rawUrl) {
        String lower = rawUrl.toLowerCase(Locale.US);
        if (lower.contains("api.anthropic.com")) {
            DetectionResult r = new DetectionResult();
            r.detected = true;
            r.confidence = "high";
            r.providerId = "anthropic";
            r.suggestedName = "Anthropic";
            r.protocol = ProviderProtocol.ANTHROPIC;
            r.baseUrl = rawUrl;
            r.chatEndpoint = "/messages";
            r.modelsEndpoint = "/models";
            r.authType = AuthType.HEADER;
            r.authHeaderName = "x-api-key";
            r.defaultHeaders.put("anthropic-version", "2023-06-01");
            r.discoverySupported = true;
            r.needsManualBaseUrl = false;
            r.note = "Detectado pela URL como Anthropic.";
            return r;
        }
        if (lower.contains("generativelanguage.googleapis.com")) {
            DetectionResult r = new DetectionResult();
            r.detected = true;
            r.confidence = "high";
            r.providerId = "gemini";
            r.suggestedName = "Google Gemini API";
            r.protocol = ProviderProtocol.GEMINI_REST;
            r.baseUrl = rawUrl;
            r.modelsEndpoint = "/models";
            r.authType = AuthType.HEADER;
            r.authHeaderName = "x-goog-api-key";
            r.discoverySupported = true;
            r.needsManualBaseUrl = false;
            r.note = "Detectado pela URL como Google Gemini REST API.";
            return r;
        }
        if (lower.contains(":11434") || lower.contains("ollama")) {
            DetectionResult r = new DetectionResult();
            r.detected = true;
            r.confidence = "high";
            r.providerId = "ollama";
            r.suggestedName = "Ollama";
            r.protocol = ProviderProtocol.OLLAMA;
            r.baseUrl = rawUrl;
            r.chatEndpoint = "/api/chat";
            r.modelsEndpoint = "/api/tags";
            r.authType = AuthType.NONE;
            r.discoverySupported = true;
            r.needsManualBaseUrl = false;
            r.note = "Detectado pela URL como servidor Ollama.";
            return r;
        }
        if (lower.contains("api.deepseek.com")) {
            return openAiPreset("deepseek", "DeepSeek", rawUrl, "Detectado pela URL como DeepSeek.");
        }
        if (lower.contains("openrouter.ai")) {
            return openAiPreset("openrouter", "OpenRouter", rawUrl, "Detectado pela URL como OpenRouter.");
        }
        if (lower.contains("api.groq.com")) {
            return openAiPreset("groq", "Groq", rawUrl, "Detectado pela URL como Groq.");
        }
        if (lower.contains("api.x.ai")) {
            return openAiPreset("xai", "xAI (Grok)", rawUrl, "Detectado pela URL como xAI.");
        }
        if (lower.contains("api.mistral.ai")) {
            return openAiPreset("mistral", "Mistral AI", rawUrl, "Detectado pela URL como Mistral AI.");
        }
        if (lower.contains("api.together.xyz")) {
            return openAiPreset("together", "Together AI", rawUrl, "Detectado pela URL como Together AI.");
        }
        if (lower.contains("api.openai.com")) {
            return openAiPreset("openai", "OpenAI", rawUrl, "Detectado pela URL como OpenAI.");
        }
        return null;
    }

    private static DetectionResult openAiPreset(String providerId, String name, String url, String note) {
        DetectionResult r = new DetectionResult();
        r.detected = true;
        r.confidence = "high";
        r.providerId = providerId;
        r.suggestedName = name;
        r.protocol = ProviderProtocol.OPENAI_COMPATIBLE;
        r.baseUrl = url;
        r.chatEndpoint = "/chat/completions";
        r.modelsEndpoint = "/models";
        r.authType = AuthType.BEARER;
        r.discoverySupported = true;
        r.needsManualBaseUrl = false;
        r.note = note;
        return r;
    }
}
