package com.airag.domain.faq.dto;

public class CreateFaqCommand {

    private Long kbId;
    private Long itemId;
    /** 所属团队 ID（由用例层按知识库归属解析写入，不信任前端传参）。 */
    private Long teamId;
    private String question;
    private String answer;
    private String answerSteps;
    private String faqCategory;
    private String productLine;
    private String sourceType;
    private String sourceUrl;
    private String visibilityScope;
    private Long createdBy;

    private String questionAlias;
    private String negativeQuestions;
    private String sourceDocKey;
    private String reviewStatus;
    private String effectiveFrom;
    private String effectiveTo;

    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }
    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }
    public String getQuestion() { return question; }
    public void setQuestion(String question) { this.question = question; }
    public String getAnswer() { return answer; }
    public void setAnswer(String answer) { this.answer = answer; }
    public String getAnswerSteps() { return answerSteps; }
    public void setAnswerSteps(String answerSteps) { this.answerSteps = answerSteps; }
    public String getFaqCategory() { return faqCategory; }
    public void setFaqCategory(String faqCategory) { this.faqCategory = faqCategory; }
    public String getProductLine() { return productLine; }
    public void setProductLine(String productLine) { this.productLine = productLine; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getSourceUrl() { return sourceUrl; }
    public void setSourceUrl(String sourceUrl) { this.sourceUrl = sourceUrl; }
    public String getVisibilityScope() { return visibilityScope; }
    public void setVisibilityScope(String visibilityScope) { this.visibilityScope = visibilityScope; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }

    public String getQuestionAlias() { return questionAlias; }
    public void setQuestionAlias(String questionAlias) { this.questionAlias = questionAlias; }
    public String getNegativeQuestions() { return negativeQuestions; }
    public void setNegativeQuestions(String negativeQuestions) { this.negativeQuestions = negativeQuestions; }
    public String getSourceDocKey() { return sourceDocKey; }
    public void setSourceDocKey(String sourceDocKey) { this.sourceDocKey = sourceDocKey; }
    public String getReviewStatus() { return reviewStatus; }
    public void setReviewStatus(String reviewStatus) { this.reviewStatus = reviewStatus; }
    public String getEffectiveFrom() { return effectiveFrom; }
    public void setEffectiveFrom(String effectiveFrom) { this.effectiveFrom = effectiveFrom; }
    public String getEffectiveTo() { return effectiveTo; }
    public void setEffectiveTo(String effectiveTo) { this.effectiveTo = effectiveTo; }
}
