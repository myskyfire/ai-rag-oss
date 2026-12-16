package com.airag.domain.model.service;

import com.airag.domain.model.dto.ModelDiscoveryItem;
import com.airag.domain.model.dto.ModelDiscoveryRequest;
import com.airag.domain.model.dto.ModelDiscoveryResult;
import cn.hutool.http.HttpRequest;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 模型列表拉取服务。
 *
 * <p>调用 OpenAI 兼容的 {@code GET {baseUrl}/models} 接口拉取远程可用模型，
 * 按模型 ID 关键字推断类型后返回给前端，用于模型配置表单的自动填充与类型过滤。</p>
 *
 * <p>安全约束：API Key 仅用于本次 HTTP 请求，不落库、不写入日志。</p>
 *
 * @author Copilot
 * @since 2026-12-12
 */
@Service
public class ModelDiscoveryService {

    private static final Logger log = LoggerFactory.getLogger(ModelDiscoveryService.class);

    private static final int TIMEOUT_MS = 15000;

    /**
     * 拉取远程模型列表。
     *
     * @param request 含 apiUrl / apiKey / 可选 modelType
     * @return 拉取结果，永不返回 null
     */
    public ModelDiscoveryResult discover(ModelDiscoveryRequest request) {
        if (request == null || request.getApiUrl() == null || request.getApiUrl().isBlank()) {
            return ModelDiscoveryResult.fail("请填写 API 地址（Base URL）");
        }
        if (request.getApiKey() == null || request.getApiKey().isBlank()) {
            return ModelDiscoveryResult.fail("请填写 API Key");
        }

        String modelsUrl = buildModelsUrl(request.getApiUrl().trim());
        // 日志只记录 URL，绝不记录 apiKey
        log.info("【模型】拉取远程模型列表 | url={}", modelsUrl);

        try {
            String body = HttpRequest.get(modelsUrl)
                    .header("Authorization", "Bearer " + request.getApiKey())
                    .header("Accept", "application/json")
                    .timeout(TIMEOUT_MS)
                    .execute()
                    .body();

            if (body == null || body.isBlank()) {
                return ModelDiscoveryResult.fail("模型服务返回空响应");
            }

            JSONObject json;
            try {
                json = JSONUtil.parseObj(body);
            } catch (Exception e) {
                // 非 JSON（常见如鉴权失败时返回 HTML 文本），截取前 200 字符提示
                String preview = body.length() > 200 ? body.substring(0, 200) : body;
                log.warn("【模型】拉取列表返回非 JSON | preview={}", preview);
                return ModelDiscoveryResult.fail("模型服务返回非 JSON 响应：" + preview);
            }

            // 兼容部分平台的错误体：{"error": {...}}
            if (json.containsKey("error")) {
                String errMsg = extractErrorMessage(json.get("error"));
                return ModelDiscoveryResult.fail("模型服务返回错误：" + errMsg);
            }

            JSONArray data = json.getJSONArray("data");
            if (data == null || data.isEmpty()) {
                return ModelDiscoveryResult.fail("模型服务未返回任何模型（data 为空）");
            }

            String filterType = normalizeFilterType(request.getModelType());
            Set<String> seen = new LinkedHashSet<>();
            List<ModelDiscoveryItem> items = new ArrayList<>();

            for (int i = 0; i < data.size(); i++) {
                Object element = data.get(i);
                if (!(element instanceof cn.hutool.json.JSONObject obj)) {
                    continue;
                }
                String id = obj.getStr("id");
                if (id == null || id.isBlank() || !seen.add(id)) {
                    continue;
                }
                String ownedBy = obj.getStr("owned_by");
                String suggestedType = inferType(id);

                if (filterType != null && !filterType.equals("all") && !filterType.equals(suggestedType)) {
                    continue;
                }
                items.add(new ModelDiscoveryItem(id, ownedBy, suggestedType));
            }

            if (items.isEmpty()) {
                return ModelDiscoveryResult.fail(filterType != null && !filterType.equals("all")
                        ? "该地址可用，但没有识别为「" + filterType + "」类型的模型"
                        : "未解析到有效的模型条目");
            }

            log.info("【模型】拉取远程模型列表成功 | url={} count={}", modelsUrl, items.size());
            return ModelDiscoveryResult.ok(items);
        } catch (cn.hutool.http.HttpException he) {
            log.warn("【模型】拉取列表 HTTP 异常 | url={} msg={}", modelsUrl, he.getMessage());
            return ModelDiscoveryResult.fail("请求模型服务失败：" + he.getMessage());
        } catch (Exception e) {
            log.warn("【模型】拉取列表异常 | url={} msg={}", modelsUrl, e.getMessage());
            return ModelDiscoveryResult.fail("拉取模型列表失败：" + e.getMessage());
        }
    }

    /**
     * 由 Base URL 构造 {@code /models} 地址。
     *
     * <p>兼容三种输入：
     * <ul>
     *   <li>{@code https://api.openai.com} → 补 {@code /v1/models}</li>
     *   <li>{@code https://api.openai.com/v1} → 补 {@code /models}</li>
     *   <li>{@code https://api.openai.com/v1/models} → 原样使用</li>
     * </ul>
     */
    static String buildModelsUrl(String baseUrl) {
        String url = baseUrl.replaceAll("/+$", "");
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.endsWith("/models")) {
            return url;
        }
        if (lower.endsWith("/v1")) {
            return url + "/models";
        }
        return url + "/v1/models";
    }

    /**
     * 推断模型类型（依据 ID 关键字，大小写不敏感）。
     */
    static String inferType(String modelId) {
        String id = modelId == null ? "" : modelId.toLowerCase(Locale.ROOT);
        if (id.contains("rerank") || id.contains("re-rank") || id.contains("bge-reranker")) {
            return "reranker";
        }
        if (id.contains("multimodal-embedding") || (id.contains("clip") && !id.contains("rerank"))) {
            return "multimodal_embedding";
        }
        if (id.contains("embedding") || id.contains("embed") || id.startsWith("bge-")
                || id.contains("text-embedding") || id.contains("gte-")) {
            return "embedding";
        }
        if (id.contains("vl") || id.contains("vision") || id.contains("omni")
                || id.contains("multimodal") || id.contains("qwen-vl")) {
            return "multimodal";
        }
        if (id.contains("ocr") || id.contains("layout") || id.contains("parse")) {
            return "file_processing";
        }
        return "llm";
    }

    private static String normalizeFilterType(String modelType) {
        if (modelType == null || modelType.isBlank()) {
            return null;
        }
        return modelType.trim().toLowerCase(Locale.ROOT);
    }

    private static String extractErrorMessage(Object error) {
        if (error == null) {
            return "未知错误";
        }
        if (error instanceof cn.hutool.json.JSONObject obj) {
            String msg = obj.getStr("message");
            return msg != null ? msg : error.toString();
        }
        return String.valueOf(error);
    }

}
