package com.airag.controller.request;

import java.util.List;

/**
 * 批量重解析知识库请求体。
 */
public class ReparseKnowledgeItemsRequest {

    private Long kbId;
    private List<Long> itemIds;

    public Long getKbId() {
        return kbId;
    }

    public void setKbId(Long kbId) {
        this.kbId = kbId;
    }

    public List<Long> getItemIds() {
        return itemIds;
    }

    public void setItemIds(List<Long> itemIds) {
        this.itemIds = itemIds;
    }
}
