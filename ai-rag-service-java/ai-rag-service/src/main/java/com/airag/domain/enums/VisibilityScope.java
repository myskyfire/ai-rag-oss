package com.airag.domain.enums;

/**
 * 可见范围枚举。
 *
 * <p>设计依据：{@code RAG权限模型详细设计文档.md} §7</p>
 *
 * @author Copilot
 * @since 2026-07-02
 */
public enum VisibilityScope {

    /** 全员可见 */
    PUBLIC("public"),

    /** 团队可见 */
    TEAM("team"),

    /** 项目可见 */
    PROJECT("project"),

    /** 私有（仅指定用户可见） */
    PRIVATE("private"),

    /** 自定义ACL */
    CUSTOM("custom");

    private final String value;

    VisibilityScope(String value) {
        this.value = value;
    }

    public String getValue() {
        return value;
    }

    public static VisibilityScope fromValue(String value) {
        for (VisibilityScope scope : VisibilityScope.values()) {
            if (scope.value.equals(value)) {
                return scope;
            }
        }
        return PUBLIC;
    }
}
