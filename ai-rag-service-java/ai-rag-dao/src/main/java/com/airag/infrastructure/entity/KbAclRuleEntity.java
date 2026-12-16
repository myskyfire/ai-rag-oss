package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * ACL权限规则表实体。
 *
 * <p>设计依据：{@code RAG知识库表结构详细设计.md} §8.14</p>
 *
 * @author Copilot
 * @since 2026-07-02
 */
@TableName("kb_acl_rule")
public class KbAclRuleEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 资源类型：kb/item/faq */
    private String resourceType;

    /** 资源ID */
    private Long resourceId;

    /** 资源归属团队ID（冗余，租户隔离与反向查询；写入时由 AclRuleUseCase 填充） */
    private Long teamId;

    /** 主体类型：user/role/team/group */
    private String subjectType;

    /** 主体ID */
    private Long subjectId;

    /** 权限类型：read/edit/manage */
    private String permissionType;

    /** 效果：allow/deny */
    private String effectType;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 更新时间 */
    private LocalDateTime updatedAt;

    // Getters & Setters

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getResourceType() {
        return resourceType;
    }

    public void setResourceType(String resourceType) {
        this.resourceType = resourceType;
    }

    public Long getResourceId() {
        return resourceId;
    }

    public void setResourceId(Long resourceId) {
        this.resourceId = resourceId;
    }

    public Long getTeamId() {
        return teamId;
    }

    public void setTeamId(Long teamId) {
        this.teamId = teamId;
    }

    public String getSubjectType() {
        return subjectType;
    }

    public void setSubjectType(String subjectType) {
        this.subjectType = subjectType;
    }

    public Long getSubjectId() {
        return subjectId;
    }

    public void setSubjectId(Long subjectId) {
        this.subjectId = subjectId;
    }

    public String getPermissionType() {
        return permissionType;
    }

    public void setPermissionType(String permissionType) {
        this.permissionType = permissionType;
    }

    public String getEffectType() {
        return effectType;
    }

    public void setEffectType(String effectType) {
        this.effectType = effectType;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
