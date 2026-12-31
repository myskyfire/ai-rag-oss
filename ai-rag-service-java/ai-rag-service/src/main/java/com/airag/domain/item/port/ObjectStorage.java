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
     * 流式上传对象（大文件场景，避免整份文件进入 JVM 堆）。
     *
     * <p>默认实现回退到字节数组，兼容既有 mock / 只读实现；S3 实现须覆盖以真正流式传输。
     * 调用方负责关闭入参流。</p>
     *
     * @param objectKey   对象路径（存储 key）
     * @param stream      文件输入流
     * @param size        文件字节数（-1 表示未知）
     * @param contentType MIME 类型
     */
    default void putObject(String objectKey, InputStream stream, long size, String contentType) {
        try {
            putObject(objectKey, stream.readAllBytes(), contentType);
        } catch (java.io.IOException e) {
            throw new RuntimeException("Read upload stream failed. objectKey=" + objectKey, e);
        }
    }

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

    /**
     * 删除对象（幂等：对象不存在视为成功）。
     *
     * <p>用于上传确认卡 cancel 时回收已落库但未入库的孤儿对象。默认空实现，
     * 兼容既有测试 mock 与只读存储实现；S3 实现须覆盖以真正删除。
     * 删除失败由调用方决定是否降级（当前策略：记日志，靠悬挂态补偿兜底）。</p>
     */
    default void deleteObject(String objectKey) {
        // no-op by default for backward compatibility
    }

    /** 后端是否启用。 */
    default boolean isEnabled() {
        return true;
    }
}
