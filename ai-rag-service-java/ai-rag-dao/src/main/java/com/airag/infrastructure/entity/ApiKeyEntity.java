package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * API 密钥实体，对应 kb_api_key 表。
 * 用于外部系统通过 API Key 访问 RAG 平台。
 */
@TableName("kb_api_key")
public class ApiKeyEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String name;
    /** 仅存 SHA-256 哈希值，明文 key 不落库（下发时返回一次即弃） */
    private String apiKey;
    private String prefix;  // sk-rag... 前缀，用于列表展示
    private Long userId;
    /** 所属团队 ID（团队级密钥）。新建必填；列表/吊销/换取按此隔离。 */
    private Long teamId;
    private String status;  // active / revoked
    /** 过期时间；NULL 表示历史存量 key（兼容放行，不再新建无过期 key） */
    private LocalDateTime expiresAt;
    /** 权限范围，逗号分隔（如 api:push）；NULL/空表示历史 key 全权限放行 */
    private String scopes;
    /** 细粒度能力，逗号分隔（retrieve/chat/read_items/...）；NULL/空=全权限（兼容存量） */
    private String capabilities;
    /** 允许访问的知识库 ID 白名单，逗号分隔；NULL/空=全部知识库 */
    private String kbIds;
    /** 是否全量权限：1=跳过能力校验（存量兼容）；新建恒为 0 */
    private Boolean fullAccess;
    private LocalDateTime lastUsedAt;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }
    public String getPrefix() { return prefix; }
    public void setPrefix(String prefix) { this.prefix = prefix; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }
    public String getScopes() { return scopes; }
    public void setScopes(String scopes) { this.scopes = scopes; }
    public String getCapabilities() { return capabilities; }
    public void setCapabilities(String capabilities) { this.capabilities = capabilities; }
    public String getKbIds() { return kbIds; }
    public void setKbIds(String kbIds) { this.kbIds = kbIds; }
    public Boolean getFullAccess() { return fullAccess; }
    public void setFullAccess(Boolean fullAccess) { this.fullAccess = fullAccess; }
    public LocalDateTime getLastUsedAt() { return lastUsedAt; }
    public void setLastUsedAt(LocalDateTime lastUsedAt) { this.lastUsedAt = lastUsedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
