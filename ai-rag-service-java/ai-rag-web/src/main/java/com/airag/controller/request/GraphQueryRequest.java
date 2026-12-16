package com.airag.controller.request;

import java.util.List;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 通用图谱分析查询的公开请求。仅接受控制面定义的受限字段，不能承载 Cypher 或图数据库内部标识。
 */
public class GraphQueryRequest {

    @NotNull(message = "query must not be null")
    @Size(min = 1, max = 500, message = "query length must be between 1 and 500")
    private String query;

    @NotNull(message = "kbId must not be null")
    private Long kbId;

    @Size(max = 16, message = "sourceKind length must not exceed 16")
    private String sourceKind;

    @Size(min = 1, max = 64, message = "sourceNamespace length must be between 1 and 64")
    private String sourceNamespace;

    /**
     * 兼容旧客户端的范围别名：related_history 等价于 analysisGoal=related_history；
     * knowledge_base 使用 analysisGoal 的默认语义。
     */
    @Size(max = 32, message = "scope length must not exceed 32")
    private String scope;

    @Size(max = 32, message = "analysisGoal length must not exceed 32")
    private String analysisGoal;

    @Size(max = 32, message = "audienceRole length must not exceed 32")
    private String audienceRole;

    @Size(max = 32, message = "mode length must not exceed 32")
    private String mode;

    private Boolean needAnswer;
    private Boolean needEvidence;

    @Min(value = 1, message = "maxHops must be at least 1")
    @Max(value = 3, message = "maxHops must not exceed 3")
    private Integer maxHops;

    @Min(value = 1, message = "nodeLimit must be at least 1")
    @Max(value = 200, message = "nodeLimit must not exceed 200")
    private Integer nodeLimit;

    @Min(value = 1, message = "edgeLimit must be at least 1")
    @Max(value = 400, message = "edgeLimit must not exceed 400")
    private Integer edgeLimit;

    @Min(value = 1, message = "pathLimit must be at least 1")
    @Max(value = 100, message = "pathLimit must not exceed 100")
    private Integer pathLimit;

    @Min(value = 1, message = "evidenceLimit must be at least 1")
    @Max(value = 50, message = "evidenceLimit must not exceed 50")
    private Integer evidenceLimit;

    @Size(max = 100, message = "allowedRelations count must not exceed 100")
    private List<String> allowedRelations;

    public String getQuery() { return query; }
    public void setQuery(String query) { this.query = query; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getSourceKind() { return sourceKind; }
    public void setSourceKind(String sourceKind) { this.sourceKind = sourceKind; }
    public String getSourceNamespace() { return sourceNamespace; }
    public void setSourceNamespace(String sourceNamespace) { this.sourceNamespace = sourceNamespace; }
    public String getScope() { return scope; }
    public void setScope(String scope) { this.scope = scope; }
    public String getAnalysisGoal() { return analysisGoal; }
    public void setAnalysisGoal(String analysisGoal) { this.analysisGoal = analysisGoal; }
    public String getAudienceRole() { return audienceRole; }
    public void setAudienceRole(String audienceRole) { this.audienceRole = audienceRole; }
    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }
    public Boolean getNeedAnswer() { return needAnswer; }
    public void setNeedAnswer(Boolean needAnswer) { this.needAnswer = needAnswer; }
    public Boolean getNeedEvidence() { return needEvidence; }
    public void setNeedEvidence(Boolean needEvidence) { this.needEvidence = needEvidence; }
    public Integer getMaxHops() { return maxHops; }
    public void setMaxHops(Integer maxHops) { this.maxHops = maxHops; }
    public Integer getNodeLimit() { return nodeLimit; }
    public void setNodeLimit(Integer nodeLimit) { this.nodeLimit = nodeLimit; }
    public Integer getEdgeLimit() { return edgeLimit; }
    public void setEdgeLimit(Integer edgeLimit) { this.edgeLimit = edgeLimit; }
    public Integer getPathLimit() { return pathLimit; }
    public void setPathLimit(Integer pathLimit) { this.pathLimit = pathLimit; }
    public Integer getEvidenceLimit() { return evidenceLimit; }
    public void setEvidenceLimit(Integer evidenceLimit) { this.evidenceLimit = evidenceLimit; }
    public List<String> getAllowedRelations() { return allowedRelations; }
    public void setAllowedRelations(List<String> allowedRelations) { this.allowedRelations = allowedRelations; }
}
