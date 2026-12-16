package com.airag.controller.request;

import java.util.LinkedHashMap;
import java.util.Map;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Python Worker 上报的任务阶段事件请求体。
 */
public class TaskStageReportRequest {

    @NotNull
    @Size(min = 16, max = 128)
    private String callbackId;

    @NotNull
    @Size(min = 1, max = 128)
    private String taskCode;

    @NotNull
    @Size(min = 1, max = 32)
    private String stage;

    /** running / success / failed / skipped */
    @NotNull
    @Size(min = 1, max = 16)
    private String stageStatus;

    @Min(0)
    @Max(100)
    private Integer progress = 0;

    private Map<String, Object> metrics = new LinkedHashMap<String, Object>();

    @Size(max = 64)
    private String errorCode;

    @Size(max = 512)
    private String errorMessage;

    private String traceId;

    public String getCallbackId() { return callbackId; }
    public void setCallbackId(String callbackId) { this.callbackId = callbackId; }
    public String getTaskCode() { return taskCode; }
    public void setTaskCode(String taskCode) { this.taskCode = taskCode; }
    public String getStage() { return stage; }
    public void setStage(String stage) { this.stage = stage; }
    public String getStageStatus() { return stageStatus; }
    public void setStageStatus(String stageStatus) { this.stageStatus = stageStatus; }
    public Integer getProgress() { return progress; }
    public void setProgress(Integer progress) { this.progress = progress; }
    public Map<String, Object> getMetrics() { return metrics; }
    public void setMetrics(Map<String, Object> metrics) { this.metrics = metrics; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
}
