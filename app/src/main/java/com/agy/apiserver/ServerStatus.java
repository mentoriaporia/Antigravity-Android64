package com.agy.apiserver;

/** Explicit connection and discovery lifecycle states for an API server. */
public enum ServerStatus {
    UNCONFIGURED("unconfigured", "Não configurado"),
    PENDING_TEST("pending_test", "Aguardando teste"),
    CONNECTED("connected", "Conectado"),
    AUTH_FAILED("auth_failed", "Falha de autenticação"),
    UNAVAILABLE("unavailable", "Servidor indisponível"),
    INVALID_ENDPOINT("invalid_endpoint", "Endpoint inválido"),
    DISCOVERY_UNSUPPORTED("discovery_unsupported", "Descoberta de modelos não suportada"),
    CONNECTED_NO_MODELS("connected_no_models", "Conectado, mas sem modelos identificados");

    public final String id;
    public final String label;

    ServerStatus(String id, String label) {
        this.id = id;
        this.label = label;
    }

    public static ServerStatus fromId(String id) {
        if (id == null) return PENDING_TEST;
        for (ServerStatus s : values()) {
            if (s.id.equalsIgnoreCase(id.trim()) || s.name().equalsIgnoreCase(id.trim())) {
                return s;
            }
        }
        return PENDING_TEST;
    }
}
