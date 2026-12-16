package com.airag.common.identity;

import java.util.Locale;
import java.util.UUID;

/**
 * 文档稳定标识（docKey）工具。
 *
 * <p>身份与内容版本必须分开：docKey 表示"这是哪一份文档"，由业务方自带外部 ID
 * 或由服务端生成后回传；内容 hash 只表示"这份文档当前的内容是什么"，变化时不改变身份。
 * docKey 写入 {@code kb_item.source_ref}，在同一 sourceType 下唯一。</p>
 */
public final class DocumentKeys {

    /** API 推送由服务端代生成的身份前缀。 */
    public static final String SCOPE_API_PUSH = "api";

    /** 页面上传由服务端代生成的身份前缀。 */
    public static final String SCOPE_UPLOAD = "up";

    /** Confluence 页面身份前缀。 */
    public static final String SCOPE_CONFLUENCE = "cf";

    /** URL 导入身份前缀。 */
    public static final String SCOPE_URL = "url";

    private DocumentKeys() {
    }

    /** 生成服务端 docKey，例如 {@code api_7f3a...}。 */
    public static String generate(String scope) {
        String safeScope = normalize(scope).toLowerCase(Locale.ROOT);
        if (safeScope.isEmpty()) {
            safeScope = "doc";
        }
        return safeScope + "_" + UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * 规整业务方传入的外部 ID：去空白，统一长度上限。
     * 不改写大小写——外部系统可能区分大小写。
     */
    public static String normalize(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        return trimmed.length() > 255 ? trimmed.substring(0, 255) : trimmed;
    }
}
