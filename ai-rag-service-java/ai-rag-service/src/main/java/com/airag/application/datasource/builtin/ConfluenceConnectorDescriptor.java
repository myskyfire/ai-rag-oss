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
 * Confluence 页面连接器描述符（内置）。
 *
 * <p>承载原 Codec 中 confluence 分支逻辑。token 只以密文落 credentialCipher；
 * 更新时未提供新 token 则沿用旧密文。行为与改造前一致。</p>
 *
 * @author Copilot
 * @since 2026-12-18
 */
@Component
public class ConfluenceConnectorDescriptor implements ConnectorDescriptor {

    private static final String CIPHER_FIELD = "credentialCipher";
    private static final String ACL_PULL_ENABLED = "aclPullEnabled";
    private static final List<ConfigField> SCHEMA = List.of(
        ConfigField.text("baseUrl", "Confluence 站点地址", true,
            "站点根地址，如 https://wiki.example.com，用于拼接页面接口"),
        ConfigField.text("pageId", "页面 ID", true,
            "要同步的 Confluence 页面 ID，可在页面URL或“页面信息”中查看"),
        ConfigField.bool("aclPullEnabled", "同步页面权限", false,
            "默认开启：按页面读限制（含继承）生成文档 ACL，凭据无权读取限制时同步会明确失败；"
                + "设为 false 则显式回退为继承知识库可见范围"),
        ConfigField.secret("token", "访问 Token", true,
            "Confluence API Token，加密存储且不回显；更新时不填则沿用原 Token"));

    @Override
    public String type() {
        return "confluence";
    }

    @Override
    public String label() {
        return "Confluence 页面";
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
        String pageId = FeishuConnectorDescriptor.firstNonBlank(input.getStr("docId"), config.getStr("pageId"));
        if (StrUtil.isNotBlank(pageId)) {
            config.set("pageId", pageId.trim());
        }
        String baseUrl = FeishuConnectorDescriptor.firstNonBlank(input.getStr("baseUrl"), config.getStr("baseUrl"));
        if (StrUtil.isNotBlank(baseUrl)) {
            config.set("baseUrl", baseUrl.trim());
        }
        FeishuConnectorDescriptor.normalizeAclPullEnabled(config, input);
    }

    @Override
    public void validateConfig(JSONObject config) {
        if (StrUtil.isBlank(config.getStr("pageId"))) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Confluence pageId is required");
        }
    }

    @Override
    public JSONObject sealCredentials(JSONObject config, JSONObject input) {
        String token = firstNonBlank(firstNonBlank(input.getStr("token"), input.getStr("appSecret")),
            firstNonBlank(config.getStr("token"), config.getStr("appSecret")));
        config.remove("token");
        config.remove("appSecret");
        if (StrUtil.isBlank(token)) {
            if (StrUtil.isBlank(config.getStr(CIPHER_FIELD))) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "Confluence token is required");
            }
            return config;
        }
        config.set(CIPHER_FIELD, CredentialSealer.seal(JSONUtil.createObj().set("token", token.trim())));
        return config;
    }

    @Override
    public JSONObject toExecutionConfig(JSONObject config) {
        JSONObject result = JSONUtil.createObj();
        copyIfPresent(config, result, "pageId");
        copyIfPresent(config, result, "baseUrl");
        if (config.containsKey(ACL_PULL_ENABLED) && config.get(ACL_PULL_ENABLED) != null) {
            result.set(ACL_PULL_ENABLED, config.getBool(ACL_PULL_ENABLED, true));
        }
        copyIfPresent(config, result, CIPHER_FIELD);
        return result;
    }

    private static void copyIfPresent(JSONObject source, JSONObject target, String field) {
        String value = source.getStr(field);
        if (StrUtil.isNotBlank(value)) {
            target.set(field, value);
        }
    }

    private static String firstNonBlank(String first, String second) {
        return FeishuConnectorDescriptor.firstNonBlank(first, second);
    }
}
