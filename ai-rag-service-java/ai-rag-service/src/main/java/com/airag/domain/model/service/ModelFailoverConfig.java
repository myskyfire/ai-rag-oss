package com.airag.domain.model.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 模型主备配置解析：从 {@code kb_model.ext_config} 的 JSON 里读出备用模型编码。
 *
 * <p>设计取舍：{@code ext_config} 是自由 JSON 字符串，备用模型只是其中一个简单标量字段
 * （{@code fallbackModelCode}）。为把它塞进 domain 层而不引入 Jackson 依赖、也不新增数据库列，
 * 这里用一个宽松正则提取——目标字段是 {@code "key":"value"} 形式，正则足够且不误伤其它字段。</p>
 *
 * <p>未配置、空串、非 JSON 一律返回 {@code null}（=不启用主备），保持既有行为不变。
 * 这是一个纯函数工具类，便于单测覆盖畸形输入。</p>
 */
public final class ModelFailoverConfig {

    /** ext_config 里的备用模型编码字段名。 */
    public static final String KEY = "fallbackModelCode";

    private static final Pattern PATTERN = Pattern.compile(
            "[\"']" + Pattern.quote(KEY) + "[\"']\\s*:\\s*[\"']([^\"']+)[\"']");

    private ModelFailoverConfig() {
    }

    /**
     * 从扩展配置里解析备用模型编码。
     *
     * @param extConfig {@code kb_model.ext_config} 原始字符串，可为 null
     * @return 备用模型编码；未配置或解析失败返回 {@code null}
     */
    public static String fallbackModelCode(String extConfig) {
        if (extConfig == null || extConfig.isBlank()) {
            return null;
        }
        Matcher matcher = PATTERN.matcher(extConfig);
        if (!matcher.find()) {
            return null;
        }
        String code = matcher.group(1).trim();
        return code.isEmpty() ? null : code;
    }
}
