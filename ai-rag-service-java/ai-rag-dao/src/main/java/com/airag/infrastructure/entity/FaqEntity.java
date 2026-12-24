package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

@TableName("kb_faq")
public class FaqEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long kbId;
    private Long itemId;
    private Long teamId;
    private String productLine;
    private String faqCategory;
    private String question;
    private String questionAlias;
    /** 反例问 JSON 数组文本，命中则剔除该条目，不写入正文索引 */
    private String negativeQuestions;
    private String answer;
    private String answerSteps;
    private String sourceType;
    private String sourceUrl;
    /** 来源文档稳定键，回链文件/版本/条款 */
    private String sourceDocKey;
    private String visibilityScope;
    private String versionNo;
    private String status;
    /** 审核态（统一词表）：published / in_review / draft；兼容存量 approved / pending / rejected */
    private String reviewStatus;
    /** 生效时间窗（NULL=无限制） */
    private LocalDateTime effectiveFrom;
    private LocalDateTime effectiveTo;
    private Integer isDeleted;
    private Long ownerId;
    private Long createdBy;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }
    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }
    public String getProductLine() { return productLine; }
    public void setProductLine(String productLine) { this.productLine = productLine; }
    public String getFaqCategory() { return faqCategory; }
    public void setFaqCategory(String faqCategory) { this.faqCategory = faqCategory; }
    public String getQuestion() { return question; }
    public void setQuestion(String question) { this.question = question; }
    public String getQuestionAlias() { return questionAlias; }
    public void setQuestionAlias(String questionAlias) { this.questionAlias = questionAlias; }
    public String getNegativeQuestions() { return negativeQuestions; }
    public void setNegativeQuestions(String negativeQuestions) { this.negativeQuestions = negativeQuestions; }
    public String getAnswer() { return answer; }
    public void setAnswer(String answer) { this.answer = answer; }
    public String getAnswerSteps() { return answerSteps; }
    public void setAnswerSteps(String answerSteps) { this.answerSteps = answerSteps; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getSourceUrl() { return sourceUrl; }
    public void setSourceUrl(String sourceUrl) { this.sourceUrl = sourceUrl; }
    public String getSourceDocKey() { return sourceDocKey; }
    public void setSourceDocKey(String sourceDocKey) { this.sourceDocKey = sourceDocKey; }
    public String getVisibilityScope() { return visibilityScope; }
    public void setVisibilityScope(String visibilityScope) { this.visibilityScope = visibilityScope; }
    public String getVersionNo() { return versionNo; }
    public void setVersionNo(String versionNo) { this.versionNo = versionNo; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getReviewStatus() { return reviewStatus; }
    public void setReviewStatus(String reviewStatus) { this.reviewStatus = reviewStatus; }
    public LocalDateTime getEffectiveFrom() { return effectiveFrom; }
    public void setEffectiveFrom(LocalDateTime effectiveFrom) { this.effectiveFrom = effectiveFrom; }
    public LocalDateTime getEffectiveTo() { return effectiveTo; }
    public void setEffectiveTo(LocalDateTime effectiveTo) { this.effectiveTo = effectiveTo; }
    public Integer getIsDeleted() { return isDeleted; }
    public void setIsDeleted(Integer isDeleted) { this.isDeleted = isDeleted; }
    public Long getOwnerId() { return ownerId; }
    public void setOwnerId(Long ownerId) { this.ownerId = ownerId; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
}
