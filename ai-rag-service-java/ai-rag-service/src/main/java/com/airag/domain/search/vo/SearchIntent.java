package com.airag.domain.search.vo;

import java.util.Locale;

/**
 * 统一意图档位（专家模式设计方案 §12）：chat / kb / web。
 *
 * <p>与既有分类正交，不新增第四套口径：</p>
 * <ul>
 *   <li>chat：闲聊/常识，跳过检索；兼容旧 direct 档。</li>
 *   <li>kb：知识库检索（默认档，也是判定失败/未配置时的保守回退档）。
 *       进入 kb 后再由 {@code QueryRouteResolver} 分 L0/L1/L2/L3。</li>
 *   <li>web：联网检索，复用 WebSearchFacade；与 EXPERT(L3) 互斥。</li>
 * </ul>
 */
public enum SearchIntent {
    CHAT,
    KB,
    WEB;

    /** 请求/响应中的字符串取值（小写）。 */
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * 宽松解析：仅接受 chat/kb/web（大小写不敏感），其余返回 null。
     * 调用方据此区分「未指定」与「非法值」，非法值一律按未指定（保守 kb）处理。
     */
    public static SearchIntent parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** 是否跳过知识库检索（chat 档）。 */
    public boolean skipRetrieval() {
        return this == CHAT;
    }

    /** 是否走联网检索（web 档）。 */
    public boolean useWeb() {
        return this == WEB;
    }
}
