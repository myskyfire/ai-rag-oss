package com.airag.application.datasource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.application.datasource.spi.Capability;
import com.airag.application.datasource.spi.ConnectorDescriptor;
import com.airag.application.datasource.spi.ConfigField;
import com.airag.common.exception.BizException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 连接器注册表单测：发现、大小写不敏感、能力查询、元信息、配置校验、脱敏。 */
class ConnectorRegistryTest {

    static class FakeFeishuDescriptor implements ConnectorDescriptor {
        @Override
        public String type() {
            return "feishu";
        }

        @Override
        public String label() {
            return "飞书文档";
        }

        @Override
        public List<ConfigField> configSchema() {
            return List.of(
                    ConfigField.secret("appSecret", "应用密钥", true, "飞书应用的 App Secret"),
                    ConfigField.text("docId", "文档 ID", true, "要同步的飞书文档 token"));
        }

        @Override
        public Set<Capability> capabilities() {
            return Set.of(Capability.SYNCABLE, Capability.INCREMENTAL, Capability.ACL, Capability.DELETE_RECONCILE);
        }

        @Override
        public JSONObject toExecutionConfig(JSONObject config) {
            JSONObject result = JSONUtil.createObj();
            result.set("docId", config.getStr("docId"));
            result.set("credentialCipher", config.getStr("credentialCipher"));
            return result;
        }
    }

    static class FakeUrlDescriptor implements ConnectorDescriptor {
        @Override
        public String type() {
            return "url_import";
        }

        @Override
        public String label() {
            return "URL 导入";
        }

        @Override
        public List<ConfigField> configSchema() {
            return List.of(ConfigField.url("url", "网页地址", true, "要导入的公开网页 URL"));
        }

        @Override
        public Set<Capability> capabilities() {
            return Set.of(Capability.SYNCABLE);
        }

        @Override
        public JSONObject toExecutionConfig(JSONObject config) {
            JSONObject result = JSONUtil.createObj();
            result.set("url", config.getStr("url"));
            return result;
        }
    }

    private ConnectorRegistry registry() {
        return new ConnectorRegistry(List.of(new FakeFeishuDescriptor(), new FakeUrlDescriptor()));
    }

    @Test
    void discoversDescriptorsAndLookupIsCaseInsensitive() {
        ConnectorRegistry registry = registry();
        assertNotNull(registry.get("feishu"));
        assertNotNull(registry.get("FEISHU"));
        assertEquals(registry.get("feishu"), registry.get("Feishu"));
        assertFalse(registry.contains("not-exist"));
    }

    @Test
    void capabilityQueryReflectsDescriptorDeclaration() {
        ConnectorRegistry registry = registry();
        assertTrue(registry.hasCapability("feishu", Capability.ACL));
        assertTrue(registry.hasCapability("feishu", Capability.INCREMENTAL));
        assertFalse(registry.hasCapability("url_import", Capability.ACL));
        assertFalse(registry.hasCapability("not-exist", Capability.SYNCABLE));
    }

    @Test
    void listTypesCarriesSchemaAndCapabilitiesForDynamicForm() {
        ConnectorRegistry.ConnectorTypeInfo feishu = registry().listTypes().stream()
                .filter(t -> "feishu".equals(t.type()))
                .findFirst().orElseThrow();
        assertEquals("飞书文档", feishu.label());
        assertEquals(2, feishu.configSchema().size());
        assertTrue(feishu.capabilities().contains("acl"));
        assertEquals("spring", feishu.source());
    }

    @Test
    void validateConfigEnforcesRequiredFieldsButAllowsSealedCredentials() {
        ConnectorDescriptor feishu = registry().get("feishu");
        JSONObject missing = JSONUtil.createObj().set("docId", "doc-1");
        assertThrows(BizException.class, () -> feishu.validateConfig(missing),
                "缺 appSecret 且无密文时应校验失败");

        JSONObject sealed = JSONUtil.createObj().set("docId", "doc-1").set("credentialCipher", "cipher");
        feishu.validateConfig(sealed);
    }

    @Test
    void toPublicConfigStripsSecretsAndMarksPresence() {
        ConnectorDescriptor feishu = registry().get("feishu");
        JSONObject config = JSONUtil.createObj()
                .set("docId", "doc-1")
                .set("credentialCipher", "cipher")
                .set("appSecret", "plain-secret");
        JSONObject publicConfig = feishu.toPublicConfig(config);
        assertFalse(publicConfig.containsKey("credentialCipher"));
        assertFalse(publicConfig.containsKey("appSecret"));
        assertTrue(publicConfig.getBool("hasCredentials"));
        assertEquals("doc-1", publicConfig.getStr("docId"));
        assertEquals("cipher", config.getStr("credentialCipher"), "脱敏不应修改原配置");
    }
}
