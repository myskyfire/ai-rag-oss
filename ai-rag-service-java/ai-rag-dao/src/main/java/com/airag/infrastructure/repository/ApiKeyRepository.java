package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.ApiKeyEntity;
import com.airag.infrastructure.entity.ApiKeyScope;
import com.airag.infrastructure.mapper.ApiKeyMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class ApiKeyRepository {

    /** 新建 key 默认有效期（天）。新建必带过期，不产生永久 key。 */
    public static final int DEFAULT_VALIDITY_DAYS = 90;
    /** 新建 key 默认权限范围（保留 api:push 兼容旧推送接口；新能力由 capabilities 精细控制）。 */
    public static final String DEFAULT_SCOPES = "api:push";
    /** 新建 key 默认能力（只读 + 问答 + 发现；写入类需显式勾选）。 */
    public static final String DEFAULT_CAPABILITIES = ApiKeyScope.DEFAULT_CAPABILITIES;

    private final ApiKeyMapper apiKeyMapper;

    public ApiKeyRepository(ApiKeyMapper apiKeyMapper) {
        this.apiKeyMapper = apiKeyMapper;
    }

    public List<ApiKeyEntity> findAll() {
        return apiKeyMapper.selectList(
            new LambdaQueryWrapper<ApiKeyEntity>()
                .orderByDesc(ApiKeyEntity::getCreatedAt));
    }

    /** 按团队列出 Key（平台 admin 传 null 表示不过滤）。 */
    public List<ApiKeyEntity> findByTeam(Long teamId) {
        LambdaQueryWrapper<ApiKeyEntity> q = new LambdaQueryWrapper<ApiKeyEntity>();
        if (teamId != null) {
            q.eq(ApiKeyEntity::getTeamId, teamId);
        }
        return apiKeyMapper.selectList(q.orderByDesc(ApiKeyEntity::getCreatedAt));
    }

    /** 按 ID 与团队查 Key（吊销/管理时的归属校验，防跨团队操作）。 */
    public ApiKeyEntity findByIdAndTeam(Long id, Long teamId) {
        if (id == null) {
            return null;
        }
        LambdaQueryWrapper<ApiKeyEntity> q = new LambdaQueryWrapper<ApiKeyEntity>()
            .eq(ApiKeyEntity::getId, id);
        if (teamId != null) {
            q.eq(ApiKeyEntity::getTeamId, teamId);
        }
        return apiKeyMapper.selectOne(q);
    }

    /**
     * 按明文 key 查找 active 记录（内部先哈希再比对，绝不拿明文直接查库）。
     *
     * <p>N7：查到的记录若已过期（{@link #isExpired}）视为无效，返回 null；
     * expires_at 为 NULL 的历史存量 key 兼容放行。</p>
     */
    public ApiKeyEntity findByKey(String apiKey) {
        String hash = hashApiKey(apiKey);
        ApiKeyEntity entity = apiKeyMapper.selectOne(
            new LambdaQueryWrapper<ApiKeyEntity>()
                .eq(ApiKeyEntity::getApiKey, hash)
                .eq(ApiKeyEntity::getStatus, "active"));
        if (entity != null && isExpired(entity, LocalDateTime.now())) {
            return null;
        }
        return entity;
    }

    /**
     * key 是否已过期。expires_at 为 NULL 表示历史存量 key，兼容放行（不判过期）。
     */
    public static boolean isExpired(ApiKeyEntity entity, LocalDateTime now) {
        return entity.getExpiresAt() != null && !now.isBefore(entity.getExpiresAt());
    }

    /**
     * key 是否具备指定 scope。scopes 为 NULL/空表示历史 key 全权限放行。
     * 逗号分隔，逐项 trim 后精确匹配；支持 "*" 通配。
     */
    public static boolean hasScope(ApiKeyEntity entity, String requiredScope) {
        if (entity == null || requiredScope == null || requiredScope.isBlank()) {
            return false;
        }
        String scopes = entity.getScopes();
        if (scopes == null || scopes.isBlank()) {
            return true; // 历史存量 key 全权限放行
        }
        return Arrays.stream(scopes.split(","))
            .map(String::trim)
            .anyMatch(s -> s.equals("*") || s.equals(requiredScope));
    }

    /**
     * 创建 API Key：生成明文只返回这一次，库里仅存 SHA-256 哈希。
     *
     * <p>N7：新建强制带过期时间（validityDays，默认 {@link #DEFAULT_VALIDITY_DAYS}）
     * 与 scope（默认 {@link #DEFAULT_SCOPES}）；validityDays <= 0 时拒绝创建，杜绝永久 key。</p>
     */
    public ApiKeyEntity create(String name, Long userId, Integer validityDays, String scopes) {
        return create(name, userId, null, validityDays, scopes,
                DEFAULT_CAPABILITIES, null, false);
    }

    /**
     * 团队级创建 API Key。
     *
     * @param teamId       所属团队（团队级必填）
     * @param capabilities 细粒度能力，逗号分隔；空时用默认只读能力
     * @param kbIds        知识库白名单，逗号分隔；空表示全部知识库
     * @param fullAccess   是否全量权限（新建一般为 false）
     */
    public ApiKeyEntity create(String name, Long userId, Long teamId, Integer validityDays,
                               String scopes, String capabilities, String kbIds, boolean fullAccess) {
        int days = validityDays == null ? DEFAULT_VALIDITY_DAYS : validityDays;
        if (days <= 0) {
            throw new IllegalArgumentException("API Key 有效期必须大于 0 天");
        }
        String rawKey = "sk-rag-" + UUID.randomUUID().toString().replace("-", "");
        LocalDateTime now = LocalDateTime.now();
        ApiKeyEntity entity = new ApiKeyEntity();
        entity.setName(name);
        entity.setApiKey(hashApiKey(rawKey));
        entity.setPrefix(rawKey.substring(0, 15) + "...");
        entity.setUserId(userId);
        entity.setTeamId(teamId);
        entity.setStatus("active");
        entity.setExpiresAt(now.plusDays(days));
        entity.setScopes(scopes == null || scopes.isBlank() ? DEFAULT_SCOPES : scopes.trim());
        entity.setCapabilities(capabilities == null || capabilities.isBlank()
                ? DEFAULT_CAPABILITIES : capabilities.trim());
        entity.setKbIds(kbIds == null || kbIds.isBlank() ? null : kbIds.trim());
        entity.setFullAccess(fullAccess);
        entity.setCreatedAt(now);
        apiKeyMapper.insert(entity);
        entity.setApiKey(rawKey); // 仅用于本次响应回传明文，不落库
        return entity;
    }

    /** 兼容旧调用：按默认有效期与默认 scope 创建。 */
    public ApiKeyEntity create(String name, Long userId) {
        return create(name, userId, null, DEFAULT_VALIDITY_DAYS, DEFAULT_SCOPES,
                DEFAULT_CAPABILITIES, null, false);
    }

    /**
     * 按 ID 查 API Key（P1 统一 key 生命周期：JWT keyId 绑定校验用）。
     * 不在此处判过期/状态，由调用方结合 {@link #isExpired} 与 status 判定，
     * 以便区分"记录不存在 / 已撤销 / 已过期"各自语义。
     */
    public ApiKeyEntity findById(Long id) {
        if (id == null) {
            return null;
        }
        return apiKeyMapper.selectById(id);
    }

    /** 按关联用户查所有 API Key（离职回收用）。 */
    public List<ApiKeyEntity> findByUserId(Long userId) {
        return apiKeyMapper.selectList(
            new LambdaQueryWrapper<ApiKeyEntity>()
                .eq(ApiKeyEntity::getUserId, userId)
                .eq(ApiKeyEntity::getStatus, "active"));
    }

    /**
     * 按团队吊销 Key，返回是否命中（防跨团队吊销）。
     * teamId 为 null（平台 admin）时不做团队过滤。
     */
    public boolean revokeByIdAndTeam(Long id, Long teamId) {
        ApiKeyEntity entity = findByIdAndTeam(id, teamId);
        if (entity == null) {
            return false;
        }
        entity.setStatus("revoked");
        apiKeyMapper.updateById(entity);
        return true;
    }

    public void revoke(Long id) {
        ApiKeyEntity entity = apiKeyMapper.selectById(id);
        if (entity != null) {
            entity.setStatus("revoked");
            apiKeyMapper.updateById(entity);
        }
    }

    /** 构建能力判定 Scope（供 api-push / MCP 工具调用）。 */
    public static ApiKeyScope scopeOf(ApiKeyEntity entity) {
        return ApiKeyScope.of(entity);
    }

    /** Entity 是否具备指定能力（便捷方法）。 */
    public static boolean hasCapability(ApiKeyEntity entity, String capability) {
        return ApiKeyScope.of(entity).hasCapability(capability);
    }

    /** Entity 允许的知识库白名单；返回 null 表示不限制。 */
    public static Set<Long> allowedKbIds(ApiKeyEntity entity) {
        return ApiKeyScope.of(entity).getAllowedKbIds();
    }

    public void updateLastUsed(String apiKey) {
        apiKeyMapper.update(null,
            new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ApiKeyEntity>()
                .eq(ApiKeyEntity::getApiKey, hashApiKey(apiKey))
                .set(ApiKeyEntity::getLastUsedAt, java.time.LocalDateTime.now()));
    }

    /**
     * 对明文 API Key 做 SHA-256 哈希（小写十六进制），用于入库与校验。
     */
    static String hashApiKey(String apiKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(apiKey.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
