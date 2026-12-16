package com.airag.controller.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * 单个公开 URL 导入请求。服务端仅接收 URL 与受控元数据，不接收浏览器抓取的正文。
 */
public class ImportUrlKnowledgeItemRequest {

    @NotNull(message = "kbId不能为空")
    private Long kbId;

    @NotBlank(message = "url不能为空")
    private String url;

    private String itemTitle;
    private String description;
    private String knowledgeType = "document";
    private Long parentId;

    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public String getItemTitle() { return itemTitle; }
    public void setItemTitle(String itemTitle) { this.itemTitle = itemTitle; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getKnowledgeType() { return knowledgeType; }
    public void setKnowledgeType(String knowledgeType) { this.knowledgeType = knowledgeType; }
    public Long getParentId() { return parentId; }
    public void setParentId(Long parentId) { this.parentId = parentId; }
}
