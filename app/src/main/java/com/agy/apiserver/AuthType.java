package com.agy.apiserver;

/** Authentication mechanisms supported for external AI servers. */
public enum AuthType {
    BEARER("bearer", "Bearer Token"),
    HEADER("header", "Custom Header"),
    QUERY_PARAM("query_param", "Query Parameter"),
    NONE("none", "No Authentication");

    public final String id;
    public final String displayName;

    AuthType(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    public static AuthType fromId(String id) {
        if (id == null) return BEARER;
        for (AuthType t : values()) {
            if (t.id.equalsIgnoreCase(id.trim()) || t.name().equalsIgnoreCase(id.trim())) {
                return t;
            }
        }
        return BEARER;
    }
}
