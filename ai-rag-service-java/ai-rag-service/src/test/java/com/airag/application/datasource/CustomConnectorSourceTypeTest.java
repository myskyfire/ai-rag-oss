package com.airag.application.datasource;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.application.datasource.builtin.ConfluenceConnectorDescriptor;
import com.airag.application.datasource.builtin.FeishuConnectorDescriptor;
import com.airag.application.datasource.builtin.UrlImportConnectorDescriptor;
import com.airag.application.datasource.spi.Capability;
import com.airag.application.datasource.spi.ConfigField;
import com.airag.application.datasource.spi.ConnectorDescriptor;
import com.airag.domain.datasource.dto.CreateDataSourceCommand;
import com.airag.domain.datasource.vo.DataSourceVO;
import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.infrastructure.entity.DataSourceEntity;
import com.airag.infrastructure.repository.DataSourceRepository;
import com.airag.infrastructure.repository.SourceSyncRunRepository;
import com.airag.infrastructure.repository.TaskRepository;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SourceType 开放化与扩展点回归：自定义源不需要改枚举即可建立数据源；
 * descriptor 白名单把 aclPullEnabled/docType 透传到执行面配置。
 */
@ExtendWith(MockitoExtension.class)
class CustomConnectorSourceTypeTest {

    @Mock
    private DataSourceRepository dataSourceRepository;
    @Mock
    private TaskRepository taskRepository;
    @Mock
    private SourceSyncRunRepository sourceSyncRunRepository;
    @Mock
    private KnowledgeItemDomainService knowledgeItemDomainService;

    /** 模拟外部扩展的连接器：不在内置 SourceType 枚举中。 */
    static class DemoCustomDescriptor implements ConnectorDescriptor {
        @Override
        public String type() {
            return "demo_custom";
        }

        @Override
        public String label() {
            return "演示自定义源";
        }

        @Override
        public List<ConfigField> configSchema() {
            return List.of(ConfigField.text("spaceId", "空间 ID", true, "演示必填项"));
        }

        @Override
        public Set<Capability> capabilities() {
            return Set.of(Capability.SYNCABLE);
        }

        @Override
        public JSONObject toExecutionConfig(JSONObject config) {
            JSONObject result = JSONUtil.createObj();
            if (config.getStr("spaceId") != null) {
                result.set("spaceId", config.getStr("spaceId"));
            }
            return result;
        }
    }

    private ConnectorRegistry registry() {
        return new ConnectorRegistry(List.of(
            new FeishuConnectorDescriptor(), new ConfluenceConnectorDescriptor(),
            new UrlImportConnectorDescriptor(), new DemoCustomDescriptor()));
    }

    private DataSourceUseCase service() {
        ConnectorRegistry registry = registry();
        return new DataSourceUseCase(dataSourceRepository, taskRepository, sourceSyncRunRepository,
            knowledgeItemDomainService, new DataSourceConfigCodec(registry), registry);
    }

    @Test
    void 自定义类型数据源可创建且不落枚举() {
        when(dataSourceRepository.save(any())).thenAnswer(inv -> {
            DataSourceEntity e = inv.getArgument(0);
            e.setId(77L);
            return e;
        });
        CreateDataSourceCommand command = new CreateDataSourceCommand();
        command.setSourceType("demo_custom");
        command.setSourceName("演示源");
        command.setKbId(101L);
        command.setConfigJson("{\"spaceId\":\"sp-1\"}");

        DataSourceVO vo = service().create(command);

        ArgumentCaptor<DataSourceEntity> captor = ArgumentCaptor.forClass(DataSourceEntity.class);
        verify(dataSourceRepository).save(captor.capture());
        assertEquals("demo_custom", captor.getValue().getSourceType());
        assertEquals("demo_custom", vo.getSourceType());
        assertEquals("sp-1", JSONUtil.parseObj(vo.getConfigJson()).getStr("spaceId"));
        assertTrue(registry().contains("demo_custom"));
    }

    @Test
    void 飞书执行配置透传能力开关与资源类型() {
        DataSourceConfigCodec codec = new DataSourceConfigCodec(registry());
        String execJson = codec.toExecutionConfig("feishu",
            "{\"docId\":\"d1\",\"docType\":\"wiki\",\"aclPullEnabled\":false,"
                + "\"credentialCipher\":\"v1.a.b\",\"foo\":\"bar\"}");
        JSONObject config = JSONUtil.parseObj(execJson);
        assertEquals("wiki", config.getStr("docType"));
        assertFalse(config.getBool("aclPullEnabled"));
        assertFalse(config.containsKey("foo"));
    }

    @Test
    void 飞书未配置时默认开启权限拉取且不显式写入() {
        DataSourceConfigCodec codec = new DataSourceConfigCodec(registry());
        String execJson = codec.toExecutionConfig("feishu", "{\"docId\":\"d1\"}");
        JSONObject exec = JSONUtil.parseObj(execJson);
        assertFalse(exec.containsKey("aclPullEnabled"), "未配置时不写开关，由执行面默认开启");
    }

    @Test
    void 配置工厂规范化开关与资源类型() {
        FeishuConnectorDescriptor descriptor = new FeishuConnectorDescriptor();
        JSONObject config = JSONUtil.createObj();
        JSONObject input = JSONUtil.createObj()
            .set("docId", "d1")
            .set("docType", "WIKI")
            .set("aclPullEnabled", "false");
        descriptor.normalizeConfig(config, input);
        assertEquals("wiki", config.getStr("docType"), "docType 统一小写");
        assertFalse(config.getBool("aclPullEnabled"), "字符串 false 归一化成布尔 false");
        assertEquals("boolean",
            descriptor.configSchema().stream().filter(f -> "aclPullEnabled".equals(f.key()))
                .findFirst().orElseThrow().type());
    }

    @Test
    void Confluence执行配置透传开关() {
        DataSourceConfigCodec codec = new DataSourceConfigCodec(registry());
        JSONObject exec = JSONUtil.parseObj(codec.toExecutionConfig("confluence",
            "{\"baseUrl\":\"https://wiki.example.com\",\"pageId\":\"p1\","
                + "\"aclPullEnabled\":false,\"credentialCipher\":\"v1.a.b\"}"));
        assertFalse(exec.getBool("aclPullEnabled"));
        assertEquals("p1", exec.getStr("pageId"));
    }
}
