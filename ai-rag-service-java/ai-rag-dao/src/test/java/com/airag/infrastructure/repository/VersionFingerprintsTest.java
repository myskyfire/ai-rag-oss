package com.airag.infrastructure.repository;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 版本指纹计算测试。
 */
class VersionFingerprintsTest {

    @Test
    void 相同配置得到相同指纹() {
        String config = "{\"embeddingModel\":\"bge-m3\",\"chunkSize\":512}";
        assertEquals(VersionFingerprints.configFingerprint(config),
                VersionFingerprints.configFingerprint(config));
    }

    @Test
    void 切分策略或模型变化导致指纹变化() {
        String v1 = "{\"embeddingModel\":\"bge-m3\",\"chunkSize\":512}";
        String v2 = "{\"embeddingModel\":\"bge-m3\",\"chunkSize\":1024}";
        String v3 = "{\"embeddingModel\":\"qwen-embed\",\"chunkSize\":512}";
        String f1 = VersionFingerprints.configFingerprint(v1);
        assertNotEquals(f1, VersionFingerprints.configFingerprint(v2));
        assertNotEquals(f1, VersionFingerprints.configFingerprint(v3));
    }

    @Test
    void 空配置指纹为null() {
        assertNull(VersionFingerprints.configFingerprint(null));
        assertNull(VersionFingerprints.configFingerprint("  "));
    }

    @Test
    void 能提取embedding模型code() {
        String config = "{\"embeddingModel\":\"bge-m3\",\"chunkSize\":512}";
        assertEquals("bge-m3", VersionFingerprints.embeddingModel(config));
    }

    @Test
    void 非合法JSON或缺字段时模型为null但指纹仍可算() {
        assertNull(VersionFingerprints.embeddingModel("not-json"));
        assertNull(VersionFingerprints.embeddingModel("{\"chunkSize\":512}"));
        assertEquals(64, VersionFingerprints.configFingerprint("not-json").length());
    }
}
