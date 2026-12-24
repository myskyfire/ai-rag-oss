package com.airag.application.storage;

import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.domain.team.service.TeamAuthorizationService;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.infrastructure.entity.TeamStorageBackendEntity;
import com.airag.infrastructure.repository.TeamStorageBackendRepository;
import io.minio.ListBucketsArgs;
import io.minio.MinioClient;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 团队级 S3 存储后端配置用例。
 *
 * <p>借鉴 WeKnora 的 storage_backends 思路，收敛到 S3 兼容协议 + 团队级粒度：
 * 每个团队可配置自己的 endpoint / AK / SK / bucket / pathPrefix，原文落到自己的 S3。
 * AK/SK 用 {@link ApiKeyResolver} 的 AES-GCM 加密落库，读取时解密；对外展示一律脱敏。</p>
 *
 * <p>未配置或 enabled=0 的团队由存储路由回落到全局默认后端。</p>
 *
 * @author WorkBuddy
 * @since 2026-12-19
 */
@Component
public class TeamStorageBackendService {

    private static final Logger LOGGER = LoggerFactory.getLogger(TeamStorageBackendService.class);

    private final TeamStorageBackendRepository repository;
    private final ApiKeyResolver apiKeyResolver;
    private final TeamAuthorizationService authorizationService;
    private final CurrentIdentityProvider identityProvider;

    public TeamStorageBackendService(TeamStorageBackendRepository repository,
                                     ApiKeyResolver apiKeyResolver,
                                     TeamAuthorizationService authorizationService,
                                     CurrentIdentityProvider identityProvider) {
        this.repository = repository;
        this.apiKeyResolver = apiKeyResolver;
        this.authorizationService = authorizationService;
        this.identityProvider = identityProvider;
    }

    /**
     * 供存储路由使用：取某团队的明文后端配置。未配置或停用时返回 null（回落默认）。
     * 解密失败的字段返回 null，由调用方判定为配置异常而非静默用错凭据。
     */
    public ResolvedBackend resolveForRouting(Long teamId) {
        if (teamId == null) {
            return null;
        }
        TeamStorageBackendEntity entity = repository.findByTeamId(teamId);
        if (entity == null || entity.getEnabled() == null || entity.getEnabled() != 1) {
            return null;
        }
        ResolvedBackend backend = new ResolvedBackend();
        backend.setTeamId(teamId);
        backend.setEndpoint(entity.getEndpoint());
        backend.setAccessKey(apiKeyResolver.decrypt(entity.getAccessKey()));
        backend.setSecretKey(apiKeyResolver.decrypt(entity.getSecretKey()));
        backend.setBucket(entity.getBucket());
        backend.setPathPrefix(entity.getPathPrefix());
        backend.setRegion(entity.getRegion());
        return backend;
    }

    /** 查某团队配置（脱敏），仅团队管理员+ 或平台管理员可读。 */
    public Map<String, Object> get(Long teamId) {
        requireAdminPlus(teamId);
        TeamStorageBackendEntity entity = repository.findByTeamId(teamId);
        if (entity == null) {
            return Map.of("configured", false, "teamId", teamId);
        }
        Map<String, Object> result = new HashMap<>();
        result.put("configured", true);
        result.put("teamId", teamId);
        result.put("endpoint", entity.getEndpoint());
        result.put("accessKeyMasked", apiKeyResolver.mask(entity.getAccessKey()));
        result.put("secretKeyMasked", apiKeyResolver.mask(entity.getSecretKey()));
        result.put("bucket", entity.getBucket());
        result.put("pathPrefix", entity.getPathPrefix() == null ? "" : entity.getPathPrefix());
        result.put("region", entity.getRegion() == null ? "" : entity.getRegion());
        result.put("enabled", entity.getEnabled() != null && entity.getEnabled() == 1);
        result.put("updatedAt", entity.getUpdatedAt() == null ? null : entity.getUpdatedAt().toString());
        return result;
    }

    /** 保存或更新团队后端配置（仅团队管理员+）。AK/SK 留空表示沿用已存值。 */
    public Map<String, Object> save(Long teamId, Map<String, Object> body) {
        requireAdminPlus(teamId);
        TeamStorageBackendEntity entity = repository.findByTeamId(teamId);
        if (entity == null) {
            entity = new TeamStorageBackendEntity();
            entity.setTeamId(teamId);
        }
        String endpoint = str(body.get("endpoint"));
        String bucket = str(body.get("bucket"));
        if (endpoint == null || endpoint.isBlank() || bucket == null || bucket.isBlank()) {
            throw new IllegalArgumentException("endpoint 和 bucket 不能为空");
        }
        entity.setEndpoint(endpoint.trim());
        entity.setBucket(bucket.trim());
        entity.setPathPrefix(str(body.get("pathPrefix")) == null ? "" : str(body.get("pathPrefix")).trim());
        entity.setRegion(str(body.get("region")) == null ? "" : str(body.get("region")).trim());
        Object enabled = body.get("enabled");
        entity.setEnabled(enabled == null || Boolean.parseBoolean(String.valueOf(enabled)) ? 1 : 0);

        String ak = str(body.get("accessKey"));
        String sk = str(body.get("secretKey"));
        if (ak != null && !ak.isBlank() && !isMasked(ak)) {
            entity.setAccessKey(apiKeyResolver.encrypt(ak.trim()));
        } else if (entity.getAccessKey() == null) {
            throw new IllegalArgumentException("Access Key 不能为空");
        }
        if (sk != null && !sk.isBlank() && !isMasked(sk)) {
            entity.setSecretKey(apiKeyResolver.encrypt(sk.trim()));
        } else if (entity.getSecretKey() == null) {
            throw new IllegalArgumentException("Secret Key 不能为空");
        }
        Long operatorId = identityProvider.getCurrentUserId();
        entity.setUpdatedBy(operatorId);
        repository.save(entity);
        LOGGER.info("【团队存储后端】已保存 | teamId={} | endpoint={} | bucket={} | operator={}",
            teamId, entity.getEndpoint(), entity.getBucket(), operatorId);
        return get(teamId);
    }

    /** 删除团队后端配置，回落默认（仅团队管理员+）。 */
    public void delete(Long teamId) {
        requireAdminPlus(teamId);
        repository.deleteByTeamId(teamId);
        LOGGER.info("【团队存储后端】已删除，回落默认后端 | teamId={}", teamId);
    }

    /** 用给定配置探活（listBuckets），不落库。AK/SK 传脱敏占位时改用已存凭据。 */
    public void testConnection(Long teamId, String endpoint, String accessKey, String secretKey, String region) {
        requireAdminPlus(teamId);
        if (endpoint == null || endpoint.isBlank()) {
            throw new IllegalArgumentException("endpoint 不能为空");
        }
        String ak = accessKey;
        String sk = secretKey;
        // 前端回填的是脱敏串或留空 → 用已存凭据
        if (ak == null || ak.isBlank() || isMasked(ak) || sk == null || sk.isBlank() || isMasked(sk)) {
            TeamStorageBackendEntity stored = repository.findByTeamId(teamId);
            if (stored != null) {
                if (ak == null || ak.isBlank() || isMasked(ak)) {
                    ak = apiKeyResolver.decrypt(stored.getAccessKey());
                }
                if (sk == null || sk.isBlank() || isMasked(sk)) {
                    sk = apiKeyResolver.decrypt(stored.getSecretKey());
                }
            }
        }
        if (ak == null || ak.isBlank() || sk == null || sk.isBlank()) {
            throw new IllegalArgumentException("Access Key / Secret Key 不能为空");
        }
        try {
            MinioClient client = MinioClient.builder()
                .endpoint(endpoint.trim())
                .credentials(ak.trim(), sk.trim())
                .build();
            client.listBuckets(ListBucketsArgs.builder().build());
        } catch (Exception e) {
            throw new IllegalStateException("连接失败：" + e.getMessage(), e);
        }
    }

    /** 列出所有已配置的团队后端（平台管理员用，脱敏）。 */
    public List<Map<String, Object>> listAll() {
        if (!authorizationService.isPlatformAdmin()) {
            throw new IllegalStateException("仅平台管理员可查看全部存储后端");
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (TeamStorageBackendEntity entity : repository.findAll()) {
            Map<String, Object> row = new HashMap<>();
            row.put("teamId", entity.getTeamId());
            row.put("endpoint", entity.getEndpoint());
            row.put("bucket", entity.getBucket());
            row.put("enabled", entity.getEnabled() != null && entity.getEnabled() == 1);
            row.put("updatedBy", entity.getUpdatedBy());
            result.add(row);
        }
        return result;
    }

    private void requireAdminPlus(Long teamId) {
        authorizationService.requireAdminPlus(teamId, identityProvider.getCurrentUserId());
    }

    private static boolean isMasked(String value) {
        return value != null && value.contains("****");
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /** 供存储路由使用的明文后端配置（不对外暴露）。 */
    public static class ResolvedBackend {
        private Long teamId;
        private String endpoint;
        private String accessKey;
        private String secretKey;
        private String bucket;
        private String pathPrefix;
        private String region;

        public Long getTeamId() { return teamId; }
        public void setTeamId(Long teamId) { this.teamId = teamId; }
        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
        public String getAccessKey() { return accessKey; }
        public void setAccessKey(String accessKey) { this.accessKey = accessKey; }
        public String getSecretKey() { return secretKey; }
        public void setSecretKey(String secretKey) { this.secretKey = secretKey; }
        public String getBucket() { return bucket; }
        public void setBucket(String bucket) { this.bucket = bucket; }
        public String getPathPrefix() { return pathPrefix; }
        public void setPathPrefix(String pathPrefix) { this.pathPrefix = pathPrefix; }
        public String getRegion() { return region; }
        public void setRegion(String region) { this.region = region; }
    }
}
