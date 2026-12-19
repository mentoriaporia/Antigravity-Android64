package com.agy.apiserver;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Production HTTP/HTTPS transport using Android's system TLS stack.
 *
 * Security invariants:
 * - NEVER disables HTTPS certificate or hostname verification.
 * - Rejects plaintext http:// for non-local hosts; never silently downgrades HTTPS.
 */
public final class DefaultHttpTransport implements HttpTransport {

    private static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;

    public static void validateUrlSecurity(String rawUrl, boolean allowLocalHttp) throws ProviderError {
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            throw new ProviderError(ProviderError.Code.INVALID_ENDPOINT, 0,
                    "URL-base não configurada.", false);
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (Exception e) {
            throw new ProviderError(ProviderError.Code.INVALID_ENDPOINT, 0,
                    "URL-base inválida. Informe um endereço https:// válido.", false);
        }
        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.US) : "";
        String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.US) : "";
        if (host.isEmpty()) {
            throw new ProviderError(ProviderError.Code.INVALID_ENDPOINT, 0,
                    "Host ausente na URL configurada.", false);
        }
        if ("https".equals(scheme)) {
            return;
        }
        if ("http".equals(scheme)) {
            if (isLocalOrPrivateHost(host) && allowLocalHttp) {
                return;
            }
            if (isLocalOrPrivateHost(host)) {
                throw new ProviderError(ProviderError.Code.INSECURE_URL, 0,
                        "Conexão HTTP local requer ativação explícita da opção 'Permitir HTTP local (LAN/localhost)' na configuração do servidor.", false);
            }
            throw new ProviderError(ProviderError.Code.INSECURE_URL, 0,
                    "Comunicação insegura (HTTP) bloqueada para servidores externos. Utilize HTTPS.", false);
        }
        throw new ProviderError(ProviderError.Code.INVALID_ENDPOINT, 0,
                "Esquema de URL não suportado: " + scheme + ". Utilize HTTPS.", false);
    }

    public static boolean isLocalOrPrivateHost(String host) {
        if (host == null || host.isEmpty()) return false;
        String h = host.toLowerCase(Locale.US);
        return "localhost".equals(h)
                || "127.0.0.1".equals(h)
                || "::1".equals(h)
                || "10.0.2.2".equals(h)
                || h.endsWith(".local")
                || h.startsWith("10.")
                || h.startsWith("192.168.")
                || is172Private(h);
    }

    private static boolean is172Private(String h) {
        if (!h.startsWith("172.")) return false;
        String[] parts = h.split("\\.");
        if (parts.length < 2) return false;
        try {
            int second = Integer.parseInt(parts[1]);
            return second >= 16 && second <= 31;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    @Override
    public Response execute(String method,
                            String url,
                            Map<String, String> headers,
                            String body,
                            int connectTimeoutMs,
                            int readTimeoutMs,
                            boolean allowLocalHttp) throws IOException, ProviderError {
        validateUrlSecurity(url, allowLocalHttp);
        HttpURLConnection conn = openConnection(method, url, headers, body, connectTimeoutMs, readTimeoutMs);
        try {
            int status = conn.getResponseCode();
            InputStream stream = status >= 200 && status < 400 ? conn.getInputStream() : conn.getErrorStream();
            String respBody = readLimitedUtf8(stream, MAX_RESPONSE_BYTES);
            return new Response(status, respBody, conn.getContentType());
        } finally {
            conn.disconnect();
        }
    }

    @Override
    public int executeStreaming(String method,
                                String url,
                                Map<String, String> headers,
                                String body,
                                int connectTimeoutMs,
                                int readTimeoutMs,
                                boolean allowLocalHttp,
                                AtomicBoolean cancelled,
                                LineConsumer onLine,
                                StringBuilder errorBodyOut) throws IOException, ProviderError {
        validateUrlSecurity(url, allowLocalHttp);
        HttpURLConnection conn = openConnection(method, url, headers, body, connectTimeoutMs, readTimeoutMs);
        try {
            int status = conn.getResponseCode();
            if (status < 200 || status >= 300) {
                String err = readLimitedUtf8(conn.getErrorStream(), 256 * 1024);
                if (errorBodyOut != null) errorBodyOut.append(err);
                return status;
            }
            InputStream is = conn.getInputStream();
            if (is == null) return status;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (cancelled != null && cancelled.get()) {
                        throw new ProviderError(ProviderError.Code.CANCELLED, status,
                                "Requisição cancelada pelo usuário.", false);
                    }
                    if (onLine != null) {
                        try {
                            onLine.onLine(line);
                        } catch (ProviderError pe) {
                            throw pe;
                        } catch (Exception ex) {
                            throw new IOException("stream parse error: " + ex.getMessage(), ex);
                        }
                    }
                }
            }
            return status;
        } finally {
            conn.disconnect();
        }
    }

    private HttpURLConnection openConnection(String method,
                                             String urlStr,
                                             Map<String, String> headers,
                                             String body,
                                             int connectTimeoutMs,
                                             int readTimeoutMs) throws IOException {
        URL u = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) u.openConnection();
        // Never allow silent HTTPS -> HTTP redirects
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod(method);
        conn.setConnectTimeout(connectTimeoutMs);
        conn.setReadTimeout(readTimeoutMs);
        conn.setUseCaches(false);
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }
        }
        if (body != null && ("POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method))) {
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
                os.flush();
            }
        }
        return conn;
    }

    private static String readLimitedUtf8(InputStream is, int maxBytes) throws IOException {
        if (is == null) return "";
        try (InputStream in = is; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                int take = Math.min(n, maxBytes - total);
                if (take > 0) {
                    bos.write(buf, 0, take);
                    total += take;
                }
                if (total >= maxBytes) break;
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
