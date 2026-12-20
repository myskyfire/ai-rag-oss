package com.airag.application.search;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.content.Media;
import org.springframework.test.util.ReflectionTestUtils;
import com.airag.domain.search.dto.ImageInput;

import java.util.Base64;
import java.util.List;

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

    @Test
    @DisplayName("多图解析：按顺序返回多个 Media")
    void resolveAllMultiple() {
        ReflectionTestUtils.setField(support, "enabled", true);
        String b64a = Base64.getEncoder().encodeToString("A".getBytes());
        String b64b = Base64.getEncoder().encodeToString("B".getBytes());
        List<Media> medias = support.resolveAll(List.of(
                new ImageInput(b64a, "image/png"),
                new ImageInput("data:image/jpeg;base64," + b64b, null)));
        assertEquals(2, medias.size());
        assertEquals("image/png", medias.get(0).getMimeType().toString());
        assertEquals("image/jpeg", medias.get(1).getMimeType().toString());
    }

    @Test
    @DisplayName("多图解析：关闭时返回空列表")
    void resolveAllDisabled() {
        ReflectionTestUtils.setField(support, "enabled", false);
        List<Media> medias = support.resolveAll(List.of(new ImageInput("abc", "image/png")));
        assertTrue(medias.isEmpty());
    }

    @Test
    @DisplayName("多图解析：超过张数上限抛异常")
    void resolveAllRejectTooMany() {
        ReflectionTestUtils.setField(support, "enabled", true);
        ReflectionTestUtils.setField(support, "maxImages", 2);
        String b64 = Base64.getEncoder().encodeToString("A".getBytes());
        List<ImageInput> inputs = List.of(
                new ImageInput(b64, "image/png"),
                new ImageInput(b64, "image/png"),
                new ImageInput(b64, "image/png"));
        assertThrows(IllegalArgumentException.class, () -> support.resolveAll(inputs));
    }

    @Test
    @DisplayName("多图解析：空图抛异常")
    void resolveAllRejectEmpty() {
        ReflectionTestUtils.setField(support, "enabled", true);
        assertThrows(IllegalArgumentException.class,
                () -> support.resolveAll(List.of(new ImageInput("", "image/png"))));
    }
}
