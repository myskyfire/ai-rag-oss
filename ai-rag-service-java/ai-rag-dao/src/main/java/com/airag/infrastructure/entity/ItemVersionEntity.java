package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 知识对象版本记录实体，对应 kb_item_version 表。
 *
 * @author Copilot
 * @since 2026-06-24
 */
@TableName("kb_item_version")
public class ItemVersionEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long itemId;
    /** 整数版本序号，对齐 kb_item_chunk.version_no 与 item.effective_version */
    private Integer versionSeq;
    private String versionNo;
    private Long fileId;
    /** 原文内容 hash（hex），标识该版本原文 */
    private String rawHash;
    /** 运行时配置快照 SHA256，涵盖解析/切分/embedding 配置 */
    private String configFingerprint;
    /** 该版本使用的 embedding 模型 code */
    private String embeddingModel;
    private String contentSnapshot;
    private String changeDesc;
    private Long publishedBy;
    private String publishedAt;
    /**
     * 计划生效时间；null 表示立即生效（存量行为）。
     * 非空且晚于当前时间时，该版本为「排期待生效」：chunk 已入库但 is_effective=0。
     */
    private String effectiveAt;
    /**
     * 生效排期状态：active（立即/已生效）、scheduled（待到点翻转）、fired（已触发翻转）。
     * 存量数据缺省 active，由数据库列默认值保证。
     */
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
    public String getContentSnapshot() { return contentSnapshot; }
    public void setContentSnapshot(String contentSnapshot) { this.contentSnapshot = contentSnapshot; }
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
