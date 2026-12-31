package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.airag.domain.enums.ChunkType;

@TableName("kb_item_chunk")
public class ItemChunkEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long itemId;
    private Long kbId;
    private Long teamId;
    private Integer chunkNo;
    private ChunkType chunkType;
    private String sectionTitle;
    private Integer sourcePage;
    /** 内嵌图片在 MinIO 的 object_key（稳定，非预签名 URL） */
    private String imageObjectKey;
    private Integer tokenCount;
    private Integer charCount;
    private String chunkText;
    private String chunkSummary;
    private String chunkId;
    private String vectorId;
    /** 所属内容版本号，与 kb_item_chunk.version_no 对应（多版本共存，用于上下文展开锁定同版本） */
    private Integer versionNo;
    /** 是否当前生效版本：1=生效，0=历史版本（与 kb_item_chunk.is_effective 对应） */
    private Integer isEffective;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }
    public Integer getChunkNo() { return chunkNo; }
    public void setChunkNo(Integer chunkNo) { this.chunkNo = chunkNo; }
    public ChunkType getChunkType() { return chunkType; }
    public void setChunkType(ChunkType chunkType) { this.chunkType = chunkType; }
    public String getSectionTitle() { return sectionTitle; }
    public void setSectionTitle(String sectionTitle) { this.sectionTitle = sectionTitle; }
    public Integer getSourcePage() { return sourcePage; }
    public void setSourcePage(Integer sourcePage) { this.sourcePage = sourcePage; }
    public String getImageObjectKey() { return imageObjectKey; }
    public void setImageObjectKey(String imageObjectKey) { this.imageObjectKey = imageObjectKey; }
    public Integer getTokenCount() { return tokenCount; }
    public void setTokenCount(Integer tokenCount) { this.tokenCount = tokenCount; }
    public Integer getCharCount() { return charCount; }
    public void setCharCount(Integer charCount) { this.charCount = charCount; }
    public String getChunkText() { return chunkText; }
    public void setChunkText(String chunkText) { this.chunkText = chunkText; }
    public String getChunkSummary() { return chunkSummary; }
    public void setChunkSummary(String chunkSummary) { this.chunkSummary = chunkSummary; }
    public String getChunkId() { return chunkId; }
    public void setChunkId(String chunkId) { this.chunkId = chunkId; }
    public String getVectorId() { return vectorId; }
    public void setVectorId(String vectorId) { this.vectorId = vectorId; }
    public Integer getVersionNo() { return versionNo; }
    public void setVersionNo(Integer versionNo) { this.versionNo = versionNo; }
    public Integer getIsEffective() { return isEffective; }
    public void setIsEffective(Integer isEffective) { this.isEffective = isEffective; }
}
