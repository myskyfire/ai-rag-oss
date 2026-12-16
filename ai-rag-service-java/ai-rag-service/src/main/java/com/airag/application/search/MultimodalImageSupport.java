package com.airag.application.search;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeType;
import org.springframework.ai.content.Media;

import java.util.Base64;
import java.util.Set;

/**
 * 多模态图片输入支持（P2-15 可运行骨架）。
 *
 * <p>负责把请求里的图片 base64 安全地转成 Spring AI {@link Media}：
 * 支持 data URI 前缀、MIME 白名单、解码后大小上限；拒绝非法输入并给明确提示。</p>
 *
 * <p>默认关闭（{@code rag.ask.multimodal-enabled=false}）。是否真正可用还取决于
 * 当前 LLM 模型是否支持 vision——骨架不替模型做能力承诺，调用失败按既有 LLM 错误降级。</p>
 */
@Component
public class MultimodalImageSupport {

    private static final Logger LOGGER = LoggerFactory.getLogger(MultimodalImageSupport.class);

    @Value("${rag.ask.multimodal-enabled:false}")
    private boolean enabled = false;

    /** 解码后图片大小上限（字节），默认 20MB。 */
    @Value("${rag.ask.multimodal-max-bytes:20971520}")
    private long maxBytes = 20L * 1024 * 1024;

    private static final Set<String> ALLOWED_MIME = Set.of(
        "image/png", "image/jpeg", "image/gif", "image/webp", "image/bmp");

    public boolean isEnabled() { return enabled; }

    /** 有图片输入且功能开启时返回 Media；否则返回 null（走纯文本链路）。 */
    public Media resolve(String base64, String mimeHint) {
        if (!enabled || base64 == null || base64.isBlank()) {
            return null;
        }
        String mime = normalizeMime(base64, mimeHint);
        if (!ALLOWED_MIME.contains(mime)) {
            throw new IllegalArgumentException("不支持的图片类型: " + mime + "，仅支持 png/jpeg/gif/webp/bmp");
        }
        String payload = stripDataUri(base64);
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(payload);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("图片 base64 解码失败");
        }
        if (bytes.length == 0) {
            throw new IllegalArgumentException("图片内容为空");
        }
        if (bytes.length > maxBytes) {
            throw new IllegalArgumentException("图片超过大小上限（" + (maxBytes / 1024 / 1024) + "MB）");
        }
        LOGGER.info("【多模态问答】已装载图片 | mime={} | bytes={}", mime, bytes.length);
        return Media.builder().mimeType(MimeType.valueOf(mime)).data(bytes).build();
    }

    /** 从 data:image/png;base64,xxx 前缀提取 MIME；无前缀用 hint 或默认 image/png。 */
    private static String normalizeMime(String base64, String mimeHint) {
        String lower = base64.toLowerCase();
        if (lower.startsWith("data:") && lower.contains(";base64,")) {
            int end = lower.indexOf(";base64,");
            return lower.substring(5, end).trim();
        }
        return mimeHint == null || mimeHint.isBlank() ? "image/png" : mimeHint.toLowerCase();
    }

    private static String stripDataUri(String base64) {
        int comma = base64.indexOf(',');
        if (base64.toLowerCase().startsWith("data:") && comma > 0) {
            return base64.substring(comma + 1);
        }
        return base64;
    }
}
