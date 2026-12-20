package com.airag.application.datasource.builtin;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.application.datasource.spi.Capability;
import com.airag.application.datasource.spi.ConfigField;
import com.airag.application.datasource.spi.ConnectorDescriptor;
import com.airag.application.datasource.spi.CredentialSealer;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 飞书文档连接器描述符（内置）。
 *
 * <p>承载原 {@code DataSourceConfigCodec} 中 feishu 分支的规范化/校验/加密/脱敏逻辑，
 * 行为与改造前完全一致：docId 可从 Docx URL 提取；appId/appSecret 信封加密落
 * credentialCipher；对外输出移除明文凭据。</p>
 *
 * @author Copilot
 * @since 2026-12-18
 */
@Component
public class FeishuConnectorDescriptor implements ConnectorDescriptor {

    private static final String CIPHER_FIELD = "credentialCipher";
    private static final List<ConfigField> SCHEMA = List.of(
        ConfigField.text("docId", "飞书文档 ID 或 Docx 链接", true,
            "要同步的飞书文档标识，可粘贴文档链接，系统自动提取文档 ID"),
        ConfigField.text("docUrl", "文档访问链接", false,
            "可选，用于回跳源文档；留空时以文档 ID 为准"),
        ConfigField.secret("appId", "应用 App ID", true,
            "飞书自建应用的 App ID，仅用于服务端拉取，加密存储且不回显"),
        ConfigField.secret("appSecret", "应用 App Secret", true,
            "飞书自建应用的 App Secret，加密存储且不回显"));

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
        return SCHEMA;
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(Capability.SYNCABLE, Capability.ACL, Capability.DELETE_RECONCILE);
    }

    @Override
    public void normalizeConfig(JSONObject config, JSONObject input) {
        String token = firstNonBlank(input.getStr("docId"), config.getStr("docId"));
        token = extractDocId(firstNonBlank(token, firstNonBlank(input.getStr("docUrl"), config.getStr("docUrl"))));
        if (StrUtil.isNotBlank(token)) {
            config.set("docId", token);
        }
        String docUrl = firstNonBlank(input.getStr("docUrl"), config.getStr("docUrl"));
        if (StrUtil.isNotBlank(docUrl)) {
            config.set("docUrl", docUrl);
        }
    }

    @Override
    public void validateConfig(JSONObject config) {
        if (StrUtil.isBlank(config.getStr("docId"))) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Feishu docId or Docx URL is required");
        }
    }

    @Override
    public JSONObject sealCredentials(JSONObject config, JSONObject input) {
        String appId = input.getStr("appId");
        String appSecret = input.getStr("appSecret");
        if (StrUtil.isBlank(appId) && StrUtil.isBlank(appSecret)) {
            // 更新场景：未重新提供凭据时，沿用已保存的密文。
            if (StrUtil.isBlank(config.getStr(CIPHER_FIELD))) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "Feishu appId and appSecret are required");
            }
            return config;
        }
        if (StrUtil.isBlank(appId) || StrUtil.isBlank(appSecret)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Feishu appId and appSecret must be provided together");
        }
        config.set(CIPHER_FIELD, CredentialSealer.seal(
            JSONUtil.createObj().set("appId", appId.trim()).set("appSecret", appSecret)));
        return config;
    }

    @Override
    public JSONObject toExecutionConfig(JSONObject config) {
        JSONObject result = JSONUtil.createObj();
        copyIfPresent(config, result, "docId");
        copyIfPresent(config, result, "docUrl");
        copyIfPresent(config, result, CIPHER_FIELD);
        return result;
    }

    private static void copyIfPresent(JSONObject source, JSONObject target, String field) {
        String value = source.getStr(field);
        if (StrUtil.isNotBlank(value)) {
            target.set(field, value);
        }
    }

    static String firstNonBlank(String first, String second) {
        return StrUtil.isNotBlank(first) ? first.trim() : (second == null ? "" : second.trim());
    }

    private static String extractDocId(String value) {
        if (StrUtil.isBlank(value)) {
            return "";
        }
        String trimmed = value.trim();
        int marker = trimmed.indexOf("/docx/");
        if (marker >= 0) {
            String suffix = trimmed.substring(marker + 6);
            int end = suffix.indexOf('?');
            return (end >= 0 ? suffix.substring(0, end) : suffix).trim();
        }
        return trimmed.contains("://") ? "" : trimmed;
    }
}
