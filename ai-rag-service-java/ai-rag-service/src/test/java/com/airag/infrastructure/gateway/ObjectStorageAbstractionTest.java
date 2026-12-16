package com.airag.infrastructure.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.airag.domain.item.port.ObjectStorage;
import com.airag.infrastructure.gateway.config.ObjectStorageProperties;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * S3 可替换抽象的契约测试：端口注入、旧名称兼容、禁用时不静默降级。
 */
@ExtendWith(MockitoExtension.class)
class ObjectStorageAbstractionTest {

    @Mock
    private ObjectStorage objectStorage;

    @Test
    void legacyMinioGatewayDelegatesToObjectStoragePort() {
        byte[] bytes = "hello".getBytes(StandardCharsets.UTF_8);
        when(objectStorage.presignedGetUrl("raw/a.png", 600)).thenReturn("http://s3/signed");

        @SuppressWarnings("deprecation")
        MinioGateway gateway = new MinioGateway(objectStorage);
        gateway.putObject("raw/a.png", bytes, "image/png");
        assertEquals("http://s3/signed", gateway.presignedGetUrl("raw/a.png", 600));

        verify(objectStorage).putObject("raw/a.png", bytes, "image/png");
        verify(objectStorage).presignedGetUrl("raw/a.png", 600);
    }

    @Test
    void disabledStorageRejectsAllOperationsInsteadOfSilentFallback() {
        ObjectStorageProperties properties = new ObjectStorageProperties();
        properties.setEnabled(false);
        S3ObjectStorage storage = new S3ObjectStorage(properties);

        assertThrows(RuntimeException.class, () -> storage.putObject("k", new byte[1], "text/plain"));
        assertThrows(RuntimeException.class, () -> storage.getObject("k"));
        assertThrows(RuntimeException.class, () -> storage.presignedGetUrl("k", 60));
        assertTrue(!storage.isEnabled());
    }

    @Test
    void propertiesAreBackendAgnosticAndOverridable() {
        ObjectStorageProperties properties = new ObjectStorageProperties();
        assertEquals("minio", properties.getProvider());
        assertEquals("http://127.0.0.1:9000", properties.getEndpoint());
        assertEquals("ai-rag", properties.getBucket());
        assertEquals(3, properties.getMaxRetries());

        // 换成 RustFS / SeaweedFS 只需改配置，不需要改实现
        properties.setProvider("rustfs");
        properties.setEndpoint("http://rustfs:9000");
        properties.setAccessKey("rustfsadmin");
        assertEquals("rustfs", properties.getProvider());
        assertEquals("http://rustfs:9000", properties.getEndpoint());
        assertEquals("rustfsadmin", properties.getAccessKey());
    }
}
