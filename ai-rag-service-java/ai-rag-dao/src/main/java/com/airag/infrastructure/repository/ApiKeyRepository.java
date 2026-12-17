package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.ApiKeyEntity;
import com.airag.infrastructure.mapper.ApiKeyMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class ApiKeyRepository {

    /** 新建 key 默认有效期（天）。新建必带过期，不产生永久 key。 */
    public static final int DEFAULT_VALIDITY_DAYS = 90;
    /** 新建 key 默认权限范围。 */
    public static final String DEFAULT_SCOPES = "api:push";

    private final ApiKeyMapper apiKeyMapper;

    public ApiKeyRepository(ApiKeyMapper apiKeyMapper) {
        this.apiKeyMapper = apiKeyMapper;
    }

    public List<ApiKeyEntity> findAll() {
        return apiKeyMapper.selectList(
            new LambdaQueryWrapper<ApiKeyEntity>()
                .orderByDesc(ApiKeyEntity::getCreatedAt));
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
        entity.setStatus("active");
        entity.setExpiresAt(now.plusDays(days));
        entity.setScopes(scopes == null || scopes.isBlank() ? DEFAULT_SCOPES : scopes.trim());
        entity.setCreatedAt(now);
        apiKeyMapper.insert(entity);
        entity.setApiKey(rawKey); // 仅用于本次响应回传明文，不落库
        return entity;
    }

    /** 兼容旧调用：按默认有效期与默认 scope 创建。 */
    public ApiKeyEntity create(String name, Long userId) {
        return create(name, userId, DEFAULT_VALIDITY_DAYS, DEFAULT_SCOPES);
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

    public void revoke(Long id) {
        ApiKeyEntity entity = apiKeyMapper.selectById(id);
        if (entity != null) {
            entity.setStatus("revoked");
            apiKeyMapper.updateById(entity);
        }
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
