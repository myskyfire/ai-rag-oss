package com.airag.controller.request;

import java.util.LinkedHashMap;
import java.util.Map;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class TaskCallbackRequest {

    @NotNull
    @Size(min = 16, max = 128)
    private String callbackId;

    @NotNull
    @Size(min = 1, max = 128)
    private String taskCode;

    @NotNull
    @Size(min = 1, max = 32)
    private String taskStatus;

    private Map<String, Object> detail = new LinkedHashMap<String, Object>();

    private String traceId;

    public String getCallbackId() {
        return callbackId;
    }

    public void setCallbackId(String callbackId) {
        this.callbackId = callbackId;
    }

    public String getTaskCode() {
        return taskCode;
    }

    public void setTaskCode(String taskCode) {
        this.taskCode = taskCode;
    }

    public String getTaskStatus() {
        return taskStatus;
    }

    public void setTaskStatus(String taskStatus) {
        this.taskStatus = taskStatus;
    }

    public Map<String, Object> getDetail() {
        return detail;
    }

    public void setDetail(Map<String, Object> detail) {
        this.detail = detail;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }
}