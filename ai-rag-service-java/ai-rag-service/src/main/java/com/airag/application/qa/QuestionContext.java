package com.airag.application.qa;

import java.time.Instant;
import java.util.List;

/**
 * 问题上下文 DTO — 贯穿从提交到回复的完整生命周期。
 *
 * <p>同时用作文件队列的序列化格式（Jackson JSON）。</p>
 *
 * @author RAG Team
 * @since 2026-07-26
 */
public class QuestionContext {

    /** 问题唯一标识，格式 q_{callerSystem}_{timestamp}_{random} */
    private String questionId;

    /** 问题类型：capability_inquiry/gap_confirmation/usage_guide/alternative_inquiry/feature_request/other */
    private String questionType;

    /** 调用方系统标识 */
    private String callerSystem;

    /** 优先级：normal/urgent */
    private String priority;

    /** 问题正文（Markdown） */
    private String question;

    /** 调用方已阅读的相关文档列表 */
    private List<String> relatedDocuments;

    /** 额外上下文信息 */
    private String context;

    /** 追问目标问题 ID（多轮对话时使用） */
    private String followUpTo;

    /** 提交时间（ISO 8601） */
    private Instant submittedAt;

    /** 当前状态：pending/processing/replied */
    private String status;

    /** 当前回复轮次（0=初始提问，1=第1轮回复，2=第2轮即最终） */
    private int replyRound;

    /** 鉴权信息 */
    private AuthInfo authInfo;

    /** 回复内容（仅 status=replied 时有值） */
    private Reply reply;

    /** 人工审核信息 */
    private HumanReview humanReview;

    // ---- 内嵌类 ----

    public static class AuthInfo {
        private String systemId;
        private String externalUserId;
        private String internalUserId;
        /** 行为主体类型：human | service | agent（缺省 human） */
        private String actorType;
        /** 行为主体标识：真人可空；service=systemId；agent=agentId */
        private String actorId;
        /** 委托模式：direct | delegated | autonomous（缺省 direct） */
        private String delegationMode;

        public String getSystemId() { return systemId; }
        public void setSystemId(String systemId) { this.systemId = systemId; }
        public String getExternalUserId() { return externalUserId; }
        public void setExternalUserId(String externalUserId) { this.externalUserId = externalUserId; }
        public String getInternalUserId() { return internalUserId; }
        public void setInternalUserId(String internalUserId) { this.internalUserId = internalUserId; }
        public String getActorType() { return actorType; }
        public void setActorType(String actorType) { this.actorType = actorType; }
        public String getActorId() { return actorId; }
        public void setActorId(String actorId) { this.actorId = actorId; }
        public String getDelegationMode() { return delegationMode; }
        public void setDelegationMode(String delegationMode) { this.delegationMode = delegationMode; }

        /**
         * 会话/回复的隔离键：subject（externalUserId）+ actor（actorType:actorId）。
         *
         * <p>同一平台的不同终端用户必须隔离；数字员工场景下，同一用户由不同 Agent 发起的
         * 问答也应隔离（各自有独立记忆）。缺省 actor 时不改变存量隔离语义（仅 subject）。</p>
         */
        public String isolationKey() {
            String subject = externalUserId == null ? "" : externalUserId;
            String type = actorType == null || actorType.isBlank() ? "human" : actorType;
            String id = actorId == null ? "" : actorId;
            // human/direct 且无显式 actorId：保持存量隔离键，仅 subject
            if ("human".equals(type) && id.isEmpty()) {
                return subject;
            }
            return subject + "|" + type + ":" + id;
        }
    }

    public static class Reply {
        private String summary;
        private String detailedAnswer;
        private CapabilityMatch capabilityMatch;
        private List<ActionItem> actionItems;
        private List<Reference> references;
        private int replyRound;
        private boolean isFinal;
        private String repliedAt;

        public String getSummary() { return summary; }
        public void setSummary(String summary) { this.summary = summary; }
        public String getDetailedAnswer() { return detailedAnswer; }
        public void setDetailedAnswer(String detailedAnswer) { this.detailedAnswer = detailedAnswer; }
        public CapabilityMatch getCapabilityMatch() { return capabilityMatch; }
        public void setCapabilityMatch(CapabilityMatch capabilityMatch) { this.capabilityMatch = capabilityMatch; }
        public List<ActionItem> getActionItems() { return actionItems; }
        public void setActionItems(List<ActionItem> actionItems) { this.actionItems = actionItems; }
        public List<Reference> getReferences() { return references; }
        public void setReferences(List<Reference> references) { this.references = references; }
        public int getReplyRound() { return replyRound; }
        public void setReplyRound(int replyRound) { this.replyRound = replyRound; }
        public boolean isFinal() { return isFinal; }
        public void setFinal(boolean isFinal) { this.isFinal = isFinal; }
        public String getRepliedAt() { return repliedAt; }
        public void setRepliedAt(String repliedAt) { this.repliedAt = repliedAt; }
    }

    public static class CapabilityMatch {
        /** full_match/partial_match/combinable/gap/not_applicable/rejected（rejected=安全护栏拒绝） */
        private String level;
        private List<String> matchedFeatures;
        private String gapDescription;

        public String getLevel() { return level; }
        public void setLevel(String level) { this.level = level; }
        public List<String> getMatchedFeatures() { return matchedFeatures; }
        public void setMatchedFeatures(List<String> matchedFeatures) { this.matchedFeatures = matchedFeatures; }
        public String getGapDescription() { return gapDescription; }
        public void setGapDescription(String gapDescription) { this.gapDescription = gapDescription; }
    }

    public static class ActionItem {
        private String action;
        private String detail;
        /** zero/config_only/small/medium/large */
        private String effort;

        public String getAction() { return action; }
        public void setAction(String action) { this.action = action; }
        public String getDetail() { return detail; }
        public void setDetail(String detail) { this.detail = detail; }
        public String getEffort() { return effort; }
        public void setEffort(String effort) { this.effort = effort; }
    }

    public static class Reference {
        private String docName;
        private String section;
        private String relevance;

        public String getDocName() { return docName; }
        public void setDocName(String docName) { this.docName = docName; }
        public String getSection() { return section; }
        public void setSection(String section) { this.section = section; }
        public String getRelevance() { return relevance; }
        public void setRelevance(String relevance) { this.relevance = relevance; }
    }

    public static class HumanReview {
        private boolean needed;
        private String reason;
        private String suggestedAction;
        private String reviewedBy;
        private String reviewedAt;
        private boolean approved;
        private String notes;

        public boolean isNeeded() { return needed; }
        public void setNeeded(boolean needed) { this.needed = needed; }
        public String getReason() { return reason; }
        public void setReason(String reason) { this.reason = reason; }
        public String getSuggestedAction() { return suggestedAction; }
        public void setSuggestedAction(String suggestedAction) { this.suggestedAction = suggestedAction; }
        public String getReviewedBy() { return reviewedBy; }
        public void setReviewedBy(String reviewedBy) { this.reviewedBy = reviewedBy; }
        public String getReviewedAt() { return reviewedAt; }
        public void setReviewedAt(String reviewedAt) { this.reviewedAt = reviewedAt; }
        public boolean isApproved() { return approved; }
        public void setApproved(boolean approved) { this.approved = approved; }
        public String getNotes() { return notes; }
        public void setNotes(String notes) { this.notes = notes; }
    }

    // ---- 主类 Getter/Setter ----

    public String getQuestionId() { return questionId; }
    public void setQuestionId(String questionId) { this.questionId = questionId; }
    public String getQuestionType() { return questionType; }
    public void setQuestionType(String questionType) { this.questionType = questionType; }
    public String getCallerSystem() { return callerSystem; }
    public void setCallerSystem(String callerSystem) { this.callerSystem = callerSystem; }
    public String getPriority() { return priority; }
    public void setPriority(String priority) { this.priority = priority; }
    public String getQuestion() { return question; }
    public void setQuestion(String question) { this.question = question; }
    public List<String> getRelatedDocuments() { return relatedDocuments; }
    public void setRelatedDocuments(List<String> relatedDocuments) { this.relatedDocuments = relatedDocuments; }
    public String getContext() { return context; }
    public void setContext(String context) { this.context = context; }
    public String getFollowUpTo() { return followUpTo; }
    public void setFollowUpTo(String followUpTo) { this.followUpTo = followUpTo; }
    public Instant getSubmittedAt() { return submittedAt; }
    public void setSubmittedAt(Instant submittedAt) { this.submittedAt = submittedAt; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public int getReplyRound() { return replyRound; }
    public void setReplyRound(int replyRound) { this.replyRound = replyRound; }
    public AuthInfo getAuthInfo() { return authInfo; }
    public void setAuthInfo(AuthInfo authInfo) { this.authInfo = authInfo; }
    public Reply getReply() { return reply; }
    public void setReply(Reply reply) { this.reply = reply; }
    public HumanReview getHumanReview() { return humanReview; }
    public void setHumanReview(HumanReview humanReview) { this.humanReview = humanReview; }
}
