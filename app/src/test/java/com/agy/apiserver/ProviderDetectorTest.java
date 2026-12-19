package com.agy.apiserver;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36)
public class ProviderDetectorTest {

    @Test
    public void detectsAnthropicKeyLocally() {
        ProviderDetector.DetectionResult r = ProviderDetector.detect("sk-ant-api03-abcdef1234567890", "");
        assertTrue(r.detected);
        assertEquals("high", r.confidence);
        assertEquals("anthropic", r.providerId);
        assertEquals(ProviderProtocol.ANTHROPIC, r.protocol);
        assertEquals("https://api.anthropic.com/v1", r.baseUrl);
        assertEquals(AuthType.HEADER, r.authType);
        assertEquals("x-api-key", r.authHeaderName);
        assertEquals("2023-06-01", r.defaultHeaders.get("anthropic-version"));
    }

    @Test
    public void detectsOpenRouterGeminiGroqXaiPerplexityAndOpenAi() {
        ProviderDetector.DetectionResult or = ProviderDetector.detect("sk-or-v1-1234567890abcdef", "");
        assertEquals("openrouter", or.providerId);
        assertEquals("https://openrouter.ai/api/v1", or.baseUrl);

        ProviderDetector.DetectionResult gem = ProviderDetector.detect("AIzaSyD123456789012345678901234567890", "");
        assertEquals("gemini", gem.providerId);
        assertEquals(ProviderProtocol.GEMINI_REST, gem.protocol);
        assertEquals("x-goog-api-key", gem.authHeaderName);

        ProviderDetector.DetectionResult groq = ProviderDetector.detect("gsk_abcdef1234567890", "");
        assertEquals("groq", groq.providerId);
        assertEquals("https://api.groq.com/openai/v1", groq.baseUrl);

        ProviderDetector.DetectionResult xai = ProviderDetector.detect("xai-abcdef1234567890", "");
        assertEquals("xai", xai.providerId);
        assertEquals("https://api.x.ai/v1", xai.baseUrl);

        ProviderDetector.DetectionResult pplx = ProviderDetector.detect("pplx-abcdef1234567890", "");
        assertEquals("perplexity", pplx.providerId);
        assertFalse(pplx.discoverySupported);

        ProviderDetector.DetectionResult oai = ProviderDetector.detect("sk-proj-abcdef1234567890", "");
        assertEquals("openai", oai.providerId);
        assertEquals("high", oai.confidence);
        assertFalse(oai.ambiguous);
    }

    @Test
    public void marksLegacySkPrefixAsAmbiguousAndUnknownKeyAsManual() {
        ProviderDetector.DetectionResult amb = ProviderDetector.detect("sk-1234567890123456789012345678", "");
        assertTrue(amb.detected);
        assertTrue(amb.ambiguous);
        assertEquals("medium", amb.confidence);

        ProviderDetector.DetectionResult unknown = ProviderDetector.detect("custom-opaque-token-9999", "");
        assertFalse(unknown.detected);
        assertEquals("none", unknown.confidence);
        assertTrue(unknown.needsManualBaseUrl);
    }

    @Test
    public void detectsOllamaAndDeepSeekFromBaseUrl() {
        ProviderDetector.DetectionResult ollama = ProviderDetector.detect("", "http://127.0.0.1:11434");
        assertTrue(ollama.detected);
        assertEquals("ollama", ollama.providerId);
        assertEquals(ProviderProtocol.OLLAMA, ollama.protocol);
        assertEquals(AuthType.NONE, ollama.authType);

        ProviderDetector.DetectionResult ds = ProviderDetector.detect("sk-12345678901234567890", "https://api.deepseek.com/v1");
        assertEquals("deepseek", ds.providerId);
        assertEquals(ProviderProtocol.OPENAI_COMPATIBLE, ds.protocol);
    }
}
