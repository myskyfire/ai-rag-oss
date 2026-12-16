package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 分块修订快照实体，对应 kb_item_chunk_revision 表。
 * 用于切片编辑后的一键回滚：每次编辑前保存上一版 chunkText。
 */
@TableName("kb_item_chunk_revision")
public class ChunkRevisionEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long chunkId;
    private Long itemId;
    private Long kbId;
    private Integer chunkNo;
    private String chunkText;
    private Long revisedBy;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getChunkId() { return chunkId; }
    public void setChunkId(Long chunkId) { this.chunkId = chunkId; }
    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public Integer getChunkNo() { return chunkNo; }
    public void setChunkNo(Integer chunkNo) { this.chunkNo = chunkNo; }
    public String getChunkText() { return chunkText; }
    public void setChunkText(String chunkText) { this.chunkText = chunkText; }
    public Long getRevisedBy() { return revisedBy; }
    public void setRevisedBy(Long revisedBy) { this.revisedBy = revisedBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
