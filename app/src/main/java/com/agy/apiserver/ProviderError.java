package com.agy.apiserver;

import org.json.JSONException;
import org.json.JSONObject;

import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Locale;

import javax.net.ssl.SSLException;

/**
 * Structured error taxonomy for multi-provider requests.
 * Ensures quota/auth/network failures never expose API keys or destroy conversations.
 */
public final class ProviderError extends Exception {

    public enum Code {
        QUOTA_EXCEEDED("quota_exceeded"),
        RATE_LIMITED("rate_limited"),
        INSUFFICIENT_CREDITS("insufficient_credits"),
        INVALID_API_KEY("invalid_api_key"),
        AUTH_FAILED("auth_failed"),
        SERVER_UNAVAILABLE("server_unavailable"),
        TIMEOUT("timeout"),
        MODEL_NOT_FOUND("model_not_found"),
        INVALID_ENDPOINT("invalid_endpoint"),
        NETWORK_ERROR("network_error"),
        INCOMPATIBLE_RESPONSE("incompatible_response"),
        UNSUPPORTED_CAPABILITY("unsupported_capability"),
        INSECURE_URL("insecure_url"),
        CANCELLED("cancelled");

        public final String id;

        Code(String id) {
            this.id = id;
        }
    }

    public final Code code;
    public final int httpStatus;
    public final String userMessage;
    public final boolean retryableWithAnotherModel;

    public ProviderError(Code code, int httpStatus, String userMessage, boolean retryableWithAnotherModel) {
        super(userMessage);
        this.code = code;
        this.httpStatus = httpStatus;
        this.userMessage = userMessage;
        this.retryableWithAnotherModel = retryableWithAnotherModel;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("code", code.id);
        o.put("httpStatus", httpStatus);
        o.put("message", userMessage);
        o.put("retryableWithAnotherModel", retryableWithAnotherModel);
        return o;
    }

    public static ProviderError fromHttp(int status, String rawBody, CredentialVault vault) {
        String safeBody = vault != null ? vault.redactSecrets(rawBody != null ? rawBody : "") : (rawBody != null ? rawBody : "");
        String detail = extractDetail(safeBody);
        String lower = (safeBody + " " + detail).toLowerCase(Locale.US);

        if (status == 401) {
            if (lower.contains("invalid") && lower.contains("key")) {
                return new ProviderError(Code.INVALID_API_KEY, status,
                        "Chave de API inválida ou revogada. Verifique a credencial em Configurações → APIServer.", true);
            }
            return new ProviderError(Code.AUTH_FAILED, status,
                    "Falha de autenticação (HTTP 401). Verifique a chave e o método de autenticação.", true);
        }
        if (status == 402 || lower.contains("insufficient_balance") || lower.contains("insufficient credits")
                || lower.contains("credit balance is too low") || lower.contains("billing")) {
            return new ProviderError(Code.INSUFFICIENT_CREDITS, status,
                    "Créditos insuficientes neste provedor (HTTP " + status + "). Selecione outro modelo no chat para continuar.", true);
        }
        if (status == 403) {
            if (lower.contains("quota") || lower.contains("resource_exhausted")) {
                return new ProviderError(Code.QUOTA_EXCEEDED, status,
                        "Cota de utilização esgotada para esta credencial. Troque de modelo diretamente no chat.", true);
            }
            return new ProviderError(Code.AUTH_FAILED, status,
                    "Acesso negado pelo provedor (HTTP 403). Verifique permissões da chave ou do modelo.", true);
        }
        if (status == 429) {
            if (lower.contains("insufficient_quota") || lower.contains("exceeded your current quota")
                    || lower.contains("quota") || lower.contains("resource_exhausted")) {
                return new ProviderError(Code.QUOTA_EXCEEDED, status,
                        "Cota de utilização esgotada (HTTP 429). A conversa foi preservada; escolha outro modelo para continuar.", true);
            }
            return new ProviderError(Code.RATE_LIMITED, status,
                    "Limite de requisições atingido (HTTP 429). Aguarde ou selecione outro modelo no chat.", true);
        }
        if (status == 404) {
            if (lower.contains("model") && (lower.contains("not found") || lower.contains("does not exist") || lower.contains("unknown"))) {
                return new ProviderError(Code.MODEL_NOT_FOUND, status,
                        "Modelo não encontrado ou removido pelo provedor (HTTP 404).", true);
            }
            return new ProviderError(Code.INVALID_ENDPOINT, status,
                    "Endpoint não encontrado (HTTP 404). Verifique a URL-base e os endpoints em APIServer.", true);
        }
        if (status == 408 || status == 504) {
            return new ProviderError(Code.TIMEOUT, status,
                    "Tempo limite excedido ao aguardar o servidor (HTTP " + status + ").", true);
        }
        if (status >= 500) {
            return new ProviderError(Code.SERVER_UNAVAILABLE, status,
                    "Servidor de IA temporariamente indisponível (HTTP " + status + ").", true);
        }
        String msg = detail.isEmpty()
                ? "Resposta inesperada do servidor (HTTP " + status + ")."
                : "Erro do provedor (HTTP " + status + "): " + truncate(detail, 220);
        return new ProviderError(Code.INCOMPATIBLE_RESPONSE, status, msg, true);
    }

    public static ProviderError fromException(Throwable t, CredentialVault vault) {
        if (t instanceof ProviderError) return (ProviderError) t;
        if (t instanceof SocketTimeoutException) {
            return new ProviderError(Code.TIMEOUT, 0,
                    "Tempo limite de conexão/resposta excedido. Tente novamente ou troque de modelo.", true);
        }
        if (t instanceof SSLException) {
            return new ProviderError(Code.NETWORK_ERROR, 0,
                    "Falha na validação do certificado HTTPS. Conexões inseguras não são aceitas automaticamente.", false);
        }
        if (t instanceof UnknownHostException) {
            return new ProviderError(Code.SERVER_UNAVAILABLE, 0,
                    "Não foi possível resolver o endereço do servidor. Verifique a URL-base e a conexão de rede.", true);
        }
        String raw = t != null && t.getMessage() != null ? t.getMessage() : "Falha de rede";
        String safe = vault != null ? vault.redactSecrets(raw) : raw;
        return new ProviderError(Code.NETWORK_ERROR, 0,
                "Erro de comunicação: " + truncate(safe, 200), true);
    }

    private static String extractDetail(String body) {
        if (body == null || body.trim().isEmpty()) return "";
        try {
            JSONObject obj = new JSONObject(body);
            JSONObject err = obj.optJSONObject("error");
            if (err != null) {
                String m = err.optString("message", "");
                if (!m.isEmpty()) return m;
                String t = err.optString("type", "");
                if (!t.isEmpty()) return t;
            }
            String m = obj.optString("message", "");
            if (!m.isEmpty()) return m;
            String d = obj.optString("detail", "");
            if (!d.isEmpty()) return d;
        } catch (Exception ignored) {
        }
        return truncate(body.trim().replaceAll("\\s+", " "), 180);
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }
}
