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
    void keepsTrailingV1() {
        // openai-java 4.x 把 baseUrl 当完整前缀，不自行补 v1，必须保留
        assertEquals("https://api.openai.com/v1", OpenAiBaseUrlNormalizer.normalize("https://api.openai.com/v1"));
    }

    @Test
    void keepsCustomPathTrailingV1() {
        assertEquals("https://maas.qianwenaiapi.com/compatible-mode/v1",
            OpenAiBaseUrlNormalizer.normalize("https://maas.qianwenaiapi.com/compatible-mode/v1"));
    }

    @Test
    void stripsFullCompletionsPathButKeepsV1() {
        assertEquals("https://maas.qianwenaiapi.com/compatible-mode/v1",
            OpenAiBaseUrlNormalizer.normalize("https://maas.qianwenaiapi.com/compatible-mode/v1/chat/completions"));
    }

    @Test
    void collapsesDoubleV1() {
        assertEquals("https://maas.qianwenaiapi.com/compatible-mode/v1",
            OpenAiBaseUrlNormalizer.normalize("https://maas.qianwenaiapi.com/compatible-mode/v1/v1"));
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
