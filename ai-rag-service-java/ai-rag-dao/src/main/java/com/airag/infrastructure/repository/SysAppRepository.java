package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.SysAppEntity;
import com.airag.infrastructure.mapper.SysAppMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/**
 * 接入应用数据访问层（团队级）。
 *
 * <p>凭据遵循与 API Key 同样的纪律：clientId 可读、clientSecret 仅存 SHA-256 哈希，
 * 明文只在创建/轮换当次回传给调用方，之后无法再取出。</p>
 */
@Repository
public class SysAppRepository {

    private final SysAppMapper mapper;

    public SysAppRepository(SysAppMapper mapper) {
        this.mapper = mapper;
    }

    public SysAppEntity findById(Long id) {
        return id == null ? null : mapper.selectById(id);
    }

    /** 归属校验：按 ID + 团队查，防跨团队操作。teamId=null 表示平台 admin 不过滤。 */
    public SysAppEntity findByIdAndTeam(Long id, Long teamId) {
        if (id == null) {
            return null;
        }
        LambdaQueryWrapper<SysAppEntity> q = new LambdaQueryWrapper<SysAppEntity>().eq(SysAppEntity::getId, id);
        if (teamId != null) {
            q.eq(SysAppEntity::getTeamId, teamId);
        }
        return mapper.selectOne(q);
    }

    /** 按 systemId 查（DB 优先解析接入应用）。 */
    public SysAppEntity findBySystemId(String systemId) {
        if (systemId == null || systemId.isBlank()) {
            return null;
        }
        return mapper.selectOne(new LambdaQueryWrapper<SysAppEntity>()
                .eq(SysAppEntity::getSystemId, systemId));
    }

    /** 按 clientId 查 active 应用（换取 token 用）。 */
    public SysAppEntity findByClientId(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            return null;
        }
        return mapper.selectOne(new LambdaQueryWrapper<SysAppEntity>()
                .eq(SysAppEntity::getClientId, clientId)
                .eq(SysAppEntity::getStatus, "active"));
    }

    /** 列出团队下应用；teamId=null（平台 admin）不过滤。 */
    public List<SysAppEntity> findByTeam(Long teamId) {
        LambdaQueryWrapper<SysAppEntity> q = new LambdaQueryWrapper<>();
        if (teamId != null) {
            q.eq(SysAppEntity::getTeamId, teamId);
        }
        return mapper.selectList(q.orderByDesc(SysAppEntity::getCreatedAt));
    }

    public SysAppEntity insert(SysAppEntity entity) {
        entity.setCreatedAt(LocalDateTime.now());
        if (entity.getStatus() == null || entity.getStatus().isBlank()) {
            entity.setStatus("active");
        }
        mapper.insert(entity);
        return entity;
    }

    public void update(SysAppEntity entity) {
        mapper.updateById(entity);
    }

    /** 停用应用（等价于临时切断接入；不做物理删除，保留审计与配置）。 */
    public boolean disable(Long id, Long teamId) {
        SysAppEntity entity = findByIdAndTeam(id, teamId);
        if (entity == null) {
            return false;
        }
        entity.setStatus("disabled");
        mapper.updateById(entity);
        return true;
    }

    public boolean deleteByIdAndTeam(Long id, Long teamId) {
        SysAppEntity entity = findByIdAndTeam(id, teamId);
        if (entity == null) {
            return false;
        }
        return mapper.deleteById(id) > 0;
    }

    /** 生成凭据并落库；返回实体，其中 clientSecret 字段临时承载明文仅供本次响应，库中只存哈希。 */
    public SysAppEntity create(String systemId, String systemName, String description, Long teamId,
                               Long userId, Long apiKeyId, String kbIds, String jwtSecretRef) {
        SysAppEntity entity = new SysAppEntity();
        entity.setTeamId(teamId);
        entity.setSystemId(systemId);
        entity.setSystemName(systemName);
        entity.setDescription(description);
        entity.setStatus("active");
        entity.setClientId("app-" + UUID.randomUUID().toString().replace("-", ""));
        entity.setApiKeyId(apiKeyId);
        entity.setKbIds(kbIds == null || kbIds.isBlank() ? null : kbIds.trim());
        entity.setJwtSecretRef(jwtSecretRef);
        entity.setCreatedBy(userId);
        String rawSecret = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
        entity.setClientSecretHash(sha256Hex(rawSecret));
        insert(entity);
        entity.setClientSecretRaw(rawSecret); // 仅内存，供创建响应回传；不落库
        return entity;
    }

    /** 轮换 clientSecret：库里更新哈希，返回明文仅供本次响应。 */
    public String rotateSecret(Long id, Long teamId) {
        SysAppEntity entity = findByIdAndTeam(id, teamId);
        if (entity == null) {
            return null;
        }
        String rawSecret = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
        entity.setClientSecretHash(sha256Hex(rawSecret));
        mapper.updateById(entity);
        return rawSecret;
    }

    /** 校验明文 clientSecret 是否与库中哈希匹配（常量时间比较）。 */
    public boolean verifyClientSecret(SysAppEntity entity, String rawSecret) {
        if (entity == null || rawSecret == null || entity.getClientSecretHash() == null) {
            return false;
        }
        try {
            byte[] a = entity.getClientSecretHash().getBytes(StandardCharsets.UTF_8);
            byte[] b = sha256Hex(rawSecret).getBytes(StandardCharsets.UTF_8);
            return MessageDigest.isEqual(a, b);
        } catch (Exception e) {
            return false;
        }
    }

    public static String sha256Hex(String raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
