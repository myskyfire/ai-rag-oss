package com.airag.infrastructure.gateway;

import cn.hutool.core.util.StrUtil;
import com.airag.application.storage.TeamStorageBackendService;
import com.airag.application.storage.TeamStorageBackendService.ResolvedBackend;
import com.airag.domain.item.port.ObjectStorage;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.gateway.config.ObjectStorageProperties;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.http.Method;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * S3 兼容对象存储实现（支持团队级独立后端）。
 *
 * <p>SDK 仅作为 S3 协议客户端使用，不绑定具体服务端实现。除全局默认后端外，
 * 还支持按 objectKey 里的 kbId 反查团队，路由到该团队自配的 S3 后端
 * （endpoint / AK / SK / bucket / pathPrefix），实现团队级原文存储隔离。</p>
 *
 * <p>路由规则：objectKey 形如 {@code raw/{kbId}/...} 时解析 kbId → 查 KB 得 teamId →
 * 查团队后端；未配置 / 停用 / 解析失败 / 无 kbId（如审计导出）一律回落全局默认后端，
 * 保证平台级文件与存量数据不受影响。</p>
 *
 * @author Copilot
 * @since 2026-12-16
 */
@Component
public class S3ObjectStorage implements ObjectStorage {

    private static final Logger LOGGER = LoggerFactory.getLogger(S3ObjectStorage.class);

    private final ObjectStorageProperties properties;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final TeamStorageBackendService teamStorageBackendService;

    /** 默认后端 client（单例）。 */
    private volatile MinioClient defaultClient;
    /** 团队/自定义后端 client 缓存：endpoint|ak|sk 的脱敏键 → client。 */
    private final Map<String, MinioClient> clientCache = new ConcurrentHashMap<>();

    /** 单参构造：兼容既有单元测试与无 Spring 场景（仅默认后端）。 */
    public S3ObjectStorage(ObjectStorageProperties properties) {
        this(properties, null, null);
    }

    @Autowired
    public S3ObjectStorage(ObjectStorageProperties properties,
                           KnowledgeBaseRepository knowledgeBaseRepository,
                           TeamStorageBackendService teamStorageBackendService) {
        this.properties = properties;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.teamStorageBackendService = teamStorageBackendService;
    }

    @Override
    public void putObject(String objectKey, byte[] bytes, String contentType) {
        Target target = resolveTarget(objectKey);
        ensureEnabled(target, objectKey);
        Exception lastEx = null;
        for (int attempt = 1; attempt <= properties.getMaxRetries(); attempt++) {
            try {
                MinioClient client = client(target);
                String bucket = target.bucket;
                ensureBucket(client, bucket);
                String mime = StrUtil.isBlank(contentType) ? "application/octet-stream" : contentType;
                client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(target.objectKey)
                    .stream(new ByteArrayInputStream(bytes), bytes.length, -1)
                    .contentType(mime)
                    .build());
                LOGGER.info("Uploaded object. backend={}, bucket={}, objectKey={}, size={}",
                    target.label(), bucket, target.objectKey, bytes.length);
                return;
            } catch (Exception exception) {
                lastEx = exception;
                LOGGER.warn("Object upload attempt {}/{} failed. backend={}, objectKey={}, err={}",
                    attempt, properties.getMaxRetries(), target.label(), target.objectKey, exception.getMessage());
                if (attempt < properties.getMaxRetries()) {
                    backoff(attempt);
                }
            }
        }
        throw new RuntimeException("Object upload failed after " + properties.getMaxRetries()
            + " retries. backend=" + target.label() + ", objectKey=" + target.objectKey, lastEx);
    }

    @Override
    public void putObject(String objectKey, InputStream stream, long size, String contentType) {
        Target target = resolveTarget(objectKey);
        ensureEnabled(target, objectKey);
        Path spool = null;
        try {
            // 重试要求流可重复读，因此先流式落临时磁盘而非 JVM 堆；
            // 每次重试重新打开临时文件，内存占用与文件大小无关。
            spool = Files.createTempFile("airag-upload-", ".tmp");
            try (InputStream input = stream) {
                Files.copy(input, spool, StandardCopyOption.REPLACE_EXISTING);
            }
            long actualSize = Files.size(spool);
            Exception lastEx = null;
            for (int attempt = 1; attempt <= properties.getMaxRetries(); attempt++) {
                try (InputStream in = Files.newInputStream(spool)) {
                    MinioClient client = client(target);
                    String bucket = target.bucket;
                    ensureBucket(client, bucket);
                    String mime = StrUtil.isBlank(contentType) ? "application/octet-stream" : contentType;
                    client.putObject(PutObjectArgs.builder()
                        .bucket(bucket)
                        .object(target.objectKey)
                        .stream(in, actualSize, -1)
                        .contentType(mime)
                        .build());
                    LOGGER.info("Uploaded object (stream). backend={}, bucket={}, objectKey={}, size={}",
                        target.label(), bucket, target.objectKey, actualSize);
                    return;
                } catch (Exception exception) {
                    lastEx = exception;
                    LOGGER.warn("Stream object upload attempt {}/{} failed. backend={}, objectKey={}, err={}",
                        attempt, properties.getMaxRetries(), target.label(), target.objectKey, exception.getMessage());
                    if (attempt < properties.getMaxRetries()) {
                        backoff(attempt);
                    }
                }
            }
            throw new RuntimeException("Stream object upload failed after " + properties.getMaxRetries()
                + " retries. backend=" + target.label() + ", objectKey=" + target.objectKey, lastEx);
        } catch (IOException e) {
            throw new RuntimeException("Spool upload stream failed. objectKey=" + objectKey, e);
        } finally {
            if (spool != null) {
                try {
                    Files.deleteIfExists(spool);
                } catch (IOException ignored) {
                    // 临时文件清理失败不影响主流程
                }
            }
        }
    }

    @Override
    public InputStream getObject(String objectKey) {
        Target target = resolveTarget(objectKey);
        ensureEnabled(target, objectKey);
        Exception lastEx = null;
        for (int attempt = 1; attempt <= properties.getMaxRetries(); attempt++) {
            try {
                MinioClient client = client(target);
                return client.getObject(GetObjectArgs.builder()
                    .bucket(target.bucket)
                    .object(target.objectKey)
                    .build());
            } catch (Exception exception) {
                lastEx = exception;
                LOGGER.warn("Object download attempt {}/{} failed. backend={}, objectKey={}, err={}",
                    attempt, properties.getMaxRetries(), target.label(), target.objectKey, exception.getMessage());
                if (attempt < properties.getMaxRetries()) {
                    backoff(attempt);
                }
            }
        }
        throw new RuntimeException("Object download failed after " + properties.getMaxRetries()
            + " retries. backend=" + target.label() + ", objectKey=" + target.objectKey, lastEx);
    }

    @Override
    public String presignedGetUrl(String objectKey, int expiresSeconds) {
        Target target = resolveTarget(objectKey);
        ensureEnabled(target, objectKey);
        if (objectKey == null || objectKey.isBlank()) {
            throw new IllegalArgumentException("objectKey is blank");
        }
        try {
            MinioClient client = client(target);
            return client.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
                .method(Method.GET)
                .bucket(target.bucket)
                .object(target.objectKey)
                .expiry(expiresSeconds)
                .build());
        } catch (Exception e) {
            throw new RuntimeException("Failed to presign object url. backend=" + target.label()
                + ", objectKey=" + target.objectKey, e);
        }
    }

    @Override
    public void deleteObject(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            return;
        }
        Target target = resolveTarget(objectKey);
        if (!properties.isEnabled()) {
            LOGGER.debug("Object storage disabled, skip delete. objectKey={}", objectKey);
            return;
        }
        try {
            MinioClient client = client(target);
            client.removeObject(RemoveObjectArgs.builder()
                .bucket(target.bucket)
                .object(target.objectKey)
                .build());
            LOGGER.info("Deleted object. backend={}, bucket={}, objectKey={}",
                target.label(), target.bucket, target.objectKey);
        } catch (Exception e) {
            // MinIO RemoveObject 对不存在的对象幂等成功；其余异常记日志，由补偿任务兜底。
            LOGGER.warn("Object delete failed. backend={}, objectKey={}, err={}",
                target.label(), target.objectKey, e.getMessage());
        }
    }

    @Override
    public boolean isEnabled() {
        return properties.isEnabled();
    }

    /** 解析 objectKey 对应的存储目标；无法路由到团队后端时回落默认。 */
    private Target resolveTarget(String objectKey) {
        if (knowledgeBaseRepository == null || teamStorageBackendService == null || objectKey == null) {
            return Target.defaultBackend(properties, objectKey);
        }
        Long kbId = parseKbId(objectKey);
        if (kbId == null) {
            return Target.defaultBackend(properties, objectKey);
        }
        try {
            KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(kbId);
            if (kb == null || kb.getTeamId() == null) {
                return Target.defaultBackend(properties, objectKey);
            }
            ResolvedBackend backend = teamStorageBackendService.resolveForRouting(kb.getTeamId());
            if (backend == null || StrUtil.isBlank(backend.getEndpoint()) || StrUtil.isBlank(backend.getBucket())
                    || StrUtil.isBlank(backend.getAccessKey()) || StrUtil.isBlank(backend.getSecretKey())) {
                return Target.defaultBackend(properties, objectKey);
            }
            return new Target(backend, objectKey);
        } catch (Exception e) {
            // 路由解析异常一律回落默认后端，绝不影响主链路可用性。
            LOGGER.warn("Resolve team storage backend failed, fallback to default. objectKey={}, err={}",
                objectKey, e.getMessage());
            return Target.defaultBackend(properties, objectKey);
        }
    }

    /** 从 raw/{kbId}/... 解析 kbId；非该格式返回 null。 */
    private Long parseKbId(String objectKey) {
        if (objectKey == null) {
            return null;
        }
        String[] parts = objectKey.split("/", 3);
        if (parts.length < 3 || !"raw".equals(parts[0])) {
            return null;
        }
        try {
            return Long.parseLong(parts[1]);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void ensureEnabled(Target target, String objectKey) {
        if (!properties.isEnabled()) {
            throw new RuntimeException("Object storage is disabled. backend=" + target.label()
                + ", objectKey=" + objectKey);
        }
    }

    private MinioClient client(Target target) {
        if (target.isDefault) {
            if (defaultClient == null) {
                synchronized (this) {
                    if (defaultClient == null) {
                        defaultClient = MinioClient.builder()
                            .endpoint(properties.getEndpoint())
                            .credentials(properties.getAccessKey(), properties.getSecretKey())
                            .build();
                        LOGGER.info("S3 client initialized (default). provider={}, endpoint={}, bucket={}",
                            properties.getProvider(), properties.getEndpoint(), properties.getBucket());
                    }
                }
            }
            return defaultClient;
        }
        String cacheKey = target.endpoint + "|" + target.accessKey + "|" + target.secretKey;
        return clientCache.computeIfAbsent(cacheKey, k -> {
            LOGGER.info("S3 client initialized (team). endpoint={}, bucket={}", target.endpoint, target.bucket);
            return MinioClient.builder()
                .endpoint(target.endpoint)
                .credentials(target.accessKey, target.secretKey)
                .build();
        });
    }

    private void ensureBucket(MinioClient client, String bucket) throws Exception {
        boolean exists = client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
        if (!exists) {
            client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
            LOGGER.info("Created bucket. bucket={}", bucket);
        }
    }

    private void backoff(int attempt) {
        try {
            Thread.sleep(1000L * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 一次存储操作的目标：client 配置 + bucket + 实际 objectKey（含团队 pathPrefix）。 */
    private static class Target {
        final boolean isDefault;
        final String endpoint;
        final String accessKey;
        final String secretKey;
        final String bucket;
        final String objectKey;
        final Long teamId;

        private Target(boolean isDefault, String endpoint, String accessKey, String secretKey,
                       String bucket, String objectKey, Long teamId) {
            this.isDefault = isDefault;
            this.endpoint = endpoint;
            this.accessKey = accessKey;
            this.secretKey = secretKey;
            this.bucket = bucket;
            this.objectKey = objectKey;
            this.teamId = teamId;
        }

        static Target defaultBackend(ObjectStorageProperties p, String objectKey) {
            return new Target(true, p.getEndpoint(), p.getAccessKey(), p.getSecretKey(),
                p.getBucket(), objectKey, null);
        }

        Target(ResolvedBackend backend, String objectKey) {
            this(false, backend.getEndpoint(), backend.getAccessKey(), backend.getSecretKey(),
                backend.getBucket(), applyPrefix(objectKey, backend.getPathPrefix()), backend.getTeamId());
        }

        private static String applyPrefix(String objectKey, String pathPrefix) {
            if (StrUtil.isBlank(pathPrefix)) {
                return objectKey;
            }
            String normalized = pathPrefix.trim().replace("\\", "/");
            while (normalized.startsWith("/")) {
                normalized = normalized.substring(1);
            }
            while (normalized.endsWith("/")) {
                normalized = normalized.substring(0, normalized.length() - 1);
            }
            return normalized.isEmpty() ? objectKey : normalized + "/" + objectKey;
        }

        String label() {
            return isDefault ? "default" : ("team:" + teamId);
        }
    }
}
