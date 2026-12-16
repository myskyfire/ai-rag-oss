package com.airag.controller.request;

import jakarta.validation.constraints.NotNull;

/**
 * AI-to-AI 需求对齐通道 — 查询回复请求。
 *
 * @author RAG Team
 * @since 2026-07-26
 */
public class QaGetReplyRequest {

    @NotNull(message = "questionId must not be null")
    private String questionId;

    @NotNull(message = "callerSystem must not be null")
    private String callerSystem;

    public String getQuestionId() { return questionId; }
    public void setQuestionId(String questionId) { this.questionId = questionId; }
    public String getCallerSystem() { return callerSystem; }
    public void setCallerSystem(String callerSystem) { this.callerSystem = callerSystem; }
}
