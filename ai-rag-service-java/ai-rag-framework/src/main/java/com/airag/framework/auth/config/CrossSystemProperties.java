package com.airag.framework.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 跨系统调用准入配置。
 *
 * <p>维护允许调用 RAG 平台的第三方系统白名单，按 systemId 做准入校验。
 * 目前使用配置文件方式，后续如有需要可改为数据库表维护。
 *
 * <p>配置示例：
 * <pre>
 * rag.cross-system.systems[0].system-id=aiops
 * rag.cross-system.systems[0].system-name=\u667a\u80fd\u8fd0\u7ef4\u5e73\u53f0
 * </pre>
 *
 * @author Copilot
 * @since 2026-07-03
 */
@Component
@ConfigurationProperties(prefix = "rag.cross-system")
public class CrossSystemProperties implements AppConfigProvider {

    /** 准入系统列表 */
    private List<SystemConfig> systems = new ArrayList<>();

    /** 全局 JWT 验签密钥（HS256）；未配置时 JWT Token 校验不可用 */
    private String jwtSecret;

    /** JWT 时钟偏差容忍（秒），默认 60 */
    private long jwtClockSkewSeconds = 60;

    /**
     * 是否保留阶段1简单三段 Token（{systemId}:{externalUserId}:{internalUserId}）。
     *
     * <p>标准做法：默认关闭。简单 Token 无需验签，且调用方可自签任意 internalUserId，
     * 历史上仅允许映射到 admin(0)，构成"白名单内系统即可拿到管理员视线"的万能钥匙。
     * 仅当存量调用方尚未迁移到 HS256 JWT 时，才显式配置为 true 临时兼容。</p>
     */
    private boolean legacySimpleTokenEnabled = false;

    /** 短效服务 Token 换取端点是否启用（N1）。默认关闭，需显式开启并配好 client-secret。 */
    private boolean serviceTokenExchangeEnabled = false;

    /** 短效服务 Token 有效期（秒），默认 300（5 分钟）。 */
    private long serviceTokenTtlSeconds = 300;

    /**
     * MCP 端点是否强制鉴权（fail-closed）。默认 true：无身份/令牌解析失败直接 401。
     *
     * <p>安全修复：历史上 /mcp/** 仅做身份识别、解析失败无条件放行（fail-open），
     * 越权依赖"数据层过滤为空"兜底。开启后无身份请求在拦截器直接 401。
     * 灰度回退可显式设为 false，但不符合安全基线。</p>
     */
    private boolean mcpAuthRequired = true;

    public boolean isMcpAuthRequired() {
        return mcpAuthRequired;
    }

    public void setMcpAuthRequired(boolean mcpAuthRequired) {
        this.mcpAuthRequired = mcpAuthRequired;
    }

    public boolean isServiceTokenExchangeEnabled() {
        return serviceTokenExchangeEnabled;
    }

    public void setServiceTokenExchangeEnabled(boolean serviceTokenExchangeEnabled) {
        this.serviceTokenExchangeEnabled = serviceTokenExchangeEnabled;
    }

    public long getServiceTokenTtlSeconds() {
        return serviceTokenTtlSeconds;
    }

    public void setServiceTokenTtlSeconds(long serviceTokenTtlSeconds) {
        this.serviceTokenTtlSeconds = serviceTokenTtlSeconds;
    }

    public List<SystemConfig> getSystems() {
        return systems;
    }

    public void setSystems(List<SystemConfig> systems) {
        this.systems = systems;
    }

    public String getJwtSecret() {
        return jwtSecret;
    }

    public void setJwtSecret(String jwtSecret) {
        this.jwtSecret = jwtSecret;
    }

    public long getJwtClockSkewSeconds() {
        return jwtClockSkewSeconds;
    }

    public void setJwtClockSkewSeconds(long jwtClockSkewSeconds) {
        this.jwtClockSkewSeconds = jwtClockSkewSeconds;
    }

    public boolean isLegacySimpleTokenEnabled() {
        return legacySimpleTokenEnabled;
    }

    public void setLegacySimpleTokenEnabled(boolean legacySimpleTokenEnabled) {
        this.legacySimpleTokenEnabled = legacySimpleTokenEnabled;
    }

    /**
     * 校验 systemId 是否在准入白名单中。
     *
     * @param systemId 要校验的系统标识
     * @return true 表示允许接入
     */
    @Override
    public boolean isAllowed(String systemId) {
        if (systemId == null || systemId.isEmpty()) {
            return false;
        }
        return systems.stream().anyMatch(s -> systemId.equals(s.getSystemId()));
    }

    /**
     * 获取指定系统的 JWT 验签密钥：优先系统级密钥，回退全局密钥；均未配置返回 null。
     */
    @Override
    public String resolveJwtSecret(String systemId) {
        return systems.stream()
                .filter(s -> systemId != null && systemId.equals(s.getSystemId()))
                .map(SystemConfig::getJwtSecret)
                .filter(secret -> secret != null && !secret.isBlank())
                .findFirst()
                .orElse(jwtSecret != null && !jwtSecret.isBlank() ? jwtSecret : null);
    }

    /**
     * 获取所有准入系统的 systemId -> systemName 映射，便于日志/审计。
     */
    public Map<String, String> getAllowedSystemMap() {
        return systems.stream()
                .collect(Collectors.toMap(SystemConfig::getSystemId, SystemConfig::getSystemName, (a, b) -> a));
    }

    /**
     * 单个准入系统的配置。
     */
    /**
     * 按 clientId 查找系统配置（短效 token 换取端点用）。
     */
    @Override
    public SystemConfig findByClientId(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            return null;
        }
        return systems.stream()
                .filter(s -> clientId.equals(s.getClientId()))
                .findFirst()
                .orElse(null);
    }

    /** 按 systemId 查找系统配置（AppConfigProvider 接口实现，存量回退）。 */
    @Override
    public SystemConfig findBySystemId(String systemId) {
        if (systemId == null || systemId.isBlank()) {
            return null;
        }
        return systems.stream()
                .filter(s -> systemId.equals(s.getSystemId()))
                .findFirst()
                .orElse(null);
    }

    public static class SystemConfig {
        /** 系统标识（与 Token 中传递的 systemId 对应） */
        private String systemId;
        /** 系统名称（仅用于展示/审计） */
        private String systemName;
        /** 系统级 JWT 验签密钥（HS256），未配置时回退全局 rag.cross-system.jwt-secret */
        private String jwtSecret;
        /** 换取短效 token 的 clientId（未配置则不支持换取） */
        private String clientId;
        /** 换取短效 token 的 clientSecret（明文配置，平台侧比对；生产应走密钥管理） */
        private String clientSecret;
        /** clientSecret 字段是否为 SHA-256 哈希（DB 应用为 true，存量 properties 为 false） */
        private boolean clientSecretHashed = false;
        /** 应用状态：active / disabled（存量 properties 恒为 active） */
        private String status = "active";
        /** 应用所属团队 ID（DB 应用有值，用于验签后注入团队隔离） */
        private Long teamId;
        /** 应用可访问知识库白名单（逗号分隔），null=不限制 */
        private String kbIds;
        /**
         * 该系统绑定的 API Key 记录 ID（P1 统一 key 模型）。
         *
         * <p>配置后：签发的 JWT 携带 keyId claim，验签时校验该 key 是否被撤销/过期，
         * 实现"撤销一把 key = 同时切断 API 推送 + 跨系统问答/MCP"。为空表示存量行为，
         * 不做 key 生命周期校验（向后兼容）。</p>
         */
        private Long apiKeyId;
        /**
         * 外部身份映射：externalUserId → 声明权限范围。
         *
         * <p>换取端点据此校验 externalUserId 是否被授权，并回写 scopes。
         * internalUserId 由本映射列表 {@code internalUserId} 权威声明，
         * 调用方不可自报内部 ID（消除 N1"代人归属由调用方声称"的问题）。
         */
        private List<ExternalIdentity> externalIdentities = new ArrayList<>();

        public String getSystemId() {
            return systemId;
        }

        public void setSystemId(String systemId) {
            this.systemId = systemId;
        }

        public String getSystemName() {
            return systemName;
        }

        public void setSystemName(String systemName) {
            this.systemName = systemName;
        }

        public String getJwtSecret() {
            return jwtSecret;
        }

        public void setJwtSecret(String jwtSecret) {
            this.jwtSecret = jwtSecret;
        }

        public String getClientId() {
            return clientId;
        }

        public void setClientId(String clientId) {
            this.clientId = clientId;
        }

        public String getClientSecret() {
            return clientSecret;
        }

        public void setClientSecret(String clientSecret) {
            this.clientSecret = clientSecret;
        }

        public boolean isClientSecretHashed() { return clientSecretHashed; }
        public void setClientSecretHashed(boolean clientSecretHashed) { this.clientSecretHashed = clientSecretHashed; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
        public Long getTeamId() { return teamId; }
        public void setTeamId(Long teamId) { this.teamId = teamId; }
        public String getKbIds() { return kbIds; }
        public void setKbIds(String kbIds) { this.kbIds = kbIds; }

        public Long getApiKeyId() {
            return apiKeyId;
        }

        public void setApiKeyId(Long apiKeyId) {
            this.apiKeyId = apiKeyId;
        }

        public List<ExternalIdentity> getExternalIdentities() {
            return externalIdentities;
        }

        public void setExternalIdentities(List<ExternalIdentity> externalIdentities) {
            this.externalIdentities = externalIdentities;
        }

        /** 按 externalUserId 查映射。 */
        public ExternalIdentity findExternalIdentity(String externalUserId) {
            if (externalUserId == null || externalUserId.isBlank()) {
                return null;
            }
            return externalIdentities.stream()
                    .filter(i -> externalUserId.equals(i.getExternalUserId()))
                    .findFirst()
                    .orElse(null);
        }
    }

    /** 外部用户身份映射条目：外部 ID → 平台内部 ID + 授权范围。 */
    public static class ExternalIdentity {
        private String externalUserId;
        /** 平台侧权威解析出的内部用户 ID（调用方不可自报） */
        private Long internalUserId;
        /** 该外部用户被授予的 scope，逗号分隔（如 kb:1,kb:2） */
        private String scopes;
        /**
         * 双主体 actor 类型（P2）：human | service | agent，平台侧权威声明。
         * 调用方在换取 token 时无法传入 actor，杜绝伪造数字员工身份。
         */
        private String actorType;
        /** actor 标识：agent=agentId，service=systemId，human 可留空。 */
        private String actorId;
        /** 委托模式：direct | delegated | autonomous。 */
        private String delegationMode;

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

        public String getExternalUserId() {
            return externalUserId;
        }

        public void setExternalUserId(String externalUserId) {
            this.externalUserId = externalUserId;
        }

        public Long getInternalUserId() {
            return internalUserId;
        }

        public void setInternalUserId(Long internalUserId) {
            this.internalUserId = internalUserId;
        }

        public String getScopes() {
            return scopes;
        }

        public void setScopes(String scopes) {
            this.scopes = scopes;
        }
    }
}
