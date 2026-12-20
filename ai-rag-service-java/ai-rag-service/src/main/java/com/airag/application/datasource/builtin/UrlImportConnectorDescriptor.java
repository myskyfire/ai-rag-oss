package com.airag.application.datasource.builtin;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.application.datasource.spi.Capability;
import com.airag.application.datasource.spi.ConfigField;
import com.airag.application.datasource.spi.ConnectorDescriptor;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * URL 网页导入连接器描述符（内置）。
 *
 * <p>无凭据；仅做 http/https 地址校验。与 Python 侧 WebUrlConnectorAdapter 能力声明一致
 * （仅 SYNCABLE，不含 ACL/删除对账）。</p>
 *
 * @author Copilot
 * @since 2026-12-18
 */
@Component
public class UrlImportConnectorDescriptor implements ConnectorDescriptor {

    private static final List<ConfigField> SCHEMA = List.of(
        ConfigField.url("url", "网页地址", true,
            "要抓取的网页地址，仅支持 http/https；系统将抓取正文入库"),
        ConfigField.select("linkPolicy", "链接处理策略", false, List.of("ignore", "follow", "record"),
            "抓取到页面内链接时的处理方式：忽略/跟随/仅记录，默认忽略"));

    @Override
    public String type() {
        return "url_import";
    }

    @Override
    public String label() {
        return "网页 URL";
    }

    @Override
    public List<ConfigField> configSchema() {
        return SCHEMA;
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(Capability.SYNCABLE);
    }

    @Override
    public void normalizeConfig(JSONObject config, JSONObject input) {
        String url = FeishuConnectorDescriptor.firstNonBlank(input.getStr("docUrl"), config.getStr("url"));
        if (StrUtil.isNotBlank(url)) {
            config.set("url", requireHttpUrl(url));
        }
        String linkPolicy = FeishuConnectorDescriptor.firstNonBlank(input.getStr("linkPolicy"), config.getStr("linkPolicy"));
        if (StrUtil.isNotBlank(linkPolicy)) {
            config.set("linkPolicy", linkPolicy);
        }
    }

    @Override
    public void validateConfig(JSONObject config) {
        requireHttpUrl(config.getStr("url"));
    }

    @Override
    public JSONObject toExecutionConfig(JSONObject config) {
        JSONObject result = JSONUtil.createObj();
        String url = config.getStr("url");
        if (StrUtil.isNotBlank(url)) {
            result.set("url", url);
        }
        String linkPolicy = config.getStr("linkPolicy");
        if (StrUtil.isNotBlank(linkPolicy)) {
            result.set("linkPolicy", linkPolicy);
        }
        String allowPrivate = config.getStr("allowPrivateHosts");
        if (StrUtil.isNotBlank(allowPrivate)) {
            result.set("allowPrivateHosts", allowPrivate);
        }
        return result;
    }

    private static String requireHttpUrl(String value) {
        String url = StrUtil.isBlank(value) ? "" : value.trim();
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "url must be http/https");
        }
        return url;
    }
}
