package com.airag.domain.item.port;

import java.io.InputStream;

/**
 * 对象存储端口（S3 兼容抽象）。
 *
 * <p>平台只依赖 S3 协议，不绑定具体服务端实现。通过配置即可切换
 * MinIO / RustFS / SeaweedFS / AWS S3 等任意 S3 兼容后端。</p>
 *
 * <p>约定：上传/下载失败不允许静默降级，由调用方决定如何处理。</p>
 *
 * @author Copilot
 * @since 2026-12-16
 */
public interface ObjectStorage {

    /**
     * 上传对象。
     *
     * @param objectKey   对象路径（存储 key）
     * @param bytes       文件字节
     * @param contentType MIME 类型
     */
    void putObject(String objectKey, byte[] bytes, String contentType);

    /**
     * 下载对象流。调用方负责关闭。
     *
     * @param objectKey 对象路径
     * @return 文件输入流
     */
    InputStream getObject(String objectKey);

    /**
     * 生成限时可读的预签名 URL。
     *
     * <p>必须查询时生成，不能入库时生成后固化——否则 TTL 到期后前端
     * 拿到的是过期链接。</p>
     *
     * @param objectKey     对象路径
     * @param expiresSeconds 有效期（秒）
     * @return 可直接 GET 的预签名 URL
     */
    String presignedGetUrl(String objectKey, int expiresSeconds);

    /** 后端是否启用。 */
    default boolean isEnabled() {
        return true;
    }
}
