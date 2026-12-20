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

    // ========== 双主体身份（subject + actor）==========
    /**
     * 行为主体（actor）——真正执行调用的实体；与 subject（externalUserId/internalUserId，被服务的对象）分离。
     *
     * <p>背景：数字员工/Agent 成为第三类调用主体后，"为谁服务"（subject）与"谁在操作"（actor）
     * 不再同一。对标 Microsoft Entra Agent ID 的 {@code sub=用户, actor=agent} 与 IBM Agent Identity
     * 的 subject/actor 分离：本平台沿用 subject 做数据权限归属，actor 记录真实执行者用于审计与隔离。</p>
     *
     * <ul>
     *   <li>真人直连：actorType=human，actorId 可空（空时等价 subject 本人）；</li>
     *   <li>平台代调用：actorType=service，actorId=systemId；</li>
     *   <li>数字员工：actorType=agent，actorId=agentId（如 agent-cs-01）；</li>
     *   <li>数字员工自主模式：actorType=agent，delegationMode=autonomous，subject 可为 agent 自身。</li>
     * </ul>
     *
     * <p>三字段均为可选，缺省（null）时按 human/direct 处理，保证存量 Token 与内部用户行为不变。</p>
     */
    private String actorType;               // human | service | agent（缺省 human）
    private String actorId;                 // 执行者标识：真人可空；service=systemId；agent=agentId
    private String delegationMode;          // direct | delegated | autonomous（缺省 direct）

    // ========== 绑定的 API Key（P1 统一 key 生命周期）==========
    /** JWT 携带的 keyId：验签时据此校验 API Key 是否撤销/过期。null 表示未绑定（存量兼容）。 */
    private Long boundKeyId;

    // ========== API Key 细粒度权限（V1.72 团队级 key）==========
    /**
     * API Key 声明的细粒度能力（retrieve/chat/ingest/...）。
     * null 表示未声明——不做能力校验（内部登录/存量 JWT 兼容）。
     */
    private List<String> apiKeyCapabilities;
    /** API Key 是否为全量权限（存量 key）。true 时跳过能力校验。 */
    private boolean apiKeyFullAccess;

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

    // ---- 双主体身份 Getters & Setters ----

    public String getActorType() {
        return actorType;
    }

    public void setActorType(String actorType) {
        this.actorType = actorType;
    }

    public String getActorId() {
        return actorId;
    }

    public void setActorId(String actorId) {
        this.actorId = actorId;
    }

    public String getDelegationMode() {
        return delegationMode;
    }

    public void setDelegationMode(String delegationMode) {
        this.delegationMode = delegationMode;
    }

    /** 归一化后的行为主体类型，缺省 human。 */
    public String effectiveActorType() {
        return actorType == null || actorType.isBlank() ? "human" : actorType;
    }

    /** 归一化后的委托模式，缺省 direct。 */
    public String effectiveDelegationMode() {
        return delegationMode == null || delegationMode.isBlank() ? "direct" : delegationMode;
    }

    /** 是否为数字员工（agent）主体。 */
    public boolean isAgentActor() {
        return "agent".equals(effectiveActorType());
    }

    public Long getBoundKeyId() {
        return boundKeyId;
    }

    public void setBoundKeyId(Long boundKeyId) {
        this.boundKeyId = boundKeyId;
    }

    public List<String> getApiKeyCapabilities() {
        return apiKeyCapabilities;
    }

    public void setApiKeyCapabilities(List<String> apiKeyCapabilities) {
        this.apiKeyCapabilities = apiKeyCapabilities;
    }

    public boolean isApiKeyFullAccess() {
        return apiKeyFullAccess;
    }

    public void setApiKeyFullAccess(boolean apiKeyFullAccess) {
        this.apiKeyFullAccess = apiKeyFullAccess;
    }

    /**
     * 是否具备指定能力。
     *
     * <p>内部登录用户（无 apiKeyCapabilities 声明）与全量 key 一律放行；
     * 受限 key 按声明的能力清单判定。</p>
     */
    public boolean hasCapability(String capability) {
        if (apiKeyFullAccess || apiKeyCapabilities == null || apiKeyCapabilities.isEmpty()) {
            return true; // 未声明能力 = 不校验（内部用户/存量兼容）
        }
        return apiKeyCapabilities.contains("*") || apiKeyCapabilities.contains(capability);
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
     * 获取调用方标识（用于日志记录）。
     *
     * <p>当存在非默认 actor（agent/service 或显式 delegation）时，附加 {@code actor=type:id}，
     * 使"谁在执行"在审计日志中可见；存量请求（human/direct）输出保持不变。</p>
     */
    public String getCallerIdentifier() {
        String subject;
        if (isInternalUser()) {
            subject = String.format("InternalUser[%d]", internalUserId);
        } else {
            subject = String.format("%s:User[%s->%d]", externalSystemId, externalUserId, internalUserId);
        }
        if (hasExplicitActor()) {
            subject = subject + ":actor[" + effectiveActorType() + ":" + actorId + "]";
        }
        return subject;
    }

    /** 是否存在需要单独记录的显式 actor（非省略的 human/direct）。 */
    public boolean hasExplicitActor() {
        return (actorId != null && !actorId.isBlank()) || isAgentActor()
                || "service".equals(effectiveActorType()) || !"direct".equals(effectiveDelegationMode());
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
                (hasExplicitActor() ? ", actor=" + effectiveActorType() + ":" + actorId
                        + "/delegation=" + effectiveDelegationMode() : "") +
                '}';
    }
}
