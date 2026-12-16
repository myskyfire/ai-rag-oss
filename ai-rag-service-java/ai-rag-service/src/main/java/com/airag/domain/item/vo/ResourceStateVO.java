package com.airag.domain.item.vo;

/**
 * 资源状态快照。
 *
 * @author Copilot
 * @since 2026-06-23
 */
public class ResourceStateVO {

    private String itemStatus;
    private String parseStatus;
    private String vectorStatus;
    private String indexStatus;
    private String latestVersion;
    private String effectiveVersion;

    public String getItemStatus() {
        return itemStatus;
    }

    public void setItemStatus(String itemStatus) {
        this.itemStatus = itemStatus;
    }

    public String getParseStatus() {
        return parseStatus;
    }

    public void setParseStatus(String parseStatus) {
        this.parseStatus = parseStatus;
    }

    public String getVectorStatus() {
        return vectorStatus;
    }

    public void setVectorStatus(String vectorStatus) {
        this.vectorStatus = vectorStatus;
    }

    public String getIndexStatus() {
        return indexStatus;
    }

    public void setIndexStatus(String indexStatus) {
        this.indexStatus = indexStatus;
    }

    public String getLatestVersion() {
        return latestVersion;
    }

    public void setLatestVersion(String latestVersion) {
        this.latestVersion = latestVersion;
    }

    public String getEffectiveVersion() {
        return effectiveVersion;
    }

    public void setEffectiveVersion(String effectiveVersion) {
        this.effectiveVersion = effectiveVersion;
    }
}