package com.airag.infrastructure.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 对象存储配置（S3 兼容，服务端可替换）。
 *
 * <p>本配置取代旧的 {@code rag.minio.*} 专有命名：只要服务端实现 S3 API，
 * 改 {@code endpoint / accessKey / secretKey / bucket} 即可切换，
 * 应用层代码与调用方无需改动。</p>
 *
 * <h3>支持的后端</h3>
 * <ul>
 *   <li>MinIO（默认，社区版已归档，仅作兼容默认）</li>
 *   <li>RustFS（S3 兼容，drop-in 替代，9000 端口）</li>
 *   <li>SeaweedFS（S3 gateway，默认 8333 端口，走 s3.json 身份）</li>
 *   <li>AWS S3 / 其他 S3 兼容服务</li>
 * </ul>
 *
 * @author Copilot
 * @since 2026-12-16
 */
@ConfigurationProperties(prefix = "rag.storage")
public class ObjectStorageProperties {

    /** 后端类型标识，便于日志/监控区分；实现选择由 Spring 条件 Bean 决定。 */
    private String provider = "minio";

    /** S3 API endpoint（含协议与端口），如 http://s3:9000 */
    private String endpoint = "http://127.0.0.1:9000";

    /** Bucket 名称（需预先存在或由部署编排自动创建） */
    private String bucket = "ai-rag";

    /** Access Key */
    private String accessKey = "minioadmin";

    /** Secret Key */
    private String secretKey = "minioadmin";

    /** 是否启用对象存储；关闭时端口方法直接抛错，不允许静默降级 */
    private boolean enabled = true;

    /** 上传/下载失败重试次数（含首次） */
    private int maxRetries = 3;

    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }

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

    public int getMaxRetries() { return maxRetries; }
    public void setMaxRetries(int maxRetries) { this.maxRetries = maxRetries; }
}
