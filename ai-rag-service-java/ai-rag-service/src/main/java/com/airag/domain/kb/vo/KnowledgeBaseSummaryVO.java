package com.airag.domain.kb.vo;

import java.time.LocalDateTime;

public class KnowledgeBaseSummaryVO {

    private Long id;
    private String kbName;
    private String kbCode;
    private String kbType;
    private String status;
    private LocalDateTime updatedAt;
    private Long parentId;
    private Integer childrenCount;
    private Integer itemCount;
    private Integer faqCount;
    private String sensitivityLevel;

    public KnowledgeBaseSummaryVO() {
    }

    public KnowledgeBaseSummaryVO(Long id, String kbName, String kbCode, String kbType,
                                   String status, LocalDateTime updatedAt) {
        this.id = id;
        this.kbName = kbName;
        this.kbCode = kbCode;
        this.kbType = kbType;
        this.status = status;
        this.updatedAt = updatedAt;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getKbName() { return kbName; }
    public void setKbName(String kbName) { this.kbName = kbName; }
    public String getKbCode() { return kbCode; }
    public void setKbCode(String kbCode) { this.kbCode = kbCode; }
    public String getKbType() { return kbType; }
    public void setKbType(String kbType) { this.kbType = kbType; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public Long getParentId() { return parentId; }
    public void setParentId(Long parentId) { this.parentId = parentId; }
    public Integer getChildrenCount() { return childrenCount; }
    public void setChildrenCount(Integer childrenCount) { this.childrenCount = childrenCount; }
    public Integer getItemCount() { return itemCount; }
    public void setItemCount(Integer itemCount) { this.itemCount = itemCount; }
    public Integer getFaqCount() { return faqCount; }
    public void setFaqCount(Integer faqCount) { this.faqCount = faqCount; }
    public String getSensitivityLevel() { return sensitivityLevel; }
    public void setSensitivityLevel(String sensitivityLevel) { this.sensitivityLevel = sensitivityLevel; }
}
