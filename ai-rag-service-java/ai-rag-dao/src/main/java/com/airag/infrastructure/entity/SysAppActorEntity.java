package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 应用行为主体实体，对应 sys_app_actor 表。
 *
 * <p>表达一个应用下的数字员工 / 服务账号，平台权威声明 actor 类型与委托模式，
 * 调用方换取 token 时无法自报。autonomous 模式的数据权限归属 owner_user_id。</p>
 */
@TableName("sys_app_actor")
public class SysAppActorEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long appId;
    /** human / service / agent */
    private String actorType;
    /** agentId 或 systemId；human 可空 */
    private String actorId;
    private String displayName;
    /** direct / delegated / autonomous */
    private String delegationMode;
    /** autonomous 模式的数据权限归属内部用户ID（显式服务账号） */
    private Long ownerUserId;
    /** active / disabled */
    private String status;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAppId() { return appId; }
    public void setAppId(Long appId) { this.appId = appId; }
    public String getActorType() { return actorType; }
    public void setActorType(String actorType) { this.actorType = actorType; }
    public String getActorId() { return actorId; }
    public void setActorId(String actorId) { this.actorId = actorId; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getDelegationMode() { return delegationMode; }
    public void setDelegationMode(String delegationMode) { this.delegationMode = delegationMode; }
    public Long getOwnerUserId() { return ownerUserId; }
    public void setOwnerUserId(Long ownerUserId) { this.ownerUserId = ownerUserId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
