package com.airag.domain.datasource.dto;

import java.util.List;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/**
 * 外部系统推送请求体（单次最多 {@value #MAX_ITEMS_PER_BATCH} 条）。
 */
public class ApiPushCommand {

    public static final int MAX_ITEMS_PER_BATCH = 50;

    @Valid
    @NotEmpty(message = "items must not be empty")
    @Size(max = MAX_ITEMS_PER_BATCH, message = "items must not exceed 50 per batch")
    private List<ApiPushItemCommand> items;

    public List<ApiPushItemCommand> getItems() { return items; }
    public void setItems(List<ApiPushItemCommand> items) { this.items = items; }
}
