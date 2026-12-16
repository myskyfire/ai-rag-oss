package com.airag.application.search;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.content.Media;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class MultimodalImageSupportTest {

    private MultimodalImageSupport support;

    @BeforeEach
    void setUp() {
        support = new MultimodalImageSupport();
        ReflectionTestUtils.setField(support, "maxBytes", 20L * 1024 * 1024);
    }

    @Test
    @DisplayName("默认关闭：不解析图片")
    void disabled() {
        ReflectionTestUtils.setField(support, "enabled", false);
        assertNull(support.resolve(Base64.getEncoder().encodeToString("png".getBytes()), "image/png"));
    }

    @Test
    @DisplayName("开启后 data URI 正确解析 MIME 与字节")
    void dataUri() {
        ReflectionTestUtils.setField(support, "enabled", true);
        String b64 = Base64.getEncoder().encodeToString("PNGDATA".getBytes());
        Media media = support.resolve("data:image/jpeg;base64," + b64, null);
        assertNotNull(media);
        assertEquals("image/jpeg", media.getMimeType().toString());
    }

    @Test
    @DisplayName("开启后纯 base64 用 mimeHint / 默认 png")
    void plainBase64() {
        ReflectionTestUtils.setField(support, "enabled", true);
        String b64 = Base64.getEncoder().encodeToString("PNG".getBytes());
        assertEquals("image/png", support.resolve(b64, null).getMimeType().toString());
        assertEquals("image/webp", support.resolve(b64, "image/webp").getMimeType().toString());
    }

    @Test
    @DisplayName("拒绝非法 MIME 与非法 base64")
    void rejectInvalid() {
        ReflectionTestUtils.setField(support, "enabled", true);
        String b64 = Base64.getEncoder().encodeToString("x".getBytes());
        assertThrows(IllegalArgumentException.class, () -> support.resolve(b64, "application/pdf"));
        assertThrows(IllegalArgumentException.class, () -> support.resolve("!!!not-base64!!!", "image/png"));
    }

    @Test
    @DisplayName("拒绝超过大小上限的图片")
    void rejectTooLarge() {
        ReflectionTestUtils.setField(support, "enabled", true);
        ReflectionTestUtils.setField(support, "maxBytes", 4L);
        String b64 = Base64.getEncoder().encodeToString("12345".getBytes());
        assertThrows(IllegalArgumentException.class, () -> support.resolve(b64, "image/png"));
    }
}
