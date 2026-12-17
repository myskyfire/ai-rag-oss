package com.airag.domain.review;

/**
 * 知识审批发布态（P1-7）。
 *
 * <p>与 {@code lifecycleState}（active/archived/pending_purge，治理策略维度）正交：
 * 本枚举描述「内容是否经过评审、是否允许进入检索与问答」。
 * 存量数据默认 published，向前兼容。</p>
 */
public enum ReviewStatus {

    DRAFT("draft", "草稿"),
    IN_REVIEW("in_review", "评审中"),
    /**
     * 已批准待入库：审批已通过，但解析/切片/embedding/建索引尚未完成。
     * 此态不可检索；只有入库回调成功后才跃迁到 {@link #PUBLISHED}。
     * 引入本态是为了把「审批通过」与「可检索」严格解耦——避免未入库文档被检索到，
     * 也避免垃圾文档在审批前就消耗 embedding token。
     *
     * <p><b>刻意不用 {@code approved} 作为 code</b>：FAQ 旧词表里 approved=已发布（存量数据不迁移），
     * 与 fromCode 共用判定链。用独立的 {@code approved_pending_index} 避免污染 FAQ 存量语义。</p>
     */
    APPROVED_PENDING_INDEX("approved_pending_index", "已批准待入库"),
    PUBLISHED("published", "已发布"),
    /** 已申请删除、待管理员裁决：审批前仍保留条目（检索侧只认 published，故此时已不可检索）。 */
    PENDING_DELETE("pending_delete", "待删除审批"),
    DEPRECATED("deprecated", "已弃用"),
    ARCHIVED("archived", "已归档");

    private final String code;
    private final String label;

    ReviewStatus(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String getCode() { return code; }
    public String getLabel() { return label; }

    /**
     * FAQ 旧审批词表别名（pending/approved/rejected）→ 统一生命周期词表。
     * 存量 kb_faq 数据不迁移，通过别名归一化到同一套判定，消除两套词表割裂。
     */
    private static String normalizeAlias(String code) {
        if (code == null) {
            return null;
        }
        return switch (code.trim().toLowerCase()) {
            // FAQ 旧词表 approved=已发布，存量数据不迁移，必须保持该别名。
            // 新的「已批准待入库」态使用独立 code approved_pending_index，不与此冲突。
            case "approved", "pass", "通过" -> "published";
            case "pending", "reviewing", "in_review" -> "in_review";
            case "rejected", "fail", "驳回" -> "draft";
            default -> code.trim().toLowerCase();
        };
    }

    /**
     * 未知值回退 published：审批维度最安全的默认是"按既有行为可被检索"。
     * 若回退到 draft，历史脏数据会让大量文档突然从检索中消失。
     * 兼容 FAQ 旧词表别名。
     */
    public static ReviewStatus fromCode(String code) {
        String normalized = normalizeAlias(code);
        if (normalized == null || normalized.isBlank()) {
            return PUBLISHED;
        }
        for (ReviewStatus status : values()) {
            if (status.code.equals(normalized)) {
                return status;
            }
        }
        return PUBLISHED;
    }

    /** 是否可参与检索（统一入口，含 FAQ 旧词表别名）。 */
    public static boolean isRetrievable(String code) {
        return fromCode(code).retrievable();
    }

    /** 是否允许进入检索与问答池。 */
    public boolean retrievable() {
        return this == PUBLISHED;
    }
}
