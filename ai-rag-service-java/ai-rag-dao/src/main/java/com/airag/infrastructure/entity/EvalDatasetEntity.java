package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 评测数据集实体，对应 kb_eval_dataset 表。
 */
@TableName("kb_eval_dataset")
public class EvalDatasetEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String datasetName;
    private String description;
    private Long kbId;
    private String sourceType;
    /** 官方基准集来源文件名（sourceType=gold 时有值，如 gold-portable.json） */
    private String goldSource;
    /** 评测模式：id=物理 ID，anchor=语义锚点（gold 数据集为 anchor） */
    private String evalMode;
    /** gold 全局数据（anchors/documents/matching），评测时随 payload 传给 Python */
    private String goldConfigJson;
    private Integer caseCount;
    private String importQuery;
    private Long createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getDatasetName() { return datasetName; }
    public void setDatasetName(String datasetName) { this.datasetName = datasetName; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getGoldSource() { return goldSource; }
    public void setGoldSource(String goldSource) { this.goldSource = goldSource; }
    public String getEvalMode() { return evalMode; }
    public void setEvalMode(String evalMode) { this.evalMode = evalMode; }
    public String getGoldConfigJson() { return goldConfigJson; }
    public void setGoldConfigJson(String goldConfigJson) { this.goldConfigJson = goldConfigJson; }
    public Integer getCaseCount() { return caseCount; }
    public void setCaseCount(Integer caseCount) { this.caseCount = caseCount; }
    public String getImportQuery() { return importQuery; }
    public void setImportQuery(String importQuery) { this.importQuery = importQuery; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
