package com.airag.domain.item.dto;

import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 创建知识对象命令。
 *
 * @author Copilot
 * @since 2026-06-23
 */
public class CreateKnowledgeItemCommand {

    // ---- 文件上传模式字段 ----
    private Long kbId;
    private String itemTitle;
    private String knowledgeType;
    private String sourceType;
    private String description;
    private String fileName;
    private String contentType;
    private byte[] fileBytes;
    /** 大文件流式上传：每次 get() 返回一条新流，避免整份文件进入 JVM 堆。 */
    private transient Supplier<InputStream> fileStreamSupplier;
    /** 流式上传时的文件字节数（与 fileStreamSupplier 配套）。 */
    private long fileSize;

    // ---- 文本录入/API推送模式字段 ----
    /** 文本内容（JSON/纯文本） */
    private String content;
    /** 标签列表 */
    private List<String> tags;
    /** 自定义扩展元数据 */
    private Map<String, Object> metadata;
    /** 文档密级（normal/sensitive/restricted，v2.2；null 表示用 KB 默认） */
    private String classificationLevel;
    /** P1 新增：业务扩展属性，合并写入 kb_item.ext_attrs（如 severity/module_name/affected_versions 等） */
    private Map<String, Object> extAttrs;
    /** 父目录 ID */
    private Long parentId;

    // ---- 同步幂等字段 ----
    /**
     * 外部来源唯一标识（v1.9 新增）。
     * 与 sourceType 联合用于幂等去重：同一 sourceType + sourceRef 的多次同步请求不会创建重复条目。
     * 文件上传（UPLOAD）场景自动使用 fileHash 作为 sourceRef，无需手动传入。
     */
    private String sourceRef;

    /**
     * 仅供受控编排使用：创建任务后暂缓本次同步通知，待关联状态持久化后再显式唤醒。
     * Outbox 仍会作为进程中断时的可靠兜底，不影响普通创建路径。
     */
    private boolean deferTaskNotification;

    // ---- 文档级预设模版 ----
    /** 预设模版 key（如 "technical_design"），为 null 时使用 KB 级默认配置 */
    private String presetTemplate;

    /** 用户手动覆盖参数 JSON，在模版基础上微调（最高优先级） */
    private String presetOverrides;

    /**
     * 定时生效时间（可选，新版本排期）。格式 yyyy-MM-dd'T'HH:mm:ss 或 yyyy-MM-dd HH:mm:ss。
     * null/空表示立即生效（存量行为）；未来时间表示「先入库、到点再切换生效版本」。
     * 仅当 sourceRef 命中已存在条目（即更新已有文档的新版本）时生效；新建条目忽略此字段。
     */
    private String effectiveAt;

    // ---- v1.6 知识新鲜度衰减参数 ----
    /** 衰减函数模型，默认 EXP。可选：EXP / GAUSS / LOGISTIC / LINEAR / NONE */
    private String decayModel;
    /** 半衰期天数，默认 365 */
    private Integer decayHalfLifeDays;
    /** 初始可信度 [0, 1]，默认 1.0 */
    private Double initialConfidence;
    /** 过时判定阈值 [0, 1]，默认 0.2 */
    private Double staleThreshold;

    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }

    public String getItemTitle() { return itemTitle; }
    public void setItemTitle(String itemTitle) { this.itemTitle = itemTitle; }

    public String getKnowledgeType() { return knowledgeType; }
    public void setKnowledgeType(String knowledgeType) { this.knowledgeType = knowledgeType; }

    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }

    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }

    public byte[] getFileBytes() { return fileBytes; }
    public void setFileBytes(byte[] fileBytes) { this.fileBytes = fileBytes; }

    public Supplier<InputStream> getFileStreamSupplier() { return fileStreamSupplier; }
    public void setFileStreamSupplier(Supplier<InputStream> fileStreamSupplier) {
        this.fileStreamSupplier = fileStreamSupplier;
    }

    public long getFileSize() { return fileSize; }
    public void setFileSize(long fileSize) { this.fileSize = fileSize; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public List<String> getTags() { return tags; }
    public void setTags(List<String> tags) { this.tags = tags; }

    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }

    public String getClassificationLevel() { return classificationLevel; }
    public void setClassificationLevel(String classificationLevel) { this.classificationLevel = classificationLevel; }

    public Map<String, Object> getExtAttrs() { return extAttrs; }
    public void setExtAttrs(Map<String, Object> extAttrs) { this.extAttrs = extAttrs; }

    public Long getParentId() { return parentId; }
    public void setParentId(Long parentId) { this.parentId = parentId; }

    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }

    public boolean isDeferTaskNotification() { return deferTaskNotification; }
    public void setDeferTaskNotification(boolean deferTaskNotification) {
        this.deferTaskNotification = deferTaskNotification;
    }

    public String getPresetTemplate() { return presetTemplate; }
    public void setPresetTemplate(String presetTemplate) { this.presetTemplate = presetTemplate; }

    public String getPresetOverrides() { return presetOverrides; }
    public void setPresetOverrides(String presetOverrides) { this.presetOverrides = presetOverrides; }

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
