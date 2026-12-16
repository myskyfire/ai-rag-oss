package com.airag.infrastructure.gateway;

import com.airag.domain.item.port.ObjectStorage;
import java.io.InputStream;
import org.springframework.stereotype.Component;

/**
 * 兼容层：旧 {@code MinioGateway} 名称委托给 S3 抽象。
 *
 * <p><b>已废弃</b>。新代码请直接注入 {@link ObjectStorage} 端口。
 * 保留此类仅为不破坏已有外部集成；平台内部调用方已全部迁移到端口。</p>
 *
 * @author Copilot
 * @since 2026-06-23
 * @deprecated 使用 {@link ObjectStorage}
 */
@Component
@Deprecated
public class MinioGateway {

    private final ObjectStorage delegate;

    public MinioGateway(ObjectStorage delegate) {
        this.delegate = delegate;
    }

    public void putObject(String objectKey, byte[] bytes, String contentType) {
        delegate.putObject(objectKey, bytes, contentType);
    }

    public InputStream getObject(String objectKey) {
        return delegate.getObject(objectKey);
    }

    public String presignedGetUrl(String objectKey, int expiresSeconds) {
        return delegate.presignedGetUrl(objectKey, expiresSeconds);
    }
}
