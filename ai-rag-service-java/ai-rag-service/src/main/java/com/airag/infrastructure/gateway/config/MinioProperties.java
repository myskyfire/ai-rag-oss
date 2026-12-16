package com.airag.infrastructure.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * MinIO 专有配置属性（已废弃，保留兼容旧部署）。
 *
 * <p>请改用 {@link ObjectStorageProperties}（{@code rag.storage.*}），
 * 后者通过 S3 协议抽象支持任意兼容后端。</p>
 *
 * @author Copilot
 * @since 2026-06-23
 * @deprecated 使用 {@link ObjectStorageProperties}
 */
@Deprecated
@ConfigurationProperties(prefix = "rag.minio")
public class MinioProperties {

    /** MinIO 服务地址 */
    private String endpoint = "http://127.0.0.1:9000";

    /** Bucket 名称 */
    private String bucket = "ai-rag";

    /** 访问 Key */
    private String accessKey = "minioadmin";

    /** 密钥 */
    private String secretKey = "minioadmin";

    /** 是否启用 */
    private boolean enabled = true;

    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
    public String getBucket() { return bucket; }
    public void setBucket(String bucket) { this.bucket = bucket; }
    public String getAccessKey() { return accessKey; }
    public void setAccessKey(String accessKey) { this.accessKey = accessKey; }
    public String getSecretKey() { return secretKey; }
    public void setSecretKey(String secretKey) { this.secretKey = secretKey; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
}
