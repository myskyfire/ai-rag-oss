package com.airag.controller.request;

import java.util.List;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * MCP rag.ask 工具请求参数。
 */
public class McpAskRequest {

    @NotNull
    @Size(min = 1, max = 500)
    private String query;

    /** 检索范围：指定知识库 ID 列表。 */
    private List<Long> kbIds;

    /** 队伍/租户 ID。 */
    private Long teamId;

    /** 检索召回条数，默认 8。 */
    private Integer topK;

    /** 是否返回引用来源，默认 true。 */
    private Boolean withReferences;

    public String getQuery() { return query; }
    public void setQuery(String query) { this.query = query; }

    public List<Long> getKbIds() { return kbIds; }
    public void setKbIds(List<Long> kbIds) { this.kbIds = kbIds; }

    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }

    public Integer getTopK() { return topK; }
    public void setTopK(Integer topK) { this.topK = topK; }

    public Boolean getWithReferences() { return withReferences; }
    public void setWithReferences(Boolean withReferences) { this.withReferences = withReferences; }
}
