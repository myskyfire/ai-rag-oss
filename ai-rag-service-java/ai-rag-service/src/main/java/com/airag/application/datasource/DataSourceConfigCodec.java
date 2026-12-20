package com.airag.application.datasource;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.application.datasource.spi.Capability;
import com.airag.application.datasource.spi.ConnectorDescriptor;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import org.springframework.stereotype.Component;

/**
 * 数据源配置薄壳（P2 改造）。
 *
 * <p>原实现把 feishu/confluence/url_import 的规范化、校验、加密、脱敏写成 if/else；
 * 现在这些逻辑下沉到各 {@link ConnectorDescriptor}，本类只负责：</p>
 * <ol>
 *   <li>JSON 解析；</li>
 *   <li>按 sourceType 从 {@link ConnectorRegistry} 取 descriptor；</li>
 *   <li>编排 normalize → seal → validate，以及 public/execution 委托。</li>
 * </ol>
 *
 * <p>加新源只需实现 descriptor 并注册，本类与 {@code DataSourceUseCase} 零改动。</p>
 *
 * @author Copilot
 * @since 2026-06-24（P2 改造 2026-12-18）
 */
@Component
public class DataSourceConfigCodec {

    private final ConnectorRegistry registry;

    public DataSourceConfigCodec(ConnectorRegistry registry) {
        this.registry = registry;
    }

    public String createConfig(String sourceType, String configJson, String docId, String docUrl,
                               String appId, String appSecret) {
        ConnectorDescriptor descriptor = requireDescriptor(sourceType);
        JSONObject config = parse(configJson);
        JSONObject input = buildInput(docId, docUrl, null, null, appId, appSecret, null);
        descriptor.normalizeConfig(config, input);
        descriptor.sealCredentials(config, input);
        descriptor.validateConfig(config);
        return config.toString();
    }

    public String updateConfig(String sourceType, String existingConfigJson, String configJson,
                               String docId, String docUrl, String appId, String appSecret) {
        ConnectorDescriptor descriptor = requireDescriptor(sourceType);
        JSONObject config = parse(existingConfigJson);
        if (StrUtil.isNotBlank(configJson)) {
            config.putAll(parse(configJson));
        }
        JSONObject input = buildInput(docId, docUrl, null, null, appId, appSecret, null);
        descriptor.normalizeConfig(config, input);
        descriptor.sealCredentials(config, input);
        descriptor.validateConfig(config);
        return config.toString();
    }

    public void validateSyncable(String sourceType, String configJson) {
        ConnectorDescriptor descriptor = requireDescriptor(sourceType);
        if (!descriptor.capabilities().contains(Capability.SYNCABLE)) {
            throw new BizException(ErrorCodes.UNPROCESSABLE,
                "Source type " + sourceType + " does not support sync");
        }
        descriptor.validateConfig(parse(configJson));
    }

    public String toPublicConfig(String sourceType, String configJson) {
        ConnectorDescriptor descriptor = registry.contains(sourceType)
            ? registry.get(sourceType) : null;
        JSONObject config = parse(configJson);
        if (descriptor == null) {
            // 未知/历史类型：沿用通用脱敏，保持向后兼容。
            boolean hasCredentials = config.containsKey("credentialCipher");
            config.remove("credentialCipher");
            config.remove("appSecret");
            config.remove("appId");
            config.remove("token");
            if (hasCredentials) {
                config.set("hasCredentials", true);
            }
            return config.toString();
        }
        return descriptor.toPublicConfig(config).toString();
    }

    public String toPublicConfig(String configJson) {
        return toPublicConfig(null, configJson);
    }

    /** 构造发给执行面的最小连接器配置；由 descriptor 白名单裁剪。 */
    public String toExecutionConfig(String sourceType, String configJson) {
        ConnectorDescriptor descriptor = requireDescriptor(sourceType);
        return descriptor.toExecutionConfig(parse(configJson)).toString();
    }

    /** 兼容旧调用：无 sourceType 时使用通用白名单，避免破坏非连接器调用方。 */
    public String toExecutionConfig(String configJson) {
        JSONObject config = parse(configJson);
        JSONObject result = JSONUtil.createObj();
        for (String field : new String[]{"docId", "docUrl", "pageId", "baseUrl", "url", "linkPolicy",
            "allowPrivateHosts", "credentialCipher"}) {
            String value = config.getStr(field);
            if (StrUtil.isNotBlank(value)) {
                result.set(field, value);
            }
        }
        return result.toString();
    }

    private ConnectorDescriptor requireDescriptor(String sourceType) {
        if (StrUtil.isBlank(sourceType) || !registry.contains(sourceType)) {
            throw new BizException(ErrorCodes.UNPROCESSABLE,
                "Unsupported data source type: " + sourceType);
        }
        return registry.get(sourceType);
    }

    /** 把对外 API 的扁平参数装配成 input（供 descriptor.normalize/seal 消费）。 */
    public static JSONObject buildInput(String docId, String docUrl, String pageId, String baseUrl,
                                        String appId, String appSecret, String token) {
        JSONObject input = JSONUtil.createObj();
        putIfNotBlank(input, "docId", docId);
        putIfNotBlank(input, "docUrl", docUrl);
        putIfNotBlank(input, "pageId", pageId);
        putIfNotBlank(input, "baseUrl", baseUrl);
        putIfNotBlank(input, "appId", appId);
        putIfNotBlank(input, "appSecret", appSecret);
        putIfNotBlank(input, "token", token);
        return input;
    }

    private static void putIfNotBlank(JSONObject target, String key, String value) {
        if (StrUtil.isNotBlank(value)) {
            target.set(key, value);
        }
    }

    private static JSONObject parse(String value) {
        if (StrUtil.isBlank(value)) {
            return JSONUtil.createObj();
        }
        try {
            return JSONUtil.parseObj(value);
        } catch (Exception e) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "configJson must be a JSON object");
        }
    }
}
