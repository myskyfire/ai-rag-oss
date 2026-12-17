package com.airag.infrastructure.gateway;

import cn.hutool.core.util.StrUtil;
import com.airag.domain.item.port.ObjectStorage;
import com.airag.infrastructure.gateway.config.ObjectStorageProperties;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.http.Method;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * S3 兼容对象存储实现。
 *
 * <p>SDK 仅作为 S3 协议客户端使用（{@code io.minio:minio} 8.5.x 是活跃维护的
 * S3 client），<b>不绑定服务端实现</b>。MinIO / RustFS / SeaweedFS / AWS S3
 * 只要暴露 S3 API，改配置即可接入。</p>
 *
 * <p>替换服务端的扩展点：新增一个 {@link ObjectStorage} 实现并用
 * {@code @ConditionalOnProperty} 控制 provider，既有调用方无需改动。</p>
 *
 * @author Copilot
 * @since 2026-12-16
 */
@Component
public class S3ObjectStorage implements ObjectStorage {

    private static final Logger LOGGER = LoggerFactory.getLogger(S3ObjectStorage.class);

    private final ObjectStorageProperties properties;
    private volatile MinioClient minioClient;

    public S3ObjectStorage(ObjectStorageProperties properties) {
        this.properties = properties;
    }

    @Override
    public void putObject(String objectKey, byte[] bytes, String contentType) {
        ensureEnabled(objectKey);
        Exception lastEx = null;
        for (int attempt = 1; attempt <= properties.getMaxRetries(); attempt++) {
            try {
                MinioClient client = getOrCreateClient();
                String bucket = properties.getBucket();
                ensureBucket(client, bucket);
                String mime = StrUtil.isBlank(contentType) ? "application/octet-stream" : contentType;
                client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(objectKey)
                    .stream(new ByteArrayInputStream(bytes), bytes.length, -1)
                    .contentType(mime)
                    .build());
                LOGGER.info("Uploaded object. provider={}, objectKey={}, size={}",
                    properties.getProvider(), objectKey, bytes.length);
                return;
            } catch (Exception exception) {
                lastEx = exception;
                LOGGER.warn("Object upload attempt {}/{} failed. provider={}, objectKey={}, err={}",
                    attempt, properties.getMaxRetries(), properties.getProvider(), objectKey, exception.getMessage());
                if (attempt < properties.getMaxRetries()) {
                    backoff(attempt);
                }
            }
        }
        throw new RuntimeException("Object upload failed after " + properties.getMaxRetries()
            + " retries. provider=" + properties.getProvider() + ", objectKey=" + objectKey, lastEx);
    }

    @Override
    public InputStream getObject(String objectKey) {
        ensureEnabled(objectKey);
        Exception lastEx = null;
        for (int attempt = 1; attempt <= properties.getMaxRetries(); attempt++) {
            try {
                MinioClient client = getOrCreateClient();
                return client.getObject(GetObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(objectKey)
                    .build());
            } catch (Exception exception) {
                lastEx = exception;
                LOGGER.warn("Object download attempt {}/{} failed. provider={}, objectKey={}, err={}",
                    attempt, properties.getMaxRetries(), properties.getProvider(), objectKey, exception.getMessage());
                if (attempt < properties.getMaxRetries()) {
                    backoff(attempt);
                }
            }
        }
        throw new RuntimeException("Object download failed after " + properties.getMaxRetries()
            + " retries. provider=" + properties.getProvider() + ", objectKey=" + objectKey, lastEx);
    }

    @Override
    public String presignedGetUrl(String objectKey, int expiresSeconds) {
        ensureEnabled(objectKey);
        if (objectKey == null || objectKey.isBlank()) {
            throw new IllegalArgumentException("objectKey is blank");
        }
        try {
            MinioClient client = getOrCreateClient();
            return client.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
                .method(Method.GET)
                .bucket(properties.getBucket())
                .object(objectKey)
                .expiry(expiresSeconds)
                .build());
        } catch (Exception e) {
            throw new RuntimeException("Failed to presign object url. provider=" + properties.getProvider()
                + ", objectKey=" + objectKey, e);
        }
    }

    @Override
    public void deleteObject(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            return;
        }
        if (!properties.isEnabled()) {
            LOGGER.debug("Object storage disabled, skip delete. objectKey={}", objectKey);
            return;
        }
        try {
            MinioClient client = getOrCreateClient();
            client.removeObject(RemoveObjectArgs.builder()
                .bucket(properties.getBucket())
                .object(objectKey)
                .build());
            LOGGER.info("Deleted object. provider={}, objectKey={}", properties.getProvider(), objectKey);
        } catch (Exception e) {
            // MinIO RemoveObject 对不存在的对象幂等成功；其余异常（网络/权限）记日志，
            // 由悬挂态补偿任务后续重试，不阻断状态回退。
            LOGGER.warn("Object delete failed. provider={}, objectKey={}, err={}",
                properties.getProvider(), objectKey, e.getMessage());
        }
    }

    @Override
    public boolean isEnabled() {
        return properties.isEnabled();
    }

    private void ensureEnabled(String objectKey) {
        if (!properties.isEnabled()) {
            throw new RuntimeException("Object storage is disabled. provider=" + properties.getProvider()
                + ", objectKey=" + objectKey);
        }
    }

    private void backoff(int attempt) {
        try {
            Thread.sleep(1000L * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private MinioClient getOrCreateClient() {
        if (minioClient == null) {
            synchronized (this) {
                if (minioClient == null) {
                    minioClient = MinioClient.builder()
                        .endpoint(properties.getEndpoint())
                        .credentials(properties.getAccessKey(), properties.getSecretKey())
                        .build();
                    LOGGER.info("S3 client initialized. provider={}, endpoint={}, bucket={}",
                        properties.getProvider(), properties.getEndpoint(), properties.getBucket());
                }
            }
        }
        return minioClient;
    }

    private void ensureBucket(MinioClient client, String bucket) throws Exception {
        boolean exists = client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
        if (!exists) {
            client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
            LOGGER.info("Created bucket. provider={}, bucket={}", properties.getProvider(), bucket);
        }
    }
}
