package com.airag.domain.eval.dto;

import java.util.List;

/**
 * 评测任务回调命令（Python 执行完成后回调 Java）。
 */
public class EvalTaskCallbackCommand {

    private String callbackId;
    private String taskCode;
    private String taskStatus;              // completed / failed
    private Integer totalCases;
    private Integer completedCases;
    private String metricSummary;           // JSON 字符串
    private String errorMessage;
    private List<EvalCaseResultDto> caseResults;

    public String getCallbackId() { return callbackId; }
    public void setCallbackId(String callbackId) { this.callbackId = callbackId; }
    public String getTaskCode() { return taskCode; }
    public void setTaskCode(String taskCode) { this.taskCode = taskCode; }
    public String getTaskStatus() { return taskStatus; }
    public void setTaskStatus(String taskStatus) { this.taskStatus = taskStatus; }
    public Integer getTotalCases() { return totalCases; }
    public void setTotalCases(Integer totalCases) { this.totalCases = totalCases; }
    public Integer getCompletedCases() { return completedCases; }
    public void setCompletedCases(Integer completedCases) { this.completedCases = completedCases; }
    public String getMetricSummary() { return metricSummary; }
    public void setMetricSummary(String metricSummary) { this.metricSummary = metricSummary; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public List<EvalCaseResultDto> getCaseResults() { return caseResults; }
    public void setCaseResults(List<EvalCaseResultDto> caseResults) { this.caseResults = caseResults; }

    public static class EvalCaseResultDto {
        private Long caseId;
        private Integer rank;
        private Double score;
        private String recallAtK;       // JSON
        private Double mrr;
        private String ndcgAtK;         // JSON
        private String recalledDocIds;  // JSON
        private String recalledChunkIds;// JSON
        private Integer latencyMs;
        private String errorMessage;
        private String answerText;
        private String citations;        // JSON
        private Integer tokenCount;
        private Double cost;
        private String failureType;
        private String answerMetricsJson; // JSON

        public Long getCaseId() { return caseId; }
        public void setCaseId(Long caseId) { this.caseId = caseId; }
        public Integer getRank() { return rank; }
        public void setRank(Integer rank) { this.rank = rank; }
        public Double getScore() { return score; }
        public void setScore(Double score) { this.score = score; }
        public String getRecallAtK() { return recallAtK; }
        public void setRecallAtK(String recallAtK) { this.recallAtK = recallAtK; }
        public Double getMrr() { return mrr; }
        public void setMrr(Double mrr) { this.mrr = mrr; }
        public String getNdcgAtK() { return ndcgAtK; }
        public void setNdcgAtK(String ndcgAtK) { this.ndcgAtK = ndcgAtK; }
        public String getRecalledDocIds() { return recalledDocIds; }
        public void setRecalledDocIds(String recalledDocIds) { this.recalledDocIds = recalledDocIds; }
        public String getRecalledChunkIds() { return recalledChunkIds; }
        public void setRecalledChunkIds(String recalledChunkIds) { this.recalledChunkIds = recalledChunkIds; }
        public Integer getLatencyMs() { return latencyMs; }
        public void setLatencyMs(Integer latencyMs) { this.latencyMs = latencyMs; }
        public String getErrorMessage() { return errorMessage; }
        public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
        public String getAnswerText() { return answerText; }
        public void setAnswerText(String answerText) { this.answerText = answerText; }
        public String getCitations() { return citations; }
        public void setCitations(String citations) { this.citations = citations; }
        public Integer getTokenCount() { return tokenCount; }
        public void setTokenCount(Integer tokenCount) { this.tokenCount = tokenCount; }
        public Double getCost() { return cost; }
        public void setCost(Double cost) { this.cost = cost; }
        public String getFailureType() { return failureType; }
        public void setFailureType(String failureType) { this.failureType = failureType; }
        public String getAnswerMetricsJson() { return answerMetricsJson; }
        public void setAnswerMetricsJson(String answerMetricsJson) { this.answerMetricsJson = answerMetricsJson; }
    }
}
