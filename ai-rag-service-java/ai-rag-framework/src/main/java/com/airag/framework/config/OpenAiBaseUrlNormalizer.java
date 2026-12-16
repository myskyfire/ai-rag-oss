package com.airag.framework.config;

/**
 * OpenAI 兼容接口 baseUrl 规范化工具。
 *
 * <p>Spring AI 的 {@code OpenAiApi.Builder} 默认把 {@code /v1/chat/completions}、
 * {@code /v1/embeddings} 追加到 baseUrl 之后。若用户填写的 api_url 已经带了
 * {@code /v1}（或完整的 completions 路径），会出现 {@code /v1/v1/chat/completions}
 * 这类重复路径，导致上游返回 404。本工具在构建客户端前统一剥离这些后缀，
 * 只保留「协议 + 主机 + 自定义路径前缀」。</p>
 *
 * <p>示例：</p>
 * <ul>
 *   <li>{@code https://api.openai.com} → 原样返回</li>
 *   <li>{@code https://api.openai.com/} → {@code https://api.openai.com}</li>
 *   <li>{@code https://api.openai.com/v1} → {@code https://api.openai.com}</li>
 *   <li>{@code .../compatible-mode/v1} → {@code .../compatible-mode}</li>
 *   <li>{@code .../v1/chat/completions} → 去掉 completions 与 /v1</li>
 * </ul>
 *
 * <p>注意：只处理 URL 路径结尾，保留 query/fragment 之前的路径部分；
 * 对非标准端点不猜测，仅做确定性的后缀剥离，避免误伤自定义网关。</p>
 */
public final class OpenAiBaseUrlNormalizer {

    private static final String V1_SUFFIX = "/v1";
    private static final String CHAT_COMPLETIONS_SUFFIX = "/chat/completions";
    private static final String EMBEDDINGS_SUFFIX = "/embeddings";
    private static final String RERANK_SUFFIX = "/rerank";

    private OpenAiBaseUrlNormalizer() {
    }

    /**
     * 规范化 baseUrl：去尾部斜杠，并剥离 Spring AI 会自行追加的路径后缀。
     *
     * @param apiUrl 用户配置的 apiUrl
     * @return 规范化后的 baseUrl；输入为 null/空白时原样返回
     */
    public static String normalize(String apiUrl) {
        if (apiUrl == null || apiUrl.isBlank()) {
            return apiUrl;
        }
        String url = apiUrl.trim();
        // 去掉尾部斜杠（保留协议里的 //）
        while (url.length() > 0 && url.endsWith("/") && !url.endsWith("://")) {
            url = url.substring(0, url.length() - 1);
        }
        // Spring AI 会自行拼 /v1/chat/completions、/v1/embeddings 等，
        // 这里只剥离用户可能多填的确定性后缀。
        url = stripIfEndsWith(url, CHAT_COMPLETIONS_SUFFIX);
        url = stripIfEndsWith(url, EMBEDDINGS_SUFFIX);
        url = stripIfEndsWith(url, RERANK_SUFFIX);
        url = stripIfEndsWith(url, V1_SUFFIX);
        return url;
    }

    private static String stripIfEndsWith(String value, String suffix) {
        if (value.endsWith(suffix) && value.length() > suffix.length()) {
            return value.substring(0, value.length() - suffix.length());
        }
        return value;
    }
}
