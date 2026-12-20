package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 外部身份映射实体，对应 sys_app_identity 表。
 *
 * <p>外部用户 ID → 平台内部用户 ID（权威声明，调用方不可自报）+ 权限范围 + 可用的 actor。
 * 替代 CrossSystemProperties.SystemConfig.externalIdentities[n] 静态配置。</p>
 */
@TableName("sys_app_identity")
public class SysAppIdentityEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long appId;
    private String externalUserId;
    /** 平台侧权威声明的内部用户ID（调用方不可自报） */
    private Long internalUserId;
    /** 默认 actor 类型（human/service/agent），空=human */
    private String actorType;
    /** 默认 actor 标识 */
    private String actorId;
    /** 默认委托模式（direct/delegated/autonomous） */
    private String delegationMode;
    /** 授权范围，逗号分隔（如 kb:1,kb:2） */
    private String scopes;
    /** 该用户可使用的 sys_app_actor.id 列表，null=不限制 */
    private String allowedActorIds;
    /** active / disabled */
    private String status;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAppId() { return appId; }
    public void setAppId(Long appId) { this.appId = appId; }
    public String getExternalUserId() { return externalUserId; }
    public void setExternalUserId(String externalUserId) { this.externalUserId = externalUserId; }
    public Long getInternalUserId() { return internalUserId; }
    public void setInternalUserId(Long internalUserId) { this.internalUserId = internalUserId; }
    public String getActorType() { return actorType; }
    public void setActorType(String actorType) { this.actorType = actorType; }
    public String getActorId() { return actorId; }
    public void setActorId(String actorId) { this.actorId = actorId; }
    public String getDelegationMode() { return delegationMode; }
    public void setDelegationMode(String delegationMode) { this.delegationMode = delegationMode; }
    public String getScopes() { return scopes; }
    public void setScopes(String scopes) { this.scopes = scopes; }
    public String getAllowedActorIds() { return allowedActorIds; }
    public void setAllowedActorIds(String allowedActorIds) { this.allowedActorIds = allowedActorIds; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
