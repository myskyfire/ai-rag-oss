package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 团队存储额度配置，对应 sys_team_storage_quota 表（每团队一行）。
 *
 * <p>中台为每个团队承担默认 10GB 存储；超额需团队自行承担费用，故超额时硬拦截上传。
 * 表中无记录的团队使用 {@code rag.quota.default-storage-bytes} 默认值。</p>
 */
@TableName("sys_team_storage_quota")
public class TeamStorageQuotaEntity {

    @TableId(value = "team_id")
    private Long teamId;
    private Long quotaBytes;
    private LocalDateTime updatedAt;
    private Long updatedBy;

    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }
    public Long getQuotaBytes() { return quotaBytes; }
    public void setQuotaBytes(Long quotaBytes) { this.quotaBytes = quotaBytes; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long updatedBy) { this.updatedBy = updatedBy; }
}
