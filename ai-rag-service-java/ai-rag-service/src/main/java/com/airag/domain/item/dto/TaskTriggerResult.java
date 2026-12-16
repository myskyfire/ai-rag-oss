package com.airag.domain.item.dto;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class TaskTriggerResult {

    private String mode;
    private Integer triggeredCount;
    private List<Map<String, Object>> results = new ArrayList<Map<String, Object>>();

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public Integer getTriggeredCount() {
        return triggeredCount;
    }

    public void setTriggeredCount(Integer triggeredCount) {
        this.triggeredCount = triggeredCount;
    }

    public List<Map<String, Object>> getResults() {
        return results;
    }

    public void setResults(List<Map<String, Object>> results) {
        this.results = results;
    }
}