package com.airag.application.search;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeType;
import org.springframework.ai.content.Media;
import com.airag.application.system.DynamicConfigService;
import com.airag.domain.search.dto.ImageInput;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    /** 解码后单张图片大小上限（字节），默认 20MB。 */
    @Value("${rag.ask.multimodal-max-bytes:20971520}")
    private long maxBytes = 20L * 1024 * 1024;

    /** 单轮图片张数上限，默认 9 张。 */
    @Value("${rag.ask.multimodal-max-images:9}")
    private int maxImages = 9;

    /**
     * 页面可配开关：管理员可在系统设置页覆盖上述 deployment 默认值。
     * 可选注入，缺失（如单测直接 new）时退回纯 @Value 行为。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DynamicConfigService dynamicConfigService;

    /** 页面开关 key：与配置文件默认值同名，便于运维对照。 */
    public static final String SWITCH_ENABLED = "rag.ask.multimodal-enabled";
    public static final String SWITCH_MAX_IMAGES = "rag.ask.multimodal-max-images";
    public static final String SWITCH_MAX_BYTES = "rag.ask.multimodal-max-bytes";

    private static final Set<String> ALLOWED_MIME = Set.of(
        "image/png", "image/jpeg", "image/gif", "image/webp", "image/bmp");

    /** 是否启用：页面开关优先，未配置时用配置文件默认值。 */
    public boolean isEnabled() {
        return dynamicConfigService == null
            ? enabled
            : dynamicConfigService.getBooleanSwitch(SWITCH_ENABLED, enabled);
    }

    /** 单轮图片张数上限：页面开关优先。 */
    public int getMaxImages() {
        return dynamicConfigService == null
            ? maxImages
            : dynamicConfigService.getIntSwitch(SWITCH_MAX_IMAGES, maxImages);
    }

    /** 单张图片大小上限（字节）：页面开关优先。 */
    public long getMaxBytes() {
        return dynamicConfigService == null
            ? maxBytes
            : longSwitch(SWITCH_MAX_BYTES, maxBytes);
    }

    private long longSwitch(String key, long defaultValue) {
        try {
            return Long.parseLong(dynamicConfigService.getSwitch(key, String.valueOf(defaultValue)));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * 供系统设置页展示：返回每个开关的当前生效值、配置文件默认值与页面是否已覆盖。
     */
    public Map<String, Object> describeSwitches() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(SWITCH_ENABLED, describe(Boolean.toString(isEnabled()), Boolean.toString(enabled)));
        out.put(SWITCH_MAX_IMAGES, describe(Integer.toString(getMaxImages()), Integer.toString(maxImages)));
        out.put(SWITCH_MAX_BYTES, describe(Long.toString(getMaxBytes()), Long.toString(maxBytes)));
        return out;
    }

    private Map<String, Object> describe(String effective, String configDefault) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("value", effective);
        item.put("configDefault", configDefault);
        item.put("overridden", !configDefault.equals(effective));
        return item;
    }

    /**
     * 解析多张图片为 Media 列表；无图片/功能关闭时返回空列表。
     *
     * <p>逐张复用 {@link #resolve(String, String)} 的校验（MIME 白名单、解码、大小上限），
     * 额外施加总张数上限，避免一次请求塞入过多图片拖垮视觉模型。</p>
     */
    public List<Media> resolveAll(List<ImageInput> inputs) {
        if (!isEnabled() || inputs == null || inputs.isEmpty()) {
            return List.of();
        }
        int limit = getMaxImages();
        if (inputs.size() > limit) {
            throw new IllegalArgumentException("图片数量超过上限（" + limit + " 张）");
        }
        List<Media> result = new ArrayList<>(inputs.size());
        for (ImageInput input : inputs) {
            if (input == null || input.getBase64() == null || input.getBase64().isBlank()) {
                throw new IllegalArgumentException("图片内容不能为空");
            }
            Media media = resolve(input.getBase64(), input.getMime());
            if (media != null) {
                result.add(media);
            }
        }
        return result;
    }

    /** 有图片输入且功能开启时返回 Media；否则返回 null（走纯文本链路）。 */
    public Media resolve(String base64, String mimeHint) {
        if (!isEnabled() || base64 == null || base64.isBlank()) {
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
        long byteLimit = getMaxBytes();
        if (bytes.length > byteLimit) {
            throw new IllegalArgumentException("图片超过大小上限（" + (byteLimit / 1024 / 1024) + "MB）");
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
