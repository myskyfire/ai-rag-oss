package com.airag.domain.permission;

/**
 * 文档级密级 / 用户可见等级（v2.2）。
 *
 * <p>设计依据：{@code 元数据体系与失败处理改造方案.md} §4/§6。这里刻意复用 KB 级
 * {@code sensitivityLevel} 的三档取值（normal/sensitive/restricted），而不是另起
 * "公开/内部/机密/绝密"四档——理由：①同一套词减少认知负担与配置割裂；②文档方案明确
 * 要求"继承 sensitivityLevel 但下沉到文档"；③完整四档 ABAC 属另一方案
 * （{@code RAG行级ABAC与知识生命周期审批流实施方案.md}）的范围，依赖 LDAP 组织同步，
 * 不在本改造内。后续若要升级四档，只需在此枚举扩展并给旧值做映射。</p>
 *
 * <p>比较语义：等级序号越大越"机密"。用户可见等级 ≥ 文档密级时才可见。
 * 缺省（null / 未知值）一律按 {@link #NORMAL} 处理——保证存量文档与未配置用户不误伤。</p>
 */
public enum ClassificationLevel {

    /** 普通（最低，缺省值） */
    NORMAL("normal", 0),
    /** 敏感 */
    SENSITIVE("sensitive", 1),
    /** 受限（最高） */
    RESTRICTED("restricted", 2);

    private final String code;
    private final int rank;

    ClassificationLevel(String code, int rank) {
        this.code = code;
        this.rank = rank;
    }

    public String getCode() {
        return code;
    }

    public int getRank() {
        return rank;
    }

    /** 解析等级码；null/未知值回退到 NORMAL（容错优先，避免误伤存量）。 */
    public static ClassificationLevel fromCode(String code) {
        if (code == null || code.isBlank()) {
            return NORMAL;
        }
        String normalized = code.trim().toLowerCase();
        for (ClassificationLevel level : values()) {
            if (level.code.equals(normalized)) {
                return level;
            }
        }
        return NORMAL;
    }

    /** 用户可见等级是否足以查看该密级的文档。 */
    public static boolean canView(String userClearanceCode, String docClassificationCode) {
        return fromCode(userClearanceCode).rank >= fromCode(docClassificationCode).rank;
    }

    /** 当前等级（作为用户可见等级）是否足以查看给定密级的文档。 */
    public boolean canViewLevel(String docClassificationCode) {
        return this.rank >= fromCode(docClassificationCode).rank;
    }
}
