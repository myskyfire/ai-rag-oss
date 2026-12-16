package com.airag.domain.faq.vo;

public class FaqDetailVO {

    private Long id;
    private Long kbId;
    private Long itemId;
    private String question;
    private String questionAlias;
    private String negativeQuestions;
    private String answer;
    private String answerSteps;
    private String faqCategory;
    private String productLine;
    private String sourceType;
    private String sourceUrl;
    private String sourceDocKey;
    private String visibilityScope;
    private String versionNo;
    private String status;
    private String reviewStatus;
    private String effectiveFrom;
    private String effectiveTo;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }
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
    public String getFaqCategory() { return faqCategory; }
    public void setFaqCategory(String faqCategory) { this.faqCategory = faqCategory; }
    public String getProductLine() { return productLine; }
    public void setProductLine(String productLine) { this.productLine = productLine; }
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
    public String getEffectiveFrom() { return effectiveFrom; }
    public void setEffectiveFrom(String effectiveFrom) { this.effectiveFrom = effectiveFrom; }
    public String getEffectiveTo() { return effectiveTo; }
    public void setEffectiveTo(String effectiveTo) { this.effectiveTo = effectiveTo; }
}
