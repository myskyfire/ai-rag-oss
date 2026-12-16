package com.airag.domain.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 缓存可观测状态五态（对标 WeKnora cache_status）。
 *
 * <p>写入 {@code log_query.cache_status}（varchar）。旧的 {@code cache_hit} 布尔列保留兼容：
 * 只有 {@link #HIT} 视为 true。语义：</p>
 * <ul>
 *   <li>HIT / MISS：明确命中或未命中缓存；</li>
 *   <li>UNREPORTED：模型协议未返回缓存 token，无法判定（最常见）；</li>
 *   <li>UNSUPPORTED：当前通道/模型不支持缓存。</li>
 * </ul>
 */
public enum CacheStatus {
    HIT("hit", "命中"),
    MISS("miss", "未命中"),
    UNREPORTED("unreported", "未上报"),
    UNSUPPORTED("unsupported", "不支持");

    @EnumValue
    @JsonValue
    private final String code;
    private final String label;

    CacheStatus(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String getCode() { return code; }
    public String getLabel() { return label; }

    /** 兼容旧 cache_hit 布尔列。 */
    public boolean isHit() {
        return this == HIT;
    }

    public static CacheStatus fromCodeOrNull(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        for (CacheStatus s : values()) {
            if (s.code.equalsIgnoreCase(code)) {
                return s;
            }
        }
        return null;
    }
}
