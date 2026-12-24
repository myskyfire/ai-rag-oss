package com.airag.application.datasource.builtin;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.application.datasource.spi.Capability;
import com.airag.application.datasource.spi.ConfigField;
import com.airag.application.datasource.spi.ConnectorDescriptor;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * API 推送连接器描述符（内置）。
 *
 * <p>推送型数据源：外部系统通过 {@code POST /rag/api-push/{sourceId}/items} 主动写入条目，
 * 平台不主动拉取，因此不声明任何拉取类能力（如 SYNCABLE）。无配置字段与凭据：
 * 数据源本身只作为推送入口与批次归属载体，身份校验由 API Key 独立完成。</p>
 *
 * <p>此前缺少本描述符导致 {@code POST /rag/data-sources} 创建 {@code api_push} 数据源被
 * {@code DataSourceConfigCodec} 拒绝（Unsupported data source type），推送链路没有合规入口。</p>
 *
 * @author Copilot
 * @since 2026-12-24
 */
@Component
public class ApiPushConnectorDescriptor implements ConnectorDescriptor {

    private static final List<ConfigField> SCHEMA = List.of();

    @Override
    public String type() {
        return "api_push";
    }

    @Override
    public String label() {
        return "API 推送";
    }

    @Override
    public List<ConfigField> configSchema() {
        return SCHEMA;
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of();
    }

    @Override
    public JSONObject toExecutionConfig(JSONObject config) {
        return JSONUtil.createObj();
    }
}
