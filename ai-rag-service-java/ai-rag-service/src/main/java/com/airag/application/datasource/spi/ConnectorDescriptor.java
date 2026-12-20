package com.airag.application.datasource.spi;

import cn.hutool.json.JSONObject;
import com.airag.extension.ExtensionPoint;
import java.util.List;
import java.util.Set;

/**
 * 数据源连接器扩展点（L2）——控制面的统一契约。
 *
 * <p>每个源实现本接口并给出唯一 {@link #type()}，即可被 {@code ConnectorRegistry} 自动发现。
 * 描述四类元信息：类型标识、配置 Schema、能力声明，以及把"配置校验/凭据加密/脱敏/执行配置"
 * 从 {@code DataSourceConfigCodec} 的 if/else 中下沉到连接器自身。</p>
 *
 * <p>发现顺序由通用 {@link com.airag.extension.ExtensionRegistry} 处理：
 * 工程内 {@code @Component} 优先，外部 jar 用 SPI 声明（零改主线）。</p>
 *
 * <p>执行面（Python）用同一个 type 字符串对齐，不共享枚举——加源只改注册表，不改公共枚举。</p>
 *
 * @author Copilot
 * @since 2026-12-18
 */
public interface ConnectorDescriptor extends ExtensionPoint {

    /** 管理页下拉展示名，如"飞书文档"。 */
    String label();

    /** 配置字段 schema，驱动前端动态表单 + 后端必填校验。 */
    List<ConfigField> configSchema();

    /** 能力声明，决定同步链路哪些步骤可用。 */
    Set<Capability> capabilities();

    /**
     * 输入规范化：在校验之前，把对外 API 的扁平入参合并进 config，并做源特有的规范化
     * （如飞书从 Docx URL 提取 docId、URL 源校验 http/https）。默认仅做非空字段覆盖。
     *
     * <p>input 中的明文凭据（appId/appSecret/token）不在此处写入 config，交给
     * {@link #sealCredentials(JSONObject, JSONObject)} 统一加密。</p>
     */
    default void normalizeConfig(JSONObject config, JSONObject input) {
        for (String key : input.keySet()) {
            String value = input.getStr(key);
            if (value != null && !value.isBlank()) {
                config.set(key, value);
            }
        }
    }

    /**
     * 校验配置合法性（必填项、URL 格式、凭据齐全等）。
     * 校验失败抛 {@code BizException(BAD_REQUEST, ...)}。
     */
    default void validateConfig(JSONObject config) {
        for (ConfigField field : configSchema()) {
            if (field.required() && (config.getStr(field.key()) == null || config.getStr(field.key()).isBlank())) {
                // 凭据字段允许以密文形式存在，不在此处按明文校验
                if (!"secret".equals(field.type()) || !config.containsKey("credentialCipher")) {
                    throw new com.airag.common.exception.BizException(
                            com.airag.common.constant.ErrorCodes.BAD_REQUEST,
                            "Missing required config field: " + field.key());
                }
            }
        }
    }

    /**
     * 加密凭据到 config。默认无操作（无凭据的源如 URL 导入直接沿用）。
     * 实现方把明文凭据（appSecret/token）转成 credentialCipher 密文，并从明文 config 中移除。
     */
    default JSONObject sealCredentials(JSONObject config, JSONObject input) {
        return config;
    }

    /**
     * 输出给前端的脱敏配置：移除 credentialCipher/明文凭据，保留 hasCredentials 标记。
     */
    default JSONObject toPublicConfig(JSONObject config) {
        JSONObject result = new JSONObject(config);
        boolean hasCredentials = result.containsKey("credentialCipher");
        result.remove("credentialCipher");
        result.remove("appSecret");
        result.remove("appId");
        result.remove("token");
        if (hasCredentials) {
            result.set("hasCredentials", true);
        }
        return result;
    }

    /**
     * 构造发给执行面（Python Worker）的最小配置：只保留拉取所需字段与凭据密文。
     * 实现方按源需要的字段白名单裁剪，避免把整份 config 透传。
     */
    JSONObject toExecutionConfig(JSONObject config);
}
