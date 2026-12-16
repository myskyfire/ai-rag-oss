package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 平台用户实体（sys_user）。
 *
 * <p>用于自助注册用户。密码以 PBKDF2 哈希存储，明文不落库。
 * 配置文件的 admin（user_id=0）不在本表中，二者并存。</p>
 */
@TableName("sys_user")
public class UserEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    /** 用户唯一编码（注册时同 user_name） */
    private String userCode;
    /** 登录名（唯一） */
    private String userName;
    /** 显示名称 */
    private String displayName;
    /** 密码哈希：pbkdf2$iterations$saltBase64$hashBase64 */
    @TableField("password_hash")
    private String passwordHash;
    private String email;
    private String mobile;
    /** 默认团队 ID（注册时自动创建的个人团队） */
    private Long teamId;
    /** active=启用，inactive=停用 */
    private String status;
    /** 平台超级管理员标记（独立于团队 RBAC，全量审计） */
    private Integer isPlatformAdmin;
    private String extAttrs;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getUserCode() { return userCode; }
    public void setUserCode(String userCode) { this.userCode = userCode; }
    public String getUserName() { return userName; }
    public void setUserName(String userName) { this.userName = userName; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getMobile() { return mobile; }
    public void setMobile(String mobile) { this.mobile = mobile; }
    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Integer getIsPlatformAdmin() { return isPlatformAdmin; }
    public void setIsPlatformAdmin(Integer isPlatformAdmin) { this.isPlatformAdmin = isPlatformAdmin; }
    public String getExtAttrs() { return extAttrs; }
    public void setExtAttrs(String extAttrs) { this.extAttrs = extAttrs; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
