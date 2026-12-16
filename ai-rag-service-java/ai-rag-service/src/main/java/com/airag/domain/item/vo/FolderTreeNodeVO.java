package com.airag.domain.item.vo;

/**
 * 文件夹/目录节点视图对象。
 */
public class FolderTreeNodeVO {

    private Long id;
    private String title;
    private Long parentId;
    private Long kbId;
    private String knowledgeType;
    private String status;
    private Boolean isFolder;
    private Integer childCount;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public Long getParentId() { return parentId; }
    public void setParentId(Long parentId) { this.parentId = parentId; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getKnowledgeType() { return knowledgeType; }
    public void setKnowledgeType(String knowledgeType) { this.knowledgeType = knowledgeType; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Boolean getIsFolder() { return isFolder; }
    public void setIsFolder(Boolean isFolder) { this.isFolder = isFolder; }
    public Integer getChildCount() { return childCount; }
    public void setChildCount(Integer childCount) { this.childCount = childCount; }
}
