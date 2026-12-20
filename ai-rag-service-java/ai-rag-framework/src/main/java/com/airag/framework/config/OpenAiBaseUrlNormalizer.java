package com.airag.framework.config;

/**
 * OpenAI 兼容接口 baseUrl 规范化工具。
 *
 * <p><b>语义（适配 openai-java 4.101.0 / Spring AI 2.1.0）：</b>{@code baseUrl} 被视为
 * <b>完整前缀</b>，SDK 只在其后拼 {@code /chat/completions}、{@code /embeddings} 等，
 * <b>不会</b>自行补 {@code /v1}（其默认 baseUrl 就是 {@code https://api.openai.com/v1}）。
 * 因此用户填写的 {@code /v1} 必须<b>保留</b>，剥掉会导致请求打到
 * {@code /chat/completions} 而返回 404。</p>
 *
 * <p>本工具只做两类确定性处理，避免误伤自定义网关：</p>
 * <ul>
 *   <li>去尾部斜杠；</li>
 *   <li>若填了完整端点后缀（{@code /chat/completions}、{@code /embeddings}、
 *       {@code /rerank}），剥掉这些后缀，保留其前的 {@code /v1} 前缀；</li>
 *   <li>历史多填的 {@code /v1/v1} 归一为单个 {@code /v1}。</li>
 * </ul>
 *
 * <p>示例：</p>
 * <ul>
 *   <li>{@code https://api.openai.com} → 原样返回（由 SDK 补默认 /v1 行为之外的路径）</li>
 *   <li>{@code https://api.openai.com/v1} → 原样返回</li>
 *   <li>{@code .../compatible-mode/v1} → 原样返回</li>
 *   <li>{@code .../compatible-mode/v1/chat/completions} → {@code .../compatible-mode/v1}</li>
 *   <li>{@code .../compatible-mode/v1/v1} → {@code .../compatible-mode/v1}</li>
 * </ul>
 */
public final class OpenAiBaseUrlNormalizer {

    private static final String V1_SUFFIX = "/v1";
    private static final String CHAT_COMPLETIONS_SUFFIX = "/chat/completions";
    private static final String EMBEDDINGS_SUFFIX = "/embeddings";
    private static final String RERANK_SUFFIX = "/rerank";
    private static final String DOUBLE_V1_SUFFIX = "/v1/v1";

    private OpenAiBaseUrlNormalizer() {
    }

    /**
     * 规范化 baseUrl：去尾部斜杠、剥离用户误填的完整端点后缀，并归一重复 /v1。
     *
     * <p>注意：{@code /v1} 必须保留——openai-java 4.x 把 baseUrl 当作完整前缀，
     * 不会自行补 v1。剥掉 v1 会导致请求打到 {host}/chat/completions 而 404。</p>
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
        // 剥掉用户误填的完整端点后缀；SDK 会自行拼这些路径，但不会拼 /v1。
        url = stripIfEndsWith(url, CHAT_COMPLETIONS_SUFFIX);
        url = stripIfEndsWith(url, EMBEDDINGS_SUFFIX);
        url = stripIfEndsWith(url, RERANK_SUFFIX);
        // 历史多填的 /v1/v1 归一为单个 /v1（保留 v1，不剥离）。
        if (url.endsWith(DOUBLE_V1_SUFFIX)) {
            url = url.substring(0, url.length() - V1_SUFFIX.length());
        }
        return url;
    }

    private static String stripIfEndsWith(String value, String suffix) {
        if (value.endsWith(suffix) && value.length() > suffix.length()) {
            return value.substring(0, value.length() - suffix.length());
        }
        return value;
    }
}
