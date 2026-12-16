package com.airag.domain.item.vo;

/**
 * 分块修订快照 VO。
 */
public class ChunkRevisionVO {

    private Long id;
    private Long chunkId;
    private Long itemId;
    private Long kbId;
    private Integer chunkNo;
    private String chunkText;
    private Long revisedBy;
    private String createdAt;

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
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
}
