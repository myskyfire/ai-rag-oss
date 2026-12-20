package com.airag.application.datasource;

import com.airag.application.datasource.spi.Capability;
import com.airag.application.datasource.spi.ConnectorDescriptor;
import com.airag.application.datasource.spi.ConfigField;
import com.airag.extension.ExtensionRegistry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 数据源连接器注册表——控制面唯一入口。
 *
 * <p>发现逻辑委托通用 {@link ExtensionRegistry}（Spring Bean + SPI），本类只做：
 * ① 管理端类型/表单元信息的聚合；② 能力查询；③ 诊断快照。</p>
 *
 * <p>新增数据源路径：实现 {@link ConnectorDescriptor} 并给出 type，
 * 工程内加 {@code @Component} 或打成 jar 用 SPI 声明即可，主线零改动。</p>
 *
 * @author Copilot
 * @since 2026-12-18
 */
@Component
public class ConnectorRegistry {

    private final ExtensionRegistry<ConnectorDescriptor> registry;

    public ConnectorRegistry(List<ConnectorDescriptor> beans) {
        this.registry = new ExtensionRegistry<>(ConnectorDescriptor.class, beans);
    }

    public ConnectorDescriptor get(String type) {
        return registry.get(type);
    }

    public boolean contains(String type) {
        return registry.contains(type);
    }

    public boolean hasCapability(String type, Capability capability) {
        ConnectorDescriptor descriptor = get(type);
        return descriptor != null && descriptor.capabilities().contains(capability);
    }

    /** 管理端数据源类型下拉：type → 名称 / 表单 schema / 能力 / 来源。 */
    public List<ConnectorTypeInfo> listTypes() {
        List<ConnectorTypeInfo> result = new ArrayList<>();
        for (String type : registry.types()) {
            ConnectorDescriptor d = registry.get(type);
            if (d == null) {
                continue;
            }
            List<String> codes = new ArrayList<>();
            for (Capability c : d.capabilities()) {
                codes.add(c.getCode());
            }
            result.add(new ConnectorTypeInfo(type, d.label(), d.configSchema(), codes, registry.sourceOf(type)));
        }
        return result;
    }

    /** 诊断快照：type → 实现类 + 来源。 */
    public Map<String, String> describeExtensions() {
        Map<String, String> describe = registry.describe();
        return new LinkedHashMap<>(describe);
    }

    /** 管理页展示的连接器类型元信息。 */
    public record ConnectorTypeInfo(
            String type,
            String label,
            List<ConfigField> configSchema,
            List<String> capabilities,
            String source) {
    }
}
