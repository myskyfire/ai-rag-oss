package com.airag.application.mcp.client;

import com.airag.infrastructure.entity.ExternalMcpServerEntity;
import java.time.LocalDateTime;

/** 外部 MCP Server 视图对象（不回显鉴权密钥明文）。 */
public class ExternalMcpServerVO {

    private String serverId;
    private String name;
    private String url;
    private String authHeader;
    private boolean authConfigured;
    private Integer isActive;
    private Integer timeoutMs;
    private String lastStatus;
    private String lastError;
    private LocalDateTime lastCheckedAt;
    private LocalDateTime createdAt;

    public static ExternalMcpServerVO from(ExternalMcpServerEntity e, boolean authConfigured) {
        ExternalMcpServerVO vo = new ExternalMcpServerVO();
        vo.serverId = e.getServerId();
        vo.name = e.getName();
        vo.url = e.getUrl();
        vo.authHeader = e.getAuthHeader();
        vo.authConfigured = authConfigured;
        vo.isActive = e.getIsActive();
        vo.timeoutMs = e.getTimeoutMs();
        vo.lastStatus = e.getLastStatus();
        vo.lastError = e.getLastError();
        vo.lastCheckedAt = e.getLastCheckedAt();
        vo.createdAt = e.getCreatedAt();
        return vo;
    }

    public String getServerId() { return serverId; }
    public String getName() { return name; }
    public String getUrl() { return url; }
    public String getAuthHeader() { return authHeader; }
    public boolean isAuthConfigured() { return authConfigured; }
    public Integer getIsActive() { return isActive; }
    public Integer getTimeoutMs() { return timeoutMs; }
    public String getLastStatus() { return lastStatus; }
    public String getLastError() { return lastError; }
    public LocalDateTime getLastCheckedAt() { return lastCheckedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
