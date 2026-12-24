package com.airag.domain.search.service;

/**
 * 知识维护信号（工单的输入，来源可为查询懒触发或用户反馈）。
 *
 * <p>只携带可公开的低敏信息（标题、原因、断言摘要），不携带 chunk 正文或查询日志原文，
 * 防止通知侧越权泄露受限文档内容。</p>
 */
public record KnowledgeMaintenanceSignal(
        String issueType,
        Long itemId,
        Long relatedItemId,
        Long kbId,
        String reason,
        String evidence,
        String source,
        Long feedbackId,
        Long reportedBy) {

    public static final String TYPE_KNOWLEDGE_STALE = "knowledge_stale";
    public static final String TYPE_KNOWLEDGE_AGING = "knowledge_aging";
    public static final String TYPE_KNOWLEDGE_CONFLICT = "knowledge_conflict";
    public static final String TYPE_KNOWLEDGE_INCORRECT = "knowledge_incorrect";
    public static final String TYPE_KNOWLEDGE_UNSAFE = "knowledge_unsafe";

    public static final String SOURCE_QUERY_LAZY = "query_lazy";
    public static final String SOURCE_USER_FEEDBACK = "user_feedback";

    /** 兼容查询懒触发的既有六参构造。 */
    public KnowledgeMaintenanceSignal(String issueType, Long itemId, Long relatedItemId,
                                      Long kbId, String reason, String evidence) {
        this(issueType, itemId, relatedItemId, kbId, reason, evidence, SOURCE_QUERY_LAZY, null, null);
    }
}
