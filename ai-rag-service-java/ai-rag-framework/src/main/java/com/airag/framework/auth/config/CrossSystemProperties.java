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
public class CrossSystemProperties {

    /** 准入系统列表 */
    private List<SystemConfig> systems = new ArrayList<>();

    /** 全局 JWT 验签密钥（HS256）；未配置时 JWT Token 校验不可用 */
    private String jwtSecret;

    /** JWT 时钟偏差容忍（秒），默认 60 */
    private long jwtClockSkewSeconds = 60;

    /** 是否保留阶段1简单三段 Token（{systemId}:{externalUserId}:{internalUserId}），默认 true 兼容存量调用方 */
    private boolean legacySimpleTokenEnabled = true;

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
    public boolean isAllowed(String systemId) {
        if (systemId == null || systemId.isEmpty()) {
            return false;
        }
        return systems.stream().anyMatch(s -> systemId.equals(s.getSystemId()));
    }

    /**
     * 获取指定系统的 JWT 验签密钥：优先系统级密钥，回退全局密钥；均未配置返回 null。
     */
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
    public static class SystemConfig {
        /** 系统标识（与 Token 中传递的 systemId 对应） */
        private String systemId;
        /** 系统名称（仅用于展示/审计） */
        private String systemName;
        /** 系统级 JWT 验签密钥（HS256），未配置时回退全局 rag.cross-system.jwt-secret */
        private String jwtSecret;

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
    }
}
