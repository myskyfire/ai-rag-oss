package com.airag.controller.request;

import com.airag.domain.eval.dto.EvalTaskCallbackCommand;
import java.util.List;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Internal HTTP input for an evaluation worker callback. */
public class EvalTaskCallbackRequest {

    @NotNull
    @Size(min = 16, max = 128)
    private String callbackId;

    @NotNull
    @Size(min = 1, max = 128)
    private String taskCode;

    @NotNull
    @Size(min = 1, max = 32)
    private String taskStatus;

    private Integer totalCases;
    private Integer completedCases;
    private String metricSummary;
    private String errorMessage;
    private List<EvalTaskCallbackCommand.EvalCaseResultDto> caseResults;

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
    public List<EvalTaskCallbackCommand.EvalCaseResultDto> getCaseResults() { return caseResults; }
    public void setCaseResults(List<EvalTaskCallbackCommand.EvalCaseResultDto> caseResults) { this.caseResults = caseResults; }

    public EvalTaskCallbackCommand toCommand() {
        EvalTaskCallbackCommand command = new EvalTaskCallbackCommand();
        command.setCallbackId(callbackId);
        command.setTaskCode(taskCode);
        command.setTaskStatus(taskStatus);
        command.setTotalCases(totalCases);
        command.setCompletedCases(completedCases);
        command.setMetricSummary(metricSummary);
        command.setErrorMessage(errorMessage);
        command.setCaseResults(caseResults);
        return command;
    }
}
