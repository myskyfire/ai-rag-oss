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

    /** Q2：批级幂等键。同一数据源携带相同 key 重复推送时直接返回首次受理结果。 */
    @Size(max = 128, message = "idempotencyKey must not exceed 128 characters")
    private String idempotencyKey;

    public List<ApiPushItemCommand> getItems() { return items; }
    public void setItems(List<ApiPushItemCommand> items) { this.items = items; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
}
