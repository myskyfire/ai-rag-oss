package com.airag.controller.request;

import java.util.List;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * MCP rag.search 工具请求参数。
 */
public class McpSearchRequest {

    @NotNull
    @Size(min = 1, max = 500)
    private String query;

    /** 检索范围：指定知识库 ID 列表，为空时检索全部可见知识库。 */
    private List<Long> kbIds;

    /** 队伍/租户 ID，用于权限过滤。 */
    private Long teamId;

    /** 返回条数，默认 10。 */
    private Integer topK;

    /**
     * 检索模式：vector / keyword / title_tag / hybrid（默认）。
     */
    private String searchMode;

    public String getQuery() { return query; }
    public void setQuery(String query) { this.query = query; }

    public List<Long> getKbIds() { return kbIds; }
    public void setKbIds(List<Long> kbIds) { this.kbIds = kbIds; }

    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }

    public Integer getTopK() { return topK; }
    public void setTopK(Integer topK) { this.topK = topK; }

    public String getSearchMode() { return searchMode; }
    public void setSearchMode(String searchMode) { this.searchMode = searchMode; }
}
