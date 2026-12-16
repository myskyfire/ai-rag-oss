package com.airag.controller.request;

import jakarta.validation.constraints.NotNull;

/**
 * MCP rag.get_item 工具请求参数。
 */
public class McpGetItemRequest {

    @NotNull(message = "itemId must not be null")
    private Long itemId;

    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }
}
