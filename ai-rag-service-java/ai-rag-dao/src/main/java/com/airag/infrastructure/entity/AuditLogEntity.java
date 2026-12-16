package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 操作审计日志实体，对应 kb_audit_log 表。
 *
 * <p>只记录 ID/计数/路径/状态等低敏字段，绝不落正文、凭据、Authorization 头或异常栈。</p>
 */
@TableName("kb_audit_log")
public class AuditLogEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String traceId;
    private Long actorUserId;
    private String actorRole;
    private Long teamId;
    /** 跨系统代人调用：调用方应用标识（systemId），内部用户操作为 null */
    private String systemId;
    /** 跨系统代人调用：应用侧用户标识（externalUserId），内部用户操作为 null */
    private String externalUserId;
    /** 跨系统代人调用：被代的内部用户 ID（onBehalfOf），与 actorUserId 对应但语义独立 */
    private Long onBehalfOf;
    private String action;
    private String resourceType;
    private String resourceId;
    private Long targetKbId;
    private String method;
    private String path;
    /** 归一化路由模板（如 /rag/kbs/{kbId}）。仅 denied 记录填写，只落模板不落原始 URL */
    private String routeTemplate;
    private Integer statusCode;
    private Boolean success;
    /** 审计结果六态：success/accepted/denied/failed/partial/canceled；旧 success 由本字段派生 */
    private String outcome;
    private String ip;
    private Integer latencyMs;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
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
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
