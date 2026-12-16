package com.airag.application.qa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * QA 队列配置属性。
 *
 * <p>从 application.yml 的 rag.qa 段读取，或使用默认值。</p>
 *
 * @author RAG Team
 * @since 2026-07-26
 */
@Component
@ConfigurationProperties(prefix = "rag.qa")
public class QaQueueProperties {

    /** 队列根目录（相对于项目根目录的路径） */
    /** 队列根目录，相对于项目根目录（ai-rag-service-java/），指向平级的 ai-rag-doc */
    private String queueBasePath = "../ai-rag-doc/out-system-ai-requirement/ai-qa-queue";

    /** 审核策略：strict/auto_low_risk/auto_all */
    private String reviewPolicy = "strict";

    /** 同一 callerSystem 每小时最大提交数 */
    private int maxSubmissionsPerHour = 10;

    /** pending 队列最大条数 */
    private int maxPendingSize = 50;

    /** 问题存活天数（超过后归档） */
    private int questionTtlDays = 30;

    /** 最大追问轮次 */
    private int maxReplyRounds = 2;

    // ---- getters/setters ----

    public String getQueueBasePath() { return queueBasePath; }
    public void setQueueBasePath(String queueBasePath) { this.queueBasePath = queueBasePath; }
    public String getReviewPolicy() { return reviewPolicy; }
    public void setReviewPolicy(String reviewPolicy) { this.reviewPolicy = reviewPolicy; }
    public int getMaxSubmissionsPerHour() { return maxSubmissionsPerHour; }
    public void setMaxSubmissionsPerHour(int maxSubmissionsPerHour) { this.maxSubmissionsPerHour = maxSubmissionsPerHour; }
    public int getMaxPendingSize() { return maxPendingSize; }
    public void setMaxPendingSize(int maxPendingSize) { this.maxPendingSize = maxPendingSize; }
    public int getQuestionTtlDays() { return questionTtlDays; }
    public void setQuestionTtlDays(int questionTtlDays) { this.questionTtlDays = questionTtlDays; }
    public int getMaxReplyRounds() { return maxReplyRounds; }
    public void setMaxReplyRounds(int maxReplyRounds) { this.maxReplyRounds = maxReplyRounds; }
}
