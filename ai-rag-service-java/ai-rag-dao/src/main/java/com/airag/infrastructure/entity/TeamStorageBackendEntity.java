package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 团队级 S3 存储后端配置实体，对应 sys_team_storage_backend 表。
 *
 * <p>每团队一行；AK/SK 以 AES-GCM 密文落库。团队未配置或配置停用（enabled=0）时，
 * 存储路由回落到 application.properties 里的全局默认后端。</p>
 *
 * @author WorkBuddy
 * @since 2026-12-19
 */
@TableName("sys_team_storage_backend")
public class TeamStorageBackendEntity {

    @TableId(value = "team_id")
    private Long teamId;
    private String endpoint;
    private String accessKey;
    private String secretKey;
    private String bucket;
    private String pathPrefix;
    private String region;
    private Integer enabled;
    private Long updatedBy;
    private LocalDateTime updatedAt;

    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }
    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
    public String getAccessKey() { return accessKey; }
    public void setAccessKey(String accessKey) { this.accessKey = accessKey; }
    public String getSecretKey() { return secretKey; }
    public void setSecretKey(String secretKey) { this.secretKey = secretKey; }
    public String getBucket() { return bucket; }
    public void setBucket(String bucket) { this.bucket = bucket; }
    public String getPathPrefix() { return pathPrefix; }
    public void setPathPrefix(String pathPrefix) { this.pathPrefix = pathPrefix; }
    public String getRegion() { return region; }
    public void setRegion(String region) { this.region = region; }
    public Integer getEnabled() { return enabled; }
    public void setEnabled(Integer enabled) { this.enabled = enabled; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long updatedBy) { this.updatedBy = updatedBy; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
