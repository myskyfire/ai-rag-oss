package com.airag.common.audit;

import java.time.LocalDateTime;

/**
 * 审计日志"给人看"的展示视图（只读，不落库）。
 *
 * <p>与 {@code AuditLogEntity} 的机器字段分离：Entity 保存原始低敏事实（动作码、
 * 资源码、actor ID 等），本 VO 在查询出时富化出可直接展示的中文语义，供前端
 * 主表渲染；原始机器字段仍保留在 VO 中，供"详情"抽屉和导出使用。</p>
 */
public class AuditLogVO {

    private Long id;
    private String traceId;
    private LocalDateTime createdAt;

    // ── 人话字段（富化后）──
    /** 操作者显示名：内置超管=系统管理员，数据库用户=显示名/用户名，跨系统=应用标识 */
    private String actorDisplay;
    /** 动作中文短语，如"创建试用模型" */
    private String actionLabel;
    /** 资源中文名，如"试用模型" */
    private String resourceLabel;
    /** 结果中文，如"成功/失败/被拒绝" */
    private String outcomeLabel;
    /** 一句话摘要，如"系统管理员 于 00:06 创建试用模型"(详情抽屉标题) */
    private String summary;

    // ── 原始机器字段（详情抽屉 / 导出用）──
    private Long actorUserId;
    private String actorRole;
    private Long teamId;
    private String systemId;
    private String externalUserId;
    private Long onBehalfOf;
    private String action;
    private String resourceType;
    private String resourceId;
    private Long targetKbId;
    private String method;
    private String path;
    private String routeTemplate;
    private Integer statusCode;
    private Boolean success;
    private String outcome;
    private String ip;
    private Integer latencyMs;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public String getActorDisplay() { return actorDisplay; }
    public void setActorDisplay(String actorDisplay) { this.actorDisplay = actorDisplay; }
    public String getActionLabel() { return actionLabel; }
    public void setActionLabel(String actionLabel) { this.actionLabel = actionLabel; }
    public String getResourceLabel() { return resourceLabel; }
    public void setResourceLabel(String resourceLabel) { this.resourceLabel = resourceLabel; }
    public String getOutcomeLabel() { return outcomeLabel; }
    public void setOutcomeLabel(String outcomeLabel) { this.outcomeLabel = outcomeLabel; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public Long getActorUserId() { return actorUserId; }
    public void setActorUserId(Long actorUserId) { this.actorUserId = actorUserId; }
    public String getActorRole() { return actorRole; }
    public void setActorRole(String actorRole) { this.actorRole = actorRole; }
    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }
    public String getSystemId() { return systemId; }
    public void setSystemId(String systemId) { this.systemId = systemId; }
    public String getExternalUserId() { return externalUserId; }
    public void setExternalUserId(String externalUserId) { this.externalUserId = externalUserId; }
    public Long getOnBehalfOf() { return onBehalfOf; }
    public void setOnBehalfOf(Long onBehalfOf) { this.onBehalfOf = onBehalfOf; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getResourceType() { return resourceType; }
    public void setResourceType(String resourceType) { this.resourceType = resourceType; }
    public String getResourceId() { return resourceId; }
    public void setResourceId(String resourceId) { this.resourceId = resourceId; }
    public Long getTargetKbId() { return targetKbId; }
    public void setTargetKbId(Long targetKbId) { this.targetKbId = targetKbId; }
    public String getMethod() { return method; }
    public void setMethod(String method) { this.method = method; }
    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    public String getRouteTemplate() { return routeTemplate; }
    public void setRouteTemplate(String routeTemplate) { this.routeTemplate = routeTemplate; }
    public Integer getStatusCode() { return statusCode; }
    public void setStatusCode(Integer statusCode) { this.statusCode = statusCode; }
    public Boolean getSuccess() { return success; }
    public void setSuccess(Boolean success) { this.success = success; }
    public String getOutcome() { return outcome; }
    public void setOutcome(String outcome) { this.outcome = outcome; }
    public String getIp() { return ip; }
    public void setIp(String ip) { this.ip = ip; }
    public Integer getLatencyMs() { return latencyMs; }
    public void setLatencyMs(Integer latencyMs) { this.latencyMs = latencyMs; }
}
