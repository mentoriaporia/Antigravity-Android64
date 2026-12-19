package com.agy.apiserver;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Injectable HTTP/HTTPS transport abstraction for real network calls and deterministic tests. */
public interface HttpTransport {

    final class Response {
        public final int statusCode;
        public final String body;
        public final String contentType;

        public Response(int statusCode, String body, String contentType) {
            this.statusCode = statusCode;
            this.body = body != null ? body : "";
            this.contentType = contentType != null ? contentType : "";
        }
    }

    interface LineConsumer {
        void onLine(String line) throws Exception;
    }

    Response execute(String method,
                     String url,
                     Map<String, String> headers,
                     String body,
                     int connectTimeoutMs,
                     int readTimeoutMs,
                     boolean allowLocalHttp) throws IOException, ProviderError;

    int executeStreaming(String method,
                         String url,
                         Map<String, String> headers,
                         String body,
                         int connectTimeoutMs,
                         int readTimeoutMs,
                         boolean allowLocalHttp,
                         AtomicBoolean cancelled,
                         LineConsumer onLine,
                         StringBuilder errorBodyOut) throws IOException, ProviderError;
}
