package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.ApiKeyEntity;
import com.airag.infrastructure.mapper.ApiKeyMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class ApiKeyRepository {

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
     */
    public ApiKeyEntity findByKey(String apiKey) {
        String hash = hashApiKey(apiKey);
        return apiKeyMapper.selectOne(
            new LambdaQueryWrapper<ApiKeyEntity>()
                .eq(ApiKeyEntity::getApiKey, hash)
                .eq(ApiKeyEntity::getStatus, "active"));
    }

    /**
     * 创建 API Key：生成明文只返回这一次，库里仅存 SHA-256 哈希。
     */
    public ApiKeyEntity create(String name, Long userId) {
        String rawKey = "sk-rag-" + UUID.randomUUID().toString().replace("-", "");
        ApiKeyEntity entity = new ApiKeyEntity();
        entity.setName(name);
        entity.setApiKey(hashApiKey(rawKey));
        entity.setPrefix(rawKey.substring(0, 15) + "...");
        entity.setUserId(userId);
        entity.setStatus("active");
        entity.setCreatedAt(java.time.LocalDateTime.now());
        apiKeyMapper.insert(entity);
        entity.setApiKey(rawKey); // 仅用于本次响应回传明文，不落库
        return entity;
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
