package com.airag.domain.item.vo;

/**
 * 知识对象版本摘要 VO。
 *
 * @author Copilot
 * @since 2026-06-24
 */
public class ItemVersionVO {

    private Long id;
    private Long itemId;
    /** 整数版本序号，对齐 chunk.version_no / item.effective_version */
    private Integer versionSeq;
    private String versionNo;
    private Long fileId;
    /** 原文内容 hash（hex） */
    private String rawHash;
    /** 运行时配置指纹（SHA256） */
    private String configFingerprint;
    /** embedding 模型 code */
    private String embeddingModel;
    private String changeDesc;
    private Long publishedBy;
    private String publishedAt;
    /** 计划生效时间；null 表示立即生效 */
    private String effectiveAt;
    /** 生效排期状态：active / scheduled / fired */
    private String effectiveState;
    private String createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }
    public Integer getVersionSeq() { return versionSeq; }
    public void setVersionSeq(Integer versionSeq) { this.versionSeq = versionSeq; }
    public String getVersionNo() { return versionNo; }
    public void setVersionNo(String versionNo) { this.versionNo = versionNo; }
    public Long getFileId() { return fileId; }
    public void setFileId(Long fileId) { this.fileId = fileId; }
    public String getRawHash() { return rawHash; }
    public void setRawHash(String rawHash) { this.rawHash = rawHash; }
    public String getConfigFingerprint() { return configFingerprint; }
    public void setConfigFingerprint(String configFingerprint) { this.configFingerprint = configFingerprint; }
    public String getEmbeddingModel() { return embeddingModel; }
    public void setEmbeddingModel(String embeddingModel) { this.embeddingModel = embeddingModel; }
    public String getChangeDesc() { return changeDesc; }
    public void setChangeDesc(String changeDesc) { this.changeDesc = changeDesc; }
    public Long getPublishedBy() { return publishedBy; }
    public void setPublishedBy(Long publishedBy) { this.publishedBy = publishedBy; }
    public String getPublishedAt() { return publishedAt; }
    public void setPublishedAt(String publishedAt) { this.publishedAt = publishedAt; }
    public String getEffectiveAt() { return effectiveAt; }
    public void setEffectiveAt(String effectiveAt) { this.effectiveAt = effectiveAt; }
    public String getEffectiveState() { return effectiveState; }
    public void setEffectiveState(String effectiveState) { this.effectiveState = effectiveState; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
}
