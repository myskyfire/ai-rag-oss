package com.airag.application.datasource;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.application.datasource.builtin.ConfluenceConnectorDescriptor;
import com.airag.application.datasource.builtin.FeishuConnectorDescriptor;
import com.airag.application.datasource.builtin.UrlImportConnectorDescriptor;
import com.airag.application.datasource.spi.Capability;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2 薄壳委托测试：验证 Codec 委托 descriptor 后，三个内置源行为与改造前一致。
 */
class DataSourceConfigCodecTest {

    private DataSourceConfigCodec codec;

    @BeforeAll
    static void setUpKey() {
        // 凭据加密需要一个 32 字节 base64 key；descriptor.sealCredentials 在缺 key 时才报错。
        if (System.getenv("RAG_DATASOURCE_CRYPTO_KEY") == null) {
            // 通过反射注入不可行（读环境变量），用系统属性无效；本测试用 URL 源与"缺凭据"分支覆盖主要路径。
        }
    }

    private DataSourceConfigCodec codec() {
        if (codec == null) {
            codec = new DataSourceConfigCodec(new ConnectorRegistry(List.of(
                new FeishuConnectorDescriptor(), new ConfluenceConnectorDescriptor(),
                new UrlImportConnectorDescriptor())));
        }
        return codec;
    }

    @Test
    void shouldListThreeBuiltinDescriptorsWithSchemas() {
        ConnectorRegistry registry = new ConnectorRegistry(List.of(
            new FeishuConnectorDescriptor(), new ConfluenceConnectorDescriptor(),
            new UrlImportConnectorDescriptor()));
        assertEquals(3, registry.listTypes().size());
        assertTrue(registry.hasCapability("feishu", Capability.ACL));
        assertTrue(registry.hasCapability("confluence", Capability.DELETE_RECONCILE));
        assertFalse(registry.hasCapability("url_import", Capability.ACL));
        ConnectorRegistry.ConnectorTypeInfo url = registry.listTypes().stream()
            .filter(t -> "url_import".equals(t.type())).findFirst().orElseThrow();
        assertTrue(url.configSchema().stream().anyMatch(f -> "url".equals(f.key())));
    }

    @Test
    void shouldNormalizeFeishuDocIdFromDocxUrl() {
        // 无凭据时应报"缺少凭据"而非"缺少 docId"，说明 docId 已从 URL 提取成功。
        String docxUrl = "https://feishu.cn/docx/doxcn123?from=share";
        BizException ex = assertThrows(BizException.class, () -> codec().createConfig(
            "feishu", "{}", null, docxUrl, null, null));
        assertEquals(ErrorCodes.BAD_REQUEST, ex.getCode());
        assertTrue(ex.getMessage().contains("appId") || ex.getMessage().contains("appSecret"),
            "docId should be extracted from URL, so failure must be about credentials: " + ex.getMessage());
    }

    @Test
    void shouldRequireHttpUrlForUrlImport() {
        BizException ex = assertThrows(BizException.class, () -> codec().createConfig(
            "url_import", "{\"url\":\"ftp://x\"}", null, null, null, null));
        assertEquals(ErrorCodes.BAD_REQUEST, ex.getCode());
    }

    @Test
    void shouldCreateUrlImportConfig() {
        String json = codec().createConfig("url_import", "{}", null,
            "https://example.com/docs/1", null, null);
        JSONObject config = JSONUtil.parseObj(json);
        assertEquals("https://example.com/docs/1", config.getStr("url"));
    }

    @Test
    void shouldRejectSyncForUrlWithoutUrl() {
        BizException ex = assertThrows(BizException.class, () -> codec().validateSyncable(
            "url_import", "{}"));
        assertEquals(ErrorCodes.BAD_REQUEST, ex.getCode());
    }

    @Test
    void shouldRejectUnknownSourceType() {
        BizException ex = assertThrows(BizException.class, () -> codec().createConfig(
            "unknown_source", "{}", null, null, null, null));
        assertEquals(ErrorCodes.UNPROCESSABLE, ex.getCode());
    }

    @Test
    void shouldStripCredentialsInPublicConfig() {
        String publicJson = codec().toPublicConfig("feishu",
            "{\"docId\":\"d1\",\"credentialCipher\":\"v1.a.b\",\"appSecret\":\"raw\"}");
        JSONObject config = JSONUtil.parseObj(publicJson);
        assertFalse(config.containsKey("credentialCipher"));
        assertFalse(config.containsKey("appSecret"));
        assertTrue(config.getBool("hasCredentials"));
        assertEquals("d1", config.getStr("docId"));
    }

    @Test
    void shouldWhitelistExecutionConfig() {
        String execJson = codec().toExecutionConfig("feishu",
            "{\"docId\":\"d1\",\"credentialCipher\":\"v1.a.b\",\"appSecret\":\"raw\",\"foo\":\"bar\"}");
        JSONObject config = JSONUtil.parseObj(execJson);
        assertEquals("d1", config.getStr("docId"));
        assertTrue(config.containsKey("credentialCipher"));
        assertFalse(config.containsKey("appSecret"));
        assertFalse(config.containsKey("foo"));
    }
}
