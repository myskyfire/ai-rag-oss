package com.airag.domain.item.vo;

import java.util.List;
import java.util.Map;

/**
 * 知识对象详情视图对象。
 *
 * @author Copilot
 * @since 2026-06-23
 */
public class KnowledgeItemDetailVO {

    private Long itemId;
    private Long kbId;
    private Long fileId;
    private String itemTitle;
    private String knowledgeType;
    private String sourceType;
    /** 文档稳定身份：业务外部 ID 或服务端生成的 docKey。 */
    private String docKey;
    private String description;
    private String fileName;
    private String contentType;
    /** 对象存储 key，用于 Python 下载文件 */
    private String objectKey;
    private String itemStatus;
    private String parseStatus;
    private String vectorStatus;
    private String indexStatus;
    /** 审批发布态：draft/in_review/published/deprecated/archived，缺省 published */
    private String reviewStatus;
    /** Python ingest 完成后回写的实际分块数，用于自愈判定 */
    private Integer actualChunks;
    /** 父目录 ID */
    private Long parentId;
    /** 子节点数量（仅 folder 类型有意义） */
    private Integer childrenCount;

    /** 标签（从 ext_attrs.tags 映射，供 UI 与 API/MCP 读回） */
    private List<String> tags;

    /** 扩展元数据（从 ext_attrs.metadata 映射，供 UI 与 API/MCP 读回） */
    private Map<String, Object> metadata;

    /** 文档密级（从 ext_attrs.classificationLevel 映射，缺省 normal；v2.2） */
    private String classificationLevel;

    public Long getItemId() {
        return itemId;
    }

    public void setItemId(Long itemId) {
        this.itemId = itemId;
    }

    public Long getKbId() {
        return kbId;
    }

    public void setKbId(Long kbId) {
        this.kbId = kbId;
    }

    public Long getFileId() {
        return fileId;
    }

    public void setFileId(Long fileId) {
        this.fileId = fileId;
    }

    public String getItemTitle() {
        return itemTitle;
    }

    public void setItemTitle(String itemTitle) {
        this.itemTitle = itemTitle;
    }

    public String getKnowledgeType() {
        return knowledgeType;
    }

    public void setKnowledgeType(String knowledgeType) {
        this.knowledgeType = knowledgeType;
    }

    public String getSourceType() {
        return sourceType;
    }

    public void setSourceType(String sourceType) {
        this.sourceType = sourceType;
    }

    public String getDocKey() {
        return docKey;
    }

    public void setDocKey(String docKey) {
        this.docKey = docKey;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public String getContentType() {
        return contentType;
    }

    public void setContentType(String contentType) {
        this.contentType = contentType;
    }

    public String getObjectKey() {
        return objectKey;
    }

    public void setObjectKey(String objectKey) {
        this.objectKey = objectKey;
    }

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

    public String getIndexStatus() { return indexStatus; }
    public void setIndexStatus(String indexStatus) { this.indexStatus = indexStatus; }
    public String getReviewStatus() { return reviewStatus; }
    public void setReviewStatus(String reviewStatus) { this.reviewStatus = reviewStatus; }
    public Integer getActualChunks() { return actualChunks; }
    public void setActualChunks(Integer actualChunks) { this.actualChunks = actualChunks; }
    public Long getParentId() { return parentId; }
    public void setParentId(Long parentId) { this.parentId = parentId; }
    public Integer getChildrenCount() { return childrenCount; }
    public void setChildrenCount(Integer childrenCount) { this.childrenCount = childrenCount; }
    public List<String> getTags() { return tags; }
    public void setTags(List<String> tags) { this.tags = tags; }
    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }
    public String getClassificationLevel() { return classificationLevel; }
    public void setClassificationLevel(String classificationLevel) { this.classificationLevel = classificationLevel; }
}