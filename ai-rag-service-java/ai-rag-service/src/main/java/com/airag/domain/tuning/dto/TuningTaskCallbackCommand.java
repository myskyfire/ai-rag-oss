package com.airag.domain.tuning.dto;

import java.util.List;
import java.util.Map;

/**
 * Python 微调回调命令（/internal/rag/tuning/callback）。
 */
public class TuningTaskCallbackCommand {

    private String callbackId;
    private String taskCode;
    /** completed / failed */
    private String taskStatus;
    private Integer completedTrials;
    private Map<String, Object> bestParams;
    private Double bestScore;
    private Map<String, Object> bestMetrics;
    private List<Map<String, Object>> trialResults;
    private String errorMessage;

    public String getCallbackId() { return callbackId; }
    public void setCallbackId(String callbackId) { this.callbackId = callbackId; }
    public String getTaskCode() { return taskCode; }
    public void setTaskCode(String taskCode) { this.taskCode = taskCode; }
    public String getTaskStatus() { return taskStatus; }
    public void setTaskStatus(String taskStatus) { this.taskStatus = taskStatus; }
    public Integer getCompletedTrials() { return completedTrials; }
    public void setCompletedTrials(Integer completedTrials) { this.completedTrials = completedTrials; }
    public Map<String, Object> getBestParams() { return bestParams; }
    public void setBestParams(Map<String, Object> bestParams) { this.bestParams = bestParams; }
    public Double getBestScore() { return bestScore; }
    public void setBestScore(Double bestScore) { this.bestScore = bestScore; }
    public Map<String, Object> getBestMetrics() { return bestMetrics; }
    public void setBestMetrics(Map<String, Object> bestMetrics) { this.bestMetrics = bestMetrics; }
    public List<Map<String, Object>> getTrialResults() { return trialResults; }
    public void setTrialResults(List<Map<String, Object>> trialResults) { this.trialResults = trialResults; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
}
