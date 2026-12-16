package com.airag.framework.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class OpenAiBaseUrlNormalizerTest {

    @Test
    void keepsStandardBaseUrlUnchanged() {
        assertEquals("https://api.openai.com", OpenAiBaseUrlNormalizer.normalize("https://api.openai.com"));
    }

    @Test
    void stripsTrailingV1() {
        assertEquals("https://api.openai.com", OpenAiBaseUrlNormalizer.normalize("https://api.openai.com/v1"));
    }

    @Test
    void stripsCustomPathTrailingV1() {
        assertEquals("https://maas.qianwenaiapi.com/compatible-mode",
            OpenAiBaseUrlNormalizer.normalize("https://maas.qianwenaiapi.com/compatible-mode/v1"));
    }

    @Test
    void stripsFullCompletionsPath() {
        assertEquals("https://maas.qianwenaiapi.com/compatible-mode",
            OpenAiBaseUrlNormalizer.normalize("https://maas.qianwenaiapi.com/compatible-mode/v1/chat/completions"));
    }

    @Test
    void stripsTrailingSlash() {
        assertEquals("https://api.openai.com", OpenAiBaseUrlNormalizer.normalize("https://api.openai.com/"));
    }

    @Test
    void handlesBlankInput() {
        assertNull(OpenAiBaseUrlNormalizer.normalize(null));
        assertEquals("   ", OpenAiBaseUrlNormalizer.normalize("   "));
        assertEquals("", OpenAiBaseUrlNormalizer.normalize(""));
    }

    @Test
    void doesNotStripBareProtocol() {
        assertEquals("https://", OpenAiBaseUrlNormalizer.normalize("https://"));
    }
}
