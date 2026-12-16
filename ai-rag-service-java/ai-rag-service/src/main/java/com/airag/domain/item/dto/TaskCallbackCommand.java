package com.airag.domain.item.dto;

import java.util.LinkedHashMap;
import java.util.Map;

public class TaskCallbackCommand {

    private String callbackId;
    private String taskCode;
    private String taskStatus;
    private Map<String, Object> detail = new LinkedHashMap<String, Object>();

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
}