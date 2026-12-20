package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 源系统身份到平台身份映射（P3，个人级精确映射为主）。
 *
 * <p>外部源文档的 ACL 里全是源端用户/组 ID，检索时需要映射为本平台 user_id/team_id
 * 才能判定。未映射（platform_id=NULL）一律 fail-closed。</p>
 *
 * @author Copilot
 * @since 2026-12-18
 */
@TableName("external_identity_map")
public class ExternalIdentityMapEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 连接器 type：feishu / confluence / ... */
    private String sourceType;

    /** user=用户级主映射 / group=组级补充映射 */
    private String identityType;

    /** 源系统用户或组的外部 ID */
    private String externalId;

    /** 映射到的平台 user_id 或 team_id；NULL=未映射(fail-closed) */
    private Long platformId;

    /** 源端显示名，便于管理端核对 */
    private String displayName;

    /** 是否由邮箱/手机号自动匹配（需人工复核） */
    private Boolean autoMatched;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getIdentityType() { return identityType; }
    public void setIdentityType(String identityType) { this.identityType = identityType; }
    public String getExternalId() { return externalId; }
    public void setExternalId(String externalId) { this.externalId = externalId; }
    public Long getPlatformId() { return platformId; }
    public void setPlatformId(Long platformId) { this.platformId = platformId; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public Boolean getAutoMatched() { return autoMatched; }
    public void setAutoMatched(Boolean autoMatched) { this.autoMatched = autoMatched; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
