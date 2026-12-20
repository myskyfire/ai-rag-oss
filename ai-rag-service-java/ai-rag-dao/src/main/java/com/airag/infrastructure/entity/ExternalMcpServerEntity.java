package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 外部 MCP Server 配置实体（L3 侧载：本项目作为 MCP client 挂载社区外部工具）。
 *
 * <p>团队级配置：每个团队维护自己的外部工具集，chat 只挂载当前工作空间团队的
 * MCP 工具。参照 {@link com.airag.infrastructure.entity.KnowledgeBaseEntity} 的
 * 团队归属范式；URL 与 header 密钥落库前加密，查询不回显明文。</p>
 */
@TableName("external_mcp_server")
public class ExternalMcpServerEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    /** 所属团队 ID（团队级隔离） */
    private Long teamId;
    private String serverId;
    private String name;
    /** Streamable HTTP endpoint，如 http://host:8000/mcp */
    private String url;
    /** 可选鉴权 header 名，如 Authorization / X-Api-Key */
    private String authHeader;
    /** 鉴权 header 值密文（ENC: 前缀），明文不落库、不回显 */
    private String authValueCipher;
    private Integer isActive;
    private Integer timeoutMs;
    /** 最近一次连接状态：unknown/connected/failed */
    private String lastStatus;
    private String lastError;
    private LocalDateTime lastCheckedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }

    public String getServerId() { return serverId; }
    public void setServerId(String serverId) { this.serverId = serverId; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }

    public String getAuthHeader() { return authHeader; }
    public void setAuthHeader(String authHeader) { this.authHeader = authHeader; }

    public String getAuthValueCipher() { return authValueCipher; }
    public void setAuthValueCipher(String authValueCipher) { this.authValueCipher = authValueCipher; }

    public Integer getIsActive() { return isActive; }
    public void setIsActive(Integer isActive) { this.isActive = isActive; }

    public Integer getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(Integer timeoutMs) { this.timeoutMs = timeoutMs; }

    public String getLastStatus() { return lastStatus; }
    public void setLastStatus(String lastStatus) { this.lastStatus = lastStatus; }

    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }

    public LocalDateTime getLastCheckedAt() { return lastCheckedAt; }
    public void setLastCheckedAt(LocalDateTime lastCheckedAt) { this.lastCheckedAt = lastCheckedAt; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
