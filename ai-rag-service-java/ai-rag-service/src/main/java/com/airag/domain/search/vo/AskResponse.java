package com.airag.domain.search.vo;

import java.util.List;

public class AskResponse {

    private String answer;
    private List<SearchHitVO> references;
    private List<SearchHitVO> searchResults;
    /** 仅包含模型实际引用且服务端校验通过的证据；references 仍保留全部选中上下文语义。 */
    private List<AnswerCitationVO> citations;
    /** grounded / partially_grounded / ungrounded / disabled / search_only */
    private String groundingStatus;
    /** 有效引用占可用上下文的比例，范围 [0, 1]。 */
    private Double citationCoverage;
    /** 是否已成功写入旁路 provenance 记录。 */
    private Boolean provenanceAvailable;
    /** 本次问答日志 ID，前端提交反馈时需回传 */
    private Long queryLogId;
    /** LLM 成本治理：本次回答使用的模型编码 */
    private String llmModel;
    /** LLM 成本治理：输入 token 消耗 */
    private Integer promptTokens;
    /** LLM 成本治理：输出 token 消耗 */
    private Integer completionTokens;
    /** LLM 成本治理：总 token 消耗 */
    private Integer totalTokens;
    /** LLM 成本治理：成本估算（元，按 rag.cost 单价配置；未配置时为 null） */
    private java.math.BigDecimal costEstimate;
    /** LLM 调用是否成功；false 表示答案不可信，前端必须展示 errorMessage。 */
    private Boolean llmSuccess;
    /** LLM 失败原因（模型未配置 / 额度耗尽 / 网络错误等）；成功时为 null。 */
    private String errorMessage;
    /** 答案来源：llm（默认）/ faq_direct（FAQ 标准口径直接回答）。 */
    private String answerSource;

    /** §12 统一意图档位回显：chat / kb / web。 */
    private String intent;
    /** 答案级可信度（0-1，证据支撑度启发式估计，不等于事实验证）；未开启评分时为 null。 */
    private Double answerConfidence;
    /** 可信度等级：high / medium / low；未开启评分时为 null。 */
    private String answerConfidenceLevel;
    /** 证据冲突标注：上下文证据之间或答案中显式声明的冲突；未检测到时为空列表。 */
    private List<EvidenceConflictVO> evidenceConflicts;
    /** 是否存在需要人工核对的证据冲突提示；未启用检测时为 null。 */
    private Boolean conflictWarning;

    public AskResponse() {
    }

    public AskResponse(String answer, List<SearchHitVO> references, List<SearchHitVO> searchResults) {
        this.answer = answer;
        this.references = references;
        this.searchResults = searchResults;
    }

    public String getAnswer() { return answer; }
    public void setAnswer(String answer) { this.answer = answer; }
    public List<SearchHitVO> getReferences() { return references; }
    public void setReferences(List<SearchHitVO> references) { this.references = references; }
    public List<SearchHitVO> getSearchResults() { return searchResults; }
    public void setSearchResults(List<SearchHitVO> searchResults) { this.searchResults = searchResults; }
    public List<AnswerCitationVO> getCitations() { return citations; }
    public void setCitations(List<AnswerCitationVO> citations) { this.citations = citations; }
    public String getGroundingStatus() { return groundingStatus; }
    public void setGroundingStatus(String groundingStatus) { this.groundingStatus = groundingStatus; }
    public Double getCitationCoverage() { return citationCoverage; }
    public void setCitationCoverage(Double citationCoverage) { this.citationCoverage = citationCoverage; }
    public Boolean getProvenanceAvailable() { return provenanceAvailable; }
    public void setProvenanceAvailable(Boolean provenanceAvailable) { this.provenanceAvailable = provenanceAvailable; }
    public Long getQueryLogId() { return queryLogId; }
    public void setQueryLogId(Long queryLogId) { this.queryLogId = queryLogId; }
    public String getLlmModel() { return llmModel; }
    public void setLlmModel(String llmModel) { this.llmModel = llmModel; }
    public Integer getPromptTokens() { return promptTokens; }
    public void setPromptTokens(Integer promptTokens) { this.promptTokens = promptTokens; }
    public Integer getCompletionTokens() { return completionTokens; }
    public void setCompletionTokens(Integer completionTokens) { this.completionTokens = completionTokens; }
    public Integer getTotalTokens() { return totalTokens; }
    public void setTotalTokens(Integer totalTokens) { this.totalTokens = totalTokens; }
    public java.math.BigDecimal getCostEstimate() { return costEstimate; }
    public void setCostEstimate(java.math.BigDecimal costEstimate) { this.costEstimate = costEstimate; }
    public Boolean getLlmSuccess() { return llmSuccess; }
    public void setLlmSuccess(Boolean llmSuccess) { this.llmSuccess = llmSuccess; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public String getAnswerSource() { return answerSource; }
    public void setAnswerSource(String answerSource) { this.answerSource = answerSource; }
    public String getIntent() { return intent; }
    public void setIntent(String intent) { this.intent = intent; }
    public Double getAnswerConfidence() { return answerConfidence; }
    public void setAnswerConfidence(Double answerConfidence) { this.answerConfidence = answerConfidence; }
    public String getAnswerConfidenceLevel() { return answerConfidenceLevel; }
    public void setAnswerConfidenceLevel(String answerConfidenceLevel) { this.answerConfidenceLevel = answerConfidenceLevel; }
    public List<EvidenceConflictVO> getEvidenceConflicts() { return evidenceConflicts; }
    public void setEvidenceConflicts(List<EvidenceConflictVO> evidenceConflicts) { this.evidenceConflicts = evidenceConflicts; }
    public Boolean getConflictWarning() { return conflictWarning; }
    public void setConflictWarning(Boolean conflictWarning) { this.conflictWarning = conflictWarning; }
}
