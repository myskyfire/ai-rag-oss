package com.airag.domain.identity.model;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 统一身份标准模型 - 支持内部用户和第三方系统用户。
 *
 * 设计原则：
 * - 一个UnifiedIdentity代表一个调用主体（内部用户或第三方系统用户）
 * - 最终所有权限检查都基于internalUserId，确保权限判定一致
 * - 包含身份来源追踪，便于审计
 *
 * @author Copilot
 * @since 2026-07-02
 */
public class UnifiedIdentity {

    // ========== 外部系统身份 ==========
    private String externalUserId;          // 第三方系统的用户ID
    private String externalSystemId;        // 第三方系统标识 (如"system-b")
    private String externalUserName;        // 第三方用户名

    // ========== 内部系统身份（映射后的） ==========
    private Long internalUserId;            // RAG平台内部用户ID（核心标识）
    private Long internalTeamId;            // RAG平台内部团队ID
    private String internalUserRole;        // RAG平台内部角色 (admin/user)

    // ========== 身份来源 ==========
    private String identitySource;          // 来源：login/service-token/mcp/external
    private String tokenType;               // Token类型：bearer/service/mcp

    // ========== 跨系统调用标记 ==========
    private boolean crossSystem;            // 是否跨系统调用
    private String sourceSystemId;          // 调用方系统ID

    // ========== 权限范围 ==========
    private List<String> scopes;            // OAuth scopes (如 search/read/write)
    private List<String> permissions;       // 权限列表

    // ========== 应用侧范围收窄（N2） ==========
    /**
     * 应用身份被允许访问的知识库 ID 集合。仅跨系统代人调用时由 JWT scopes 解析而来。
     * null 表示"未声明应用范围"——不收窄、沿用用户自身权限（向后兼容）；
     * 非 null（含空集合）表示"已声明范围"——检索白名单必须与此集合求交，空集合即全部拒绝。
     */
    private List<Long> allowedKbIds;
    /** 是否启用应用范围收窄。默认关闭，需 JWT 显式声明 scope 才开启。 */
    private boolean scopeEnforcementEnabled;

    // ========== 扩展信息 ==========
    private Map<String, Object> metadata;   // 扩展字段

    // ========== Getters & Setters ==========

    public String getExternalUserId() {
        return externalUserId;
    }

    public void setExternalUserId(String externalUserId) {
        this.externalUserId = externalUserId;
    }

    public String getExternalSystemId() {
        return externalSystemId;
    }

    public void setExternalSystemId(String externalSystemId) {
        this.externalSystemId = externalSystemId;
    }

    public String getExternalUserName() {
        return externalUserName;
    }

    public void setExternalUserName(String externalUserName) {
        this.externalUserName = externalUserName;
    }

    public Long getInternalUserId() {
        return internalUserId;
    }

    public void setInternalUserId(Long internalUserId) {
        this.internalUserId = internalUserId;
    }

    public Long getInternalTeamId() {
        return internalTeamId;
    }

    public void setInternalTeamId(Long internalTeamId) {
        this.internalTeamId = internalTeamId;
    }

    public String getInternalUserRole() {
        return internalUserRole;
    }

    public void setInternalUserRole(String internalUserRole) {
        this.internalUserRole = internalUserRole;
    }

    public String getIdentitySource() {
        return identitySource;
    }

    public void setIdentitySource(String identitySource) {
        this.identitySource = identitySource;
    }

    public String getTokenType() {
        return tokenType;
    }

    public void setTokenType(String tokenType) {
        this.tokenType = tokenType;
    }

    public boolean isCrossSystem() {
        return crossSystem;
    }

    public void setCrossSystem(boolean crossSystem) {
        this.crossSystem = crossSystem;
    }

    public String getSourceSystemId() {
        return sourceSystemId;
    }

    public void setSourceSystemId(String sourceSystemId) {
        this.sourceSystemId = sourceSystemId;
    }

    public List<String> getScopes() {
        return scopes;
    }

    public void setScopes(List<String> scopes) {
        this.scopes = scopes;
    }

    public List<String> getPermissions() {
        return permissions;
    }

    public void setPermissions(List<String> permissions) {
        this.permissions = permissions;
    }

    public List<Long> getAllowedKbIds() {
        return allowedKbIds;
    }

    public void setAllowedKbIds(List<Long> allowedKbIds) {
        this.allowedKbIds = allowedKbIds;
    }

    public boolean isScopeEnforcementEnabled() {
        return scopeEnforcementEnabled;
    }

    public void setScopeEnforcementEnabled(boolean scopeEnforcementEnabled) {
        this.scopeEnforcementEnabled = scopeEnforcementEnabled;
    }

    /**
     * 应用范围是否已声明（用于与"未声明=不收窄"区分）。
     */
    public boolean hasDeclaredKbScope() {
        return scopeEnforcementEnabled && allowedKbIds != null;
    }

    public Map<String, Object> getMetadata() {
        if (metadata == null) {
            metadata = new HashMap<>();
        }
        return metadata;
    }

    public void setMetadata(Map<String, Object> metadata) {
        this.metadata = metadata;
    }

    // ========== 便利方法 ==========

    /**
     * 检查是否为内部用户（未经跨系统Token调用）
     */
    public boolean isInternalUser() {
        return !crossSystem && externalUserId == null;
    }

    /**
     * 检查是否为管理员
     */
    public boolean isAdmin() {
        return "admin".equals(internalUserRole);
    }

    /**
     * 检查是否具有指定权限
     */
    public boolean hasPermission(String permission) {
        if (permissions == null) {
            return false;
        }
        return permissions.contains(permission);
    }

    /**
     * 检查是否具有指定scope
     */
    public boolean hasScope(String scope) {
        if (scopes == null) {
            return false;
        }
        return scopes.contains(scope);
    }

    /**
     * 获取调用方标识（用于日志记录）
     */
    public String getCallerIdentifier() {
        if (isInternalUser()) {
            return String.format("InternalUser[%d]", internalUserId);
        } else {
            return String.format("%s:User[%s->%d]", externalSystemId, externalUserId, internalUserId);
        }
    }

    @Override
    public String toString() {
        return "UnifiedIdentity{" +
                "internalUserId=" + internalUserId +
                ", internalTeamId=" + internalTeamId +
                ", role='" + internalUserRole + '\'' +
                ", isInternal=" + isInternalUser() +
                ", isCrossSystem=" + crossSystem +
                (crossSystem ? ", externalSystem='" + externalSystemId + '\'' : "") +
                (crossSystem ? ", externalUser='" + externalUserId + '\'' : "") +
                '}';
    }
}
