package com.airag.domain.model.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 模型调用限流配置解析：从 {@code kb_model.ext_config} 的 JSON 里读出每模型
 * 并发上限（{@code maxConcurrency}）与每秒请求数（{@code qps}）。
 *
 * <p>与 {@link ModelFailoverConfig} 同款取舍：ext_config 是自由 JSON 字符串，
 * 不新增数据库列、不引入 Jackson 依赖，用宽松正则提取 {@code "key": number} 标量。
 * 未配置、非数字、负数一律返回 0（=不限流），保持既有行为不变。</p>
 */
public final class ModelRateLimitConfig {

    public static final String KEY_MAX_CONCURRENCY = "maxConcurrency";
    public static final String KEY_QPS = "qps";

    private static final Pattern MAX_CC = numberPattern(KEY_MAX_CONCURRENCY);
    private static final Pattern QPS = numberPattern(KEY_QPS);

    private ModelRateLimitConfig() {}

    private static Pattern numberPattern(String key) {
        return Pattern.compile("[\"']" + Pattern.quote(key) + "[\"']\\s*:\\s*(-?\\d+)");
    }

    private static int parse(Pattern pattern, String extConfig) {
        if (extConfig == null || extConfig.isBlank()) {
            return 0;
        }
        Matcher matcher = pattern.matcher(extConfig);
        if (!matcher.find()) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(matcher.group(1).trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 每模型并发上限；0 = 不限流。 */
    public static int maxConcurrency(String extConfig) {
        return parse(MAX_CC, extConfig);
    }

    /** 每模型 QPS；0 = 不限流。 */
    public static int qps(String extConfig) {
        return parse(QPS, extConfig);
    }
}
