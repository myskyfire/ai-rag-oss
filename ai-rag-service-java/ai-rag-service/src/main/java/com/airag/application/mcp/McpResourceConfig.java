package com.airag.application.mcp;

import com.airag.application.faq.FaqUseCase;
import com.airag.application.item.KnowledgeItemQueryUseCase;
import com.airag.application.item.KnowledgeItemWriteUseCase;
import com.airag.application.kb.KnowledgeBaseQueryUseCase;
import com.airag.application.search.SearchUseCase;
import com.airag.common.response.PageVO;
import com.airag.domain.faq.vo.ItemChunkVO;
import com.airag.domain.item.dto.CreateKnowledgeItemCommand;
import com.airag.domain.item.vo.AsyncOperationResultVO;
import com.airag.domain.item.vo.KnowledgeItemDetailVO;
import com.airag.domain.kb.vo.KnowledgeBaseDetailVO;
import com.airag.domain.kb.vo.KnowledgeBaseSummaryVO;
import com.airag.domain.search.dto.SearchRequest;
import com.airag.domain.search.vo.SearchResponse;
import com.airag.infrastructure.entity.ApiKeyScope;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MCP Resource 注册配置 — 全部使用 ResourceTemplate。
 *
 * <p>Codex agent 通过 {@code read_mcp_resource} 调用 RAG 接口，所有 6 个对外接口
 * 均以 ResourceTemplate 方式注册，兼容 URI 中同时包含路径变量（{@code {itemId}}/{@code {kbId}}）
 * 和查询参数（{@code ?keyword=...}）。</p>
 *
 * <p>设计依据：MCP 2024-11-05 规范 §3.2 Resources</p>
 *
 * @author Copilot
 * @since 2026-07-20
 */
@Configuration
public class McpResourceConfig {

    private static final String MIME_JSON = "application/json";

    @Bean
    public List<McpServerFeatures.SyncResourceTemplateSpecification> ragResourceTemplates(
            SearchUseCase searchUseCase,
            KnowledgeItemQueryUseCase knowledgeItemQueryUseCase,
            KnowledgeItemWriteUseCase knowledgeItemWriteUseCase,
            FaqUseCase faqUseCase,
            KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase,
            ApiKeyCapabilityGuard capabilityGuard) {

        List<McpServerFeatures.SyncResourceTemplateSpecification> templates = new ArrayList<>();

        // ---- ragSearch ----
        templates.add(new McpServerFeatures.SyncResourceTemplateSpecification(
            McpSchema.ResourceTemplate.builder()
                .uriTemplate("rag://search{?*}")
                .name("rag-search")
                .description("RAG 语义检索。query/kbCodes/kbIds 必填（kbCodes 与 kbIds 至少传一个），可选 topK/searchMode/needRerank 等。"
                    + " 示例: rag://search?query=如何配置网络&topK=5")
                .mimeType(MIME_JSON)
                .build(),
            (McpSyncServerExchange ex, McpSchema.ReadResourceRequest req) -> {
                capabilityGuard.require(ApiKeyScope.CAP_RETRIEVE);
                Map<String, String> p = queryParams(req.uri());
                require(p, "query");
                // kbCodes 或 kbIds 至少传一个，禁止全知识库搜索
                if (isBlank(p.get("kbCodes")) && isBlank(p.get("kbIds"))) {
                    throw new IllegalArgumentException("kbCodes 或 kbIds 至少传一个，不支持全知识库搜索");
                }
                SearchResponse resp = searchUseCase.search(buildSearchRequest(p));
                return jsonContent(req.uri(), Map.of("hits", resp.getHits(), "total", resp.getTotal(), "query", resp.getQuery()));
            }
        ));

        // ---- ragGetItem ----
        templates.add(new McpServerFeatures.SyncResourceTemplateSpecification(
            McpSchema.ResourceTemplate.builder()
                .uriTemplate("rag://items/{itemId}{?*}")
                .name("rag-get-item")
                .description("按 ID 获取知识对象详情。{itemId} 为 Snowflake 19 位字符串。"
                    + " 示例: rag://items/2077775792980877314")
                .mimeType(MIME_JSON)
                .build(),
            (McpSyncServerExchange ex, McpSchema.ReadResourceRequest req) -> {
                capabilityGuard.require(ApiKeyScope.CAP_READ_ITEMS);
                String itemId = extractSuffix(req.uri(), "rag://items/");
                return jsonContent(req.uri(), knowledgeItemQueryUseCase.get(parseLong(itemId)));
            }
        ));

        // ---- ragGetItemChunks ----
        templates.add(new McpServerFeatures.SyncResourceTemplateSpecification(
            McpSchema.ResourceTemplate.builder()
                .uriTemplate("rag://items/{itemId}/chunks{?*}")
                .name("rag-get-item-chunks")
                .description("按 ID 获取知识对象分块列表。{itemId} 为 Snowflake 19 位字符串。"
                    + " 示例: rag://items/2077775792980877314/chunks")
                .mimeType(MIME_JSON)
                .build(),
            (McpSyncServerExchange ex, McpSchema.ReadResourceRequest req) -> {
                capabilityGuard.require(ApiKeyScope.CAP_READ_ITEMS);
                String itemId = extractMiddle(req.uri(), "rag://items/", "/chunks");
                Long id = parseLong(itemId);
                List<ItemChunkVO> chunks = faqUseCase.listChunks(id);
                return jsonContent(req.uri(), Map.of("itemId", itemId, "chunks", chunks, "total", chunks.size()));
            }
        ));

        // ---- ragListKbs ----
        templates.add(new McpServerFeatures.SyncResourceTemplateSpecification(
            McpSchema.ResourceTemplate.builder()
                .uriTemplate("rag://kbs{?*}")
                .name("rag-list-kbs")
                .description("查询有权限的知识库列表。可选参数: status/keyword/pageNo/pageSize。"
                    + " 示例: rag://kbs?status=active&pageNo=1&pageSize=20")
                .mimeType(MIME_JSON)
                .build(),
            (McpSyncServerExchange ex, McpSchema.ReadResourceRequest req) -> {
                capabilityGuard.require(ApiKeyScope.CAP_LIST_KBS);
                Map<String, String> p = queryParams(req.uri());
                PageVO<KnowledgeBaseSummaryVO> page = knowledgeBaseQueryUseCase.listPage(
                    null, null, p.get("status"), p.get("keyword"),
                    parseInt(p.get("pageNo"), 1), parseInt(p.get("pageSize"), 20));
                return jsonContent(req.uri(), Map.of("list", page.getList(), "total", page.getTotal(), "pageNo", page.getPageNo()));
            }
        ));

        // ---- ragListFolderItems ----
        templates.add(new McpServerFeatures.SyncResourceTemplateSpecification(
            McpSchema.ResourceTemplate.builder()
                .uriTemplate("rag://kbs/{kbId}/items{?*}")
                .name("rag-list-folder-items")
                .description("查询指定知识库内某文件夹下的子对象列表。{kbId} 为 Snowflake 19 位字符串。"
                    + " 可选参数: kbCode/parentId/knowledgeType/pageNo/pageSize。"
                    + " 示例: rag://kbs/20744.../items?parentId=0&knowledgeType=document")
                .mimeType(MIME_JSON)
                .build(),
            (McpSyncServerExchange ex, McpSchema.ReadResourceRequest req) -> {
                capabilityGuard.require(ApiKeyScope.CAP_READ_ITEMS);
                Map<String, String> p = queryParams(req.uri());
                Long kbId = resolveKbId(req.uri(), p, knowledgeBaseQueryUseCase);
                Long parentId = p.containsKey("parentId") && !"0".equals(p.get("parentId"))
                    ? parseLong(p.get("parentId")) : null;
                PageVO<KnowledgeItemDetailVO> page = knowledgeItemQueryUseCase.listPage(
                    kbId, p.get("knowledgeType"), null, null, null, parentId, null,
                    parseInt(p.get("pageNo"), 1), parseInt(p.get("pageSize"), 20));
                return jsonContent(req.uri(), Map.of("list", page.getList(), "total", page.getTotal(), "pageNo", page.getPageNo()));
            }
        ));

        // ---- ragCreateTextItem ----
        templates.add(new McpServerFeatures.SyncResourceTemplateSpecification(
            McpSchema.ResourceTemplate.builder()
                .uriTemplate("rag://items/create{?*}")
                .name("rag-create-text-item")
                .description("创建文本知识对象。参数: kbId/kbCode/itemTitle/knowledgeType/content/parentId/tags/contentType/description。"
                    + " 示例: rag://items/create?kbId=20744...&itemTitle=测试&knowledgeType=document&content=正文")
                .mimeType(MIME_JSON)
                .build(),
            (McpSyncServerExchange ex, McpSchema.ReadResourceRequest req) -> {
                capabilityGuard.require(ApiKeyScope.CAP_INGEST);
                Map<String, String> p = queryParams(req.uri());
                CreateKnowledgeItemCommand cmd = new CreateKnowledgeItemCommand();
                cmd.setKbId(resolveKbIdFromParams(p, knowledgeBaseQueryUseCase));
                cmd.setItemTitle(p.get("itemTitle"));
                cmd.setKnowledgeType(p.getOrDefault("knowledgeType", "document"));
                cmd.setSourceType("api_push");
                cmd.setContent(p.get("content"));
                cmd.setContentType(p.getOrDefault("contentType", "text/plain"));
                cmd.setDescription(p.get("description"));
                String tagsStr = p.get("tags");
                if (tagsStr != null && !tagsStr.isBlank()) cmd.setTags(List.of(tagsStr.split(",")));
                String parentId = p.get("parentId");
                if (parentId != null && !parentId.isBlank() && !"0".equals(parentId)) cmd.setParentId(parseLong(parentId));
                AsyncOperationResultVO result = knowledgeItemWriteUseCase.createTextItem(cmd);
                return jsonContent(req.uri(), Map.of(
                    "itemId", result.getResourceId(),
                    "taskCode", result.getTask() != null ? result.getTask().getTaskCode() : null,
                    "status", result.getRequestStatus()));
            }
        ));

        return templates;
    }

    // ================== tools ==================

    private static McpSchema.ReadResourceResult jsonContent(String uri, Object data) {
        String json = new cn.hutool.json.JSONObject(data).toString();
        return new McpSchema.ReadResourceResult(List.of(
            new McpSchema.TextResourceContents(uri, MIME_JSON, json)));
    }

    private static Map<String, String> queryParams(String uri) {
        Map<String, String> params = new LinkedHashMap<>();
        int qIdx = uri.indexOf('?');
        if (qIdx < 0) return params;
        for (String part : uri.substring(qIdx + 1).split("&")) {
            int eqIdx = part.indexOf('=');
            if (eqIdx < 0) {
                params.put(dec(part), "");
            } else {
                params.put(dec(part.substring(0, eqIdx)), dec(part.substring(eqIdx + 1)));
            }
        }
        return params;
    }

    private static String dec(String s) { return URLDecoder.decode(s, StandardCharsets.UTF_8); }

    private static String uriPath(String uri) {
        int qIdx = uri.indexOf('?');
        return qIdx < 0 ? uri : uri.substring(0, qIdx);
    }

    private static String extractSuffix(String uri, String prefix) {
        String path = uriPath(uri);
        if (!path.startsWith(prefix)) throw new IllegalArgumentException("无效 URI: " + uri);
        return path.substring(prefix.length());
    }

    private static String extractMiddle(String uri, String prefix, String suffix) {
        String path = uriPath(uri);
        if (!path.startsWith(prefix)) throw new IllegalArgumentException("无效 URI: " + uri);
        String mid = path.substring(prefix.length());
        int idx = mid.indexOf(suffix);
        return idx < 0 ? mid : mid.substring(0, idx);
    }

    private static Long resolveKbId(String uri, Map<String, String> p, KnowledgeBaseQueryUseCase kbUseCase) {
        if (p.containsKey("kbCode") && !p.get("kbCode").isBlank()) {
            KnowledgeBaseDetailVO kb = kbUseCase.getByCode(p.get("kbCode"));
            if (kb == null) throw new IllegalArgumentException("知识库编码不存在: " + p.get("kbCode"));
            return kb.getId();
        }
        // 从 URI 路径提取 kbId（Template 已将 {kbId} 替换为实际值）
        String pathPart = extractMiddle(uri, "rag://kbs/", "/items");
        if (!pathPart.isBlank()) return parseLong(pathPart);
        return parseLong(p.get("kbId"));
    }

    private static Long resolveKbIdFromParams(Map<String, String> p, KnowledgeBaseQueryUseCase kbUseCase) {
        if (p.containsKey("kbCode") && !p.get("kbCode").isBlank()) {
            KnowledgeBaseDetailVO kb = kbUseCase.getByCode(p.get("kbCode"));
            if (kb == null) throw new IllegalArgumentException("知识库编码不存在: " + p.get("kbCode"));
            return kb.getId();
        }
        return parseLong(p.get("kbId"));
    }

    private static Long parseLong(String s) {
        if (s == null || s.isBlank()) throw new IllegalArgumentException("缺少必填参数（ID 类）");
        return Long.parseLong(s.trim());
    }

    private static int parseInt(String s, int defaultVal) {
        if (s == null || s.isBlank()) return defaultVal;
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return defaultVal; }
    }

    private static void require(Map<String, String> p, String key) {
        if (p.get(key) == null || p.get(key).isBlank()) throw new IllegalArgumentException(key + " 参数不能为空");
    }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }

    // ================== ragSearch ==================

    private static SearchRequest buildSearchRequest(Map<String, String> p) {
        SearchRequest req = new SearchRequest();
        req.setQuery(p.get("query"));
        req.setLimit(parseInt(p.get("topK"), 10));
        if (p.containsKey("searchMode")) req.setSearchMode(p.get("searchMode"));
        if (p.containsKey("needRerank")) req.setNeedRerank(Boolean.parseBoolean(p.get("needRerank")));
        String kbIds = p.get("kbIds");
        if (kbIds != null && !kbIds.isBlank()) {
            List<Long> ids = new ArrayList<>();
            for (String s : kbIds.split(",")) {
                try { ids.add(Long.parseLong(s.trim())); } catch (NumberFormatException ignored) {}
            }
            req.setKnowledgeBaseIds(ids);
        }
        String kbCodes = p.get("kbCodes");
        if (kbCodes != null && !kbCodes.isBlank()) req.setKnowledgeBaseCodes(List.of(kbCodes.split(",")));
        setI(p, "vectorTopK", req::setVectorTopK);
        setI(p, "bm25TopK", req::setBm25TopK);
        setI(p, "titleTopK", req::setTitleTopK);
        setD(p, "vectorWeight", req::setVectorWeight);
        setD(p, "bm25Weight", req::setBm25Weight);
        setD(p, "titleWeight", req::setTitleWeight);
        setI(p, "rerankTopN", req::setRerankTopN);
        setD(p, "scoreThreshold", req::setScoreThreshold);
        return req;
    }

    private static void setI(Map<String, String> p, String k, java.util.function.Consumer<Integer> s) {
        String v = p.get(k);
        if (v != null && !v.isBlank()) { try { s.accept(Integer.parseInt(v.trim())); } catch (NumberFormatException ignored) {} }
    }

    private static void setD(Map<String, String> p, String k, java.util.function.Consumer<Double> s) {
        String v = p.get(k);
        if (v != null && !v.isBlank()) { try { s.accept(Double.parseDouble(v.trim())); } catch (NumberFormatException ignored) {} }
    }
}
