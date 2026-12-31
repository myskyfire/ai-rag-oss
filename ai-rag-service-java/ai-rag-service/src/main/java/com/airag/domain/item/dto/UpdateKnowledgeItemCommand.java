package com.airag.domain.item.dto;

import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 更新知识对象命令。
 *
 * @author Copilot
 * @since 2026-06-23
 */
public class UpdateKnowledgeItemCommand {

    /** 知识对象标题 */
    private String itemTitle;
    /** 知识摘要描述 */
    private String description;
    /** 可见性范围 */
    private String visibilityScope;

    // ---- 文本内容更新字段 ----
    /** 文本内容 */
    private String content;
    /** 内容格式 */
    private String contentType;
    /** 标签列表（传 null 表示不更新，传空数组表示清空） */
    private List<String> tags;
    /** 自定义扩展元数据 */
    private Map<String, Object> metadata;
    /** 文档密级（normal/sensitive/restricted，v2.2；null 表示不更新） */
    private String classificationLevel;
    /** 父目录 ID */
    private Long parentId;

    // ---- 文件替换字段 ----
    private String fileName;
    private byte[] fileBytes;
    /** 大文件流式上传：每次 get() 返回一条新流。 */
    private transient Supplier<InputStream> fileStreamSupplier;
    /** 流式上传时的文件字节数。 */
    private long fileSize;

    /**
     * 定时生效时间（可选，新版本排期）。格式 yyyy-MM-dd'T'HH:mm:ss 或 yyyy-MM-dd HH:mm:ss。
     * null/空表示立即生效（存量行为）；未来时间表示「先入库、到点再切换生效版本」。
     * 服务端会校验必须晚于当前时间，且仅管理员/作者可预览未生效版本。
     */
    private String effectiveAt;

    // ---- v1.6 知识新鲜度衰减参数 ----
    /** 衰减函数模型。可选：EXP / GAUSS / LOGISTIC / LINEAR / NONE */
    private String decayModel;
    /** 半衰期天数 */
    private Integer decayHalfLifeDays;
    /** 初始可信度 [0, 1] */
    private Double initialConfidence;
    /** 过时判定阈值 [0, 1] */
    private Double staleThreshold;

    public String getItemTitle() { return itemTitle; }
    public void setItemTitle(String itemTitle) { this.itemTitle = itemTitle; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getVisibilityScope() { return visibilityScope; }
    public void setVisibilityScope(String visibilityScope) { this.visibilityScope = visibilityScope; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }

    public List<String> getTags() { return tags; }
    public void setTags(List<String> tags) { this.tags = tags; }

    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }

    public String getClassificationLevel() { return classificationLevel; }
    public void setClassificationLevel(String classificationLevel) { this.classificationLevel = classificationLevel; }

    public Long getParentId() { return parentId; }
    public void setParentId(Long parentId) { this.parentId = parentId; }

    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }

    public byte[] getFileBytes() { return fileBytes; }
    public void setFileBytes(byte[] fileBytes) { this.fileBytes = fileBytes; }

    public Supplier<InputStream> getFileStreamSupplier() { return fileStreamSupplier; }
    public void setFileStreamSupplier(Supplier<InputStream> fileStreamSupplier) {
        this.fileStreamSupplier = fileStreamSupplier;
    }

    public long getFileSize() { return fileSize; }
    public void setFileSize(long fileSize) { this.fileSize = fileSize; }

    public String getEffectiveAt() { return effectiveAt; }
    public void setEffectiveAt(String effectiveAt) { this.effectiveAt = effectiveAt; }

    public String getDecayModel() { return decayModel; }
    public void setDecayModel(String decayModel) { this.decayModel = decayModel; }

    public Integer getDecayHalfLifeDays() { return decayHalfLifeDays; }
    public void setDecayHalfLifeDays(Integer decayHalfLifeDays) { this.decayHalfLifeDays = decayHalfLifeDays; }

    public Double getInitialConfidence() { return initialConfidence; }
    public void setInitialConfidence(Double initialConfidence) { this.initialConfidence = initialConfidence; }

    public Double getStaleThreshold() { return staleThreshold; }
    public void setStaleThreshold(Double staleThreshold) { this.staleThreshold = staleThreshold; }
}
