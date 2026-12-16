package com.airag.controller.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * AI-to-AI 需求对齐通道 — 提交问题请求。
 *
 * @author RAG Team
 * @since 2026-07-26
 */
public class QaAskRequest {

    @NotNull(message = "question must not be null")
    @Size(min = 1, max = 2000, message = "question length must be between 1 and 2000")
    private String question;

    @NotNull(message = "questionType must not be null")
    private String questionType;

    @NotNull(message = "callerSystem must not be null")
    private String callerSystem;

    /** 优先级：normal（默认）/ urgent */
    private String priority;

    /** 调用方已阅读过的相关文档名称列表 */
    private List<String> relatedDocuments;

    /** 调用方的额外上下文信息 */
    private String context;

    /** 追问目标问题 ID（多轮对话时使用） */
    private String followUpTo;

    public String getQuestion() { return question; }
    public void setQuestion(String question) { this.question = question; }
    public String getQuestionType() { return questionType; }
    public void setQuestionType(String questionType) { this.questionType = questionType; }
    public String getCallerSystem() { return callerSystem; }
    public void setCallerSystem(String callerSystem) { this.callerSystem = callerSystem; }
    public String getPriority() { return priority; }
    public void setPriority(String priority) { this.priority = priority; }
    public List<String> getRelatedDocuments() { return relatedDocuments; }
    public void setRelatedDocuments(List<String> relatedDocuments) { this.relatedDocuments = relatedDocuments; }
    public String getContext() { return context; }
    public void setContext(String context) { this.context = context; }
    public String getFollowUpTo() { return followUpTo; }
    public void setFollowUpTo(String followUpTo) { this.followUpTo = followUpTo; }
}
