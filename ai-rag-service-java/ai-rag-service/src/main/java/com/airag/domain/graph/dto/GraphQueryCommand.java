package com.airag.domain.graph.dto;

import java.util.List;

/**
 * 通用图谱分析用例命令。Controller 映射公开 DTO 后传入；下游只使用归一化后的白名单字段。
 */
public class GraphQueryCommand {

    private String query;
    private Long kbId;
    private String sourceKind;
    private String sourceNamespace;
    private String scope;
    private String analysisGoal;
    private String audienceRole;
    private String mode;
    private Boolean needAnswer;
    private Boolean needEvidence;
    private Integer maxHops;
    private Integer nodeLimit;
    private Integer edgeLimit;
    private Integer pathLimit;
    private Integer evidenceLimit;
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
