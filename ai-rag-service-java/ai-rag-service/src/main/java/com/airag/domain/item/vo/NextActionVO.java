package com.airag.domain.item.vo;

/**
 * 后续建议动作。
 *
 * @author Copilot
 * @since 2026-06-23
 */
public class NextActionVO {

    private String action;
    private String taskQueryUrl;
    private String resourceQueryUrl;
    private Integer suggestPollIntervalMs;

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public String getTaskQueryUrl() {
        return taskQueryUrl;
    }

    public void setTaskQueryUrl(String taskQueryUrl) {
        this.taskQueryUrl = taskQueryUrl;
    }

    public String getResourceQueryUrl() {
        return resourceQueryUrl;
    }

    public void setResourceQueryUrl(String resourceQueryUrl) {
        this.resourceQueryUrl = resourceQueryUrl;
    }

    public Integer getSuggestPollIntervalMs() {
        return suggestPollIntervalMs;
    }

    public void setSuggestPollIntervalMs(Integer suggestPollIntervalMs) {
        this.suggestPollIntervalMs = suggestPollIntervalMs;
    }
}