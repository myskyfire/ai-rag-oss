package com.airag.application.mcp;

import com.airag.application.faq.FaqUseCase;
import com.airag.application.graph.GraphQueryUseCase;
import com.airag.application.item.KnowledgeItemQueryUseCase;
import com.airag.application.item.KnowledgeItemWriteUseCase;
import com.airag.application.kb.KnowledgeBaseQueryUseCase;
import com.airag.application.qa.QuestionContext;
import com.airag.application.qa.ReplyQueryResult;
import com.airag.application.qa.service.QaQueueService;
import com.airag.application.qa.service.RagAgent;
import com.airag.application.search.AskUseCase;
import com.airag.application.search.SearchUseCase;
import com.airag.application.tag.TagUseCase;
import com.airag.application.task.DocumentProgressUseCase;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.PageVO;
import com.airag.domain.graph.dto.GraphQueryCommand;
import com.airag.domain.graph.vo.GraphQueryResponse;
import com.airag.domain.identity.model.UnifiedIdentity;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.infrastructure.entity.ApiKeyScope;
import com.airag.domain.item.dto.CreateKnowledgeItemCommand;
import com.airag.domain.model.service.ModelDomainService;
import com.airag.domain.model.vo.ModelVO;
import com.airag.domain.search.dto.AskCommand;
import com.airag.domain.search.dto.SearchOverrides;
import com.airag.domain.faq.vo.ItemChunkVO;
import com.airag.domain.item.vo.AsyncOperationResultVO;
import com.airag.domain.item.vo.KnowledgeItemDetailVO;
import com.airag.domain.kb.vo.KnowledgeBaseDetailVO;
import com.airag.domain.kb.vo.KnowledgeBaseSummaryVO;
import com.airag.domain.search.dto.SearchRequest;
import com.airag.domain.search.dto.SearchRequest.SortByItem;
import com.airag.domain.search.vo.AskResponse;
import com.airag.domain.search.vo.SearchResponse;
import com.airag.domain.task.vo.DocumentProgressVO;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Service;

/**
 * MCP 工具服务（Spring AI @Tool 注解，目前对外暴露 15 个工具）。
 *
 * <p>设计依据：{@code RAG平台MCP接口文档（对外）.md} §5</p>
 * <p>通过 {@code spring-ai-starter-mcp-server-webmvc} + {@code protocol=STREAMABLE}
 * 自动暴露为 MCP Streamable HTTP 端点（{@code POST /ai-rag-service-java/mcp}），兼容 Codex CLI 等 2025 规范客户端。</p>
 *
 * <h3>对外暴露工具（15 个）</h3>
 * <ul>
 *   <li>ragGetItemProgress — 查询已创建知识对象的入库进度（写入闭环确认，v2.2 新增）</li>
 *   <li>ragListTags — 发现知识库内可用标签及文档数（v2.1 新增，补齐标签闭环"发现"步骤）</li>
 *   <li>ragListModels — 查询可用模型列表（v2.0 新增）</li>
 *   <li>ragGetModel — 获取默认模型配置（v2.0 新增）</li>
 *   <li>ragSearch — 语义检索（v1.3 全参数支持：kbCodes/filters/exclude/sortBy 等）</li>
 *   <li>ragAnswer — 基于 RAG 知识库问答，先检索再生成答案（v2.0 开放）</li>
 *   <li>ragGetItem — 获取知识对象详情</li>
 *   <li>ragGetItemChunks — 获取知识对象分块列表</li>
 *   <li>ragListKbs — 查询知识库列表（v1.4 新增）</li>
 *   <li>ragListFolderItems — 查询文件夹下子对象列表（v1.4 新增）</li>
 *   <li>ragCreateTextItem — 创建文本型知识对象（v1.4 新增）</li>
 *   <li>ragAsk — 提交问题到需求对齐通道（v1.8 新增）</li>
 *   <li>ragGetReply — 查询需求对齐回复状态（v1.8 新增）</li>
 *   <li>ragSystemHealth — 系统健康检查（v1.9 激活）</li>
 *   <li>ragGraphQuery — 图谱分析查询（§3.9.25 收尾，实体关系/影响面/多跳推理）</li>
 * </ul>
 */
@Service
public class RagMcpToolService {

    private static final Logger LOGGER = LoggerFactory.getLogger(RagMcpToolService.class);

    private final SearchUseCase searchUseCase;
    private final AskUseCase askUseCase;
    private final KnowledgeItemQueryUseCase knowledgeItemQueryUseCase;
    private final KnowledgeItemWriteUseCase knowledgeItemWriteUseCase;
    private final FaqUseCase faqUseCase;
    private final KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase;
    private final QaQueueService qaQueueService;
    private final RagAgent ragAgent;
    private final ModelDomainService modelDomainService;
    private final GraphQueryUseCase graphQueryUseCase;
    private final TagUseCase tagUseCase;
    private final DocumentProgressUseCase documentProgressUseCase;
    private final UnifiedIdentityProvider identityProvider;
    private final ApiKeyCapabilityGuard capabilityGuard;

    public RagMcpToolService(SearchUseCase searchUseCase,
                             AskUseCase askUseCase,
                             KnowledgeItemQueryUseCase knowledgeItemQueryUseCase,
                             KnowledgeItemWriteUseCase knowledgeItemWriteUseCase,
                             FaqUseCase faqUseCase,
                             KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase,
                             QaQueueService qaQueueService,
                             RagAgent ragAgent,
                             ModelDomainService modelDomainService,
                             GraphQueryUseCase graphQueryUseCase,
                             TagUseCase tagUseCase,
                             DocumentProgressUseCase documentProgressUseCase,
                             UnifiedIdentityProvider identityProvider,
                             ApiKeyCapabilityGuard capabilityGuard) {
        this.searchUseCase = searchUseCase;
        this.askUseCase = askUseCase;
        this.knowledgeItemQueryUseCase = knowledgeItemQueryUseCase;
        this.knowledgeItemWriteUseCase = knowledgeItemWriteUseCase;
        this.faqUseCase = faqUseCase;
        this.knowledgeBaseQueryUseCase = knowledgeBaseQueryUseCase;
        this.qaQueueService = qaQueueService;
        this.ragAgent = ragAgent;
        this.modelDomainService = modelDomainService;
        this.graphQueryUseCase = graphQueryUseCase;
        this.tagUseCase = tagUseCase;
        this.documentProgressUseCase = documentProgressUseCase;
        this.identityProvider = identityProvider;
        this.capabilityGuard = capabilityGuard;
    }

    // ==================== 检索与问答 ====================

    @Tool(description = """
            在 RAG 知识库中执行语义检索，返回最相关的知识分块列表。
            支持多路召回（hybrid/vector/keyword/title_tag）、ReRank 重排序、
            知识新鲜度衰减、过滤排除、排序和字段裁剪。

            【检索意图预设（v1.7）】：通过 searchIntent 预设模式自动选择合适的检索策略，
            AI 根据用户意图选择，无需调用方手动调参：
            - precise: 精确检索（hybrid, rerank, 向量权重 0.60）—— 用户要"准确/精准/严格匹配"
            - overview: 全貌浏览（hybrid, no-rerank, 标题权重 0.30, topK=30）—— 用户要"全面/概览/所有相关"
            - troubleshoot: 故障排查（keyword, rerank, BM25 权重 0.60）—— 用户要"排查/错误/故障/问题"
            - quick_fact: 快速事实（vector, no-rerank, 向量权重 0.80, topK=3）—— 用户要"快速/简单/一句话"
            - balanced: 平衡检索（hybrid, rerank, 默认权重，默认）—— 用户未明确指定意图
            显式参数（searchMode/vectorWeight 等）优先级高于预设。

            【知识新鲜度控制】：通过 freshnessPreset 预设模式或显式参数控制知识的时效性权重。
            预设模式由 AI 自动根据用户意图选择：
            - 用户说"最新的"、"最近的"、"实时" → realtime（7天半衰期）
            - 用户说"今年的"、"近几个月" → recent（90天半衰期）
            - 用户说"常规"、"默认"、未指定 → standard（365天半衰期）
            - 用户说"历史"、"长期"、"跨年" → longterm（730天线性衰减）
            - 用户说"永久"、"不限时效"、"全部历史" → permanent（不衰减）
            每条结果会附带 freshness/staleness/stalenessWarning 字段供 AI 判断知识时效性。

            【分块上下文窗口（v1.7.1）】：通过 contextWindow 参数控制是否返回命中分块上下文。
            命中块带小节标题(sectionTitle)时，按「同小节」展开返回该节全部分块（语义连贯，接近 parent-block）；
            无小节标题时回退为命中块前后各 N 个相邻分块。默认 0（仅返回匹配分块），设为 1-3 可让 AI 获取更完整的段落上下文。""")
    public SearchResponse ragSearch(
            @ToolParam(description = "检索问题或关键词") String query,
            @ToolParam(description = "限定知识库 ID 列表（Snowflake 19 位字符串），为空则检索全部可见知识库", required = false) List<String> kbIds,
            @ToolParam(description = "知识库编码列表（如 sys_a_kb），优先级高于 kbIds，调用方无需关心 Snowflake ID", required = false) List<String> kbCodes,
            @ToolParam(description = "返回条数上限，范围 1-100，默认 10", required = false) Integer topK,
            @ToolParam(description = "召回模式：vector / keyword / title_tag / hybrid，默认 hybrid", required = false) String searchMode,
            @ToolParam(description = "是否启用 ReRank 重排序，默认 true", required = false) Boolean needRerank,
            @ToolParam(description = "向量召回候选数", required = false) Integer vectorTopK,
            @ToolParam(description = "BM25 关键词召回候选数", required = false) Integer bm25TopK,
            @ToolParam(description = "标题匹配召回候选数", required = false) Integer titleTopK,
            @ToolParam(description = "向量召回融合权重 [0,1]", required = false) Double vectorWeight,
            @ToolParam(description = "BM25 召回融合权重 [0,1]", required = false) Double bm25Weight,
            @ToolParam(description = "标题召回融合权重 [0,1]", required = false) Double titleWeight,
            @ToolParam(description = "ReRank 排序后保留条数", required = false) Integer rerankTopN,
            @ToolParam(description = "检索得分阈值 [0,1]，低于此分数的结果被过滤", required = false) Double scoreThreshold,
            @ToolParam(description = """
                    知识新鲜度预设模式（推荐）。AI 根据用户时效性意图自动选择，无需调用方理解衰减数学：
                    - realtime: 实时知识（7天半衰期，0.5以下过滤）—— 用户要"最新/最近几天/这周"
                    - recent: 近期知识（90天半衰期，0.3以下过滤）—— 用户要"近期/几个月内/今年"
                    - standard: 标准知识（365天半衰期，不过滤，默认）—— 用户未明确时效要求
                    - longterm: 长期知识（730天线性衰减，不过滤）—— 用户要"历史/长期/跨年"
                    - permanent: 永久知识（不衰减，不过滤）—— 用户要"永久/不限时效/全部历史"
                    与显式 minFreshness 同时传时，minFreshness 优先。""", required = false) String freshnessPreset,
            @ToolParam(description = "最小新鲜度阈值 [0,1]（高级参数）。低于此值的过时知识被过滤。通常使用 freshnessPreset 预设即可，无需直接设置此参数。显式传入时覆盖预设中的 minFreshness", required = false) Double minFreshness,
            @ToolParam(description = "标签筛选快捷参数（v1.9）。等价于 filters={\"tags\":[...]}，调用方无需构造嵌套 JSON。与 filters.tags 合并取并集", required = false) List<String> tags,
            @ToolParam(description = "正向过滤条件，支持 knowledgeTypes/tags/status/visibility/extAttrs/parentId。如 {\"tags\":[\"升级\"],\"extAttrs\":{\"severity\":\"high\"}}", required = false) Map<String, Object> filters,
            @ToolParam(description = "排除/否定过滤条件，与 filters 为 AND 逻辑，内部多个条件为 AND 逻辑。key 同 filters", required = false) Map<String, Object> exclude,
            @ToolParam(description = "排序策略，格式 [{\"field\":\"score\",\"order\":\"desc\"}]。field 白名单：score/rerankScore/updatedAt/createdAt/verified/referenceCount", required = false) List<Map<String, String>> sortBy,
            @ToolParam(description = "返回字段裁剪，如 [\"itemId\",\"title\",\"snippet\",\"score\"]。不传返回全部", required = false) List<String> returnFields,
            @ToolParam(description = "结果视图：snippet（基础字段）/ structured（含 typedAttributes 和 metadata），默认 snippet", required = false) String resultView,
            @ToolParam(description = """
                    检索意图预设（推荐，v1.7）。AI 根据用户意图自动选择检索策略，无需手动调参：
                    - precise: 精确检索（hybrid, rerank, 向量权重 0.60）—— 用户问"准确/精准/严格匹配"
                    - overview: 全貌浏览（hybrid, no-rerank, 标题权重 0.30, topK=30）—— 用户问"全面/概览/所有相关"
                    - troubleshoot: 故障排查（keyword, rerank, BM25 权重 0.60）—— 用户问"排查/错误/故障/问题"
                    - quick_fact: 快速事实（vector, no-rerank, 向量权重 0.80, topK=3）—— 用户问"快速/简单/一句话"
                    - balanced: 平衡检索（hybrid, rerank, 默认权重，默认）—— 用户未明确意图
                    显式参数（searchMode/vectorWeight 等）优先级高于预设。""", required = false) String searchIntent,
            @ToolParam(description = "分块上下文窗口大小（v1.7），返回匹配分块前后各 N 个相邻分块内容拼接在 snippet 中。默认 0（仅返回匹配分块），建议 1-3", required = false) Integer contextWindow,
            @ToolParam(description = """
                    声明式关系扩展（高级可选，默认关闭）。开启需 enabled=true，且 sourceNamespace 与 anchorEntityIds 必填；
                    maxHops 1-2（默认 1），neighborLimit/chunkLimit 1-200（默认 50），allowedRelations 可选白名单。
                    会增加一次图检索开销；仅做关系边召回补充并对基线结果去重，不等同于 ragGraphQuery 的图谱分析/多跳推理。""", required = false) SearchRequest.RelationshipExpansion relationshipExpansion) {

        capabilityGuard.require(ApiKeyScope.CAP_RETRIEVE);
        SearchRequest req = new SearchRequest();
        req.setQuery(query);
        req.setLimit(topK != null ? topK : 10);
        if (searchMode != null) {
            req.setSearchMode(searchMode);
        }
        if (needRerank != null) {
            req.setNeedRerank(needRerank);
        }

        // MCP 工具统一接收 String 类型的 ID，内部转为 Long，避免大数精度丢失
        if (kbIds != null && !kbIds.isEmpty()) {
            req.setKnowledgeBaseIds(kbIds.stream().map(this::parseLongSafe).collect(Collectors.toList()));
        }
        if (kbCodes != null && !kbCodes.isEmpty()) {
            req.setKnowledgeBaseCodes(kbCodes);
        }

        // 检索调参参数
        if (vectorTopK != null) req.setVectorTopK(vectorTopK);
        if (bm25TopK != null) req.setBm25TopK(bm25TopK);
        if (titleTopK != null) req.setTitleTopK(titleTopK);
        if (vectorWeight != null) req.setVectorWeight(vectorWeight);
        if (bm25Weight != null) req.setBm25Weight(bm25Weight);
        if (titleWeight != null) req.setTitleWeight(titleWeight);
        if (rerankTopN != null) req.setRerankTopN(rerankTopN);
        if (scoreThreshold != null) req.setScoreThreshold(scoreThreshold);

        // v1.9 标签快捷参数：合并到 filters.tags（与 filters 中已有的 tags 取并集）
        if (tags != null && !tags.isEmpty()) {
            if (filters == null) {
                filters = new LinkedHashMap<>();
            }
            @SuppressWarnings("unchecked")
            List<String> existingTags = (List<String>) filters.get("tags");
            if (existingTags != null) {
                Set<String> merged = new LinkedHashSet<>(existingTags);
                merged.addAll(tags);
                filters.put("tags", new ArrayList<>(merged));
            } else {
                filters.put("tags", new ArrayList<>(tags));
            }
        }

        // v1.3 过滤/排除
        if (filters != null && !filters.isEmpty()) {
            req.setFilters(filters);
        }
        if (exclude != null && !exclude.isEmpty()) {
            req.setExclude(exclude);
        }

        // v1.3 排序
        if (sortBy != null && !sortBy.isEmpty()) {
            List<SortByItem> items = new ArrayList<>();
            for (Map<String, String> s : sortBy) {
                SortByItem item = new SortByItem();
                item.setField(s.get("field"));
                item.setOrder(s.get("order"));
                items.add(item);
            }
            req.setSortBy(items);
        }
        if (returnFields != null) req.setReturnFields(returnFields);
        if (resultView != null) req.setResultView(resultView);

        // v1.6 知识新鲜度：预设模式（推荐）和显式阈值
        if (freshnessPreset != null) req.setFreshnessPreset(freshnessPreset);
        if (minFreshness != null) req.setMinFreshness(minFreshness);

        // v1.7 检索意图预设 + 分块上下文窗口
        if (searchIntent != null) req.setSearchIntent(searchIntent);
        if (contextWindow != null) req.setContextWindow(contextWindow);
        if (relationshipExpansion != null) req.setRelationshipExpansion(relationshipExpansion);

        LOGGER.info("MCP ragSearch query={} kbCodes={} searchIntent={} freshnessPreset={} minFreshness={} contextWindow={} filters={} exclude={} relationshipEnabled={}",
                query, kbCodes, searchIntent, freshnessPreset, minFreshness, contextWindow, filters != null ? filters.keySet() : null, exclude != null ? exclude.keySet() : null,
                relationshipExpansion != null && Boolean.TRUE.equals(relationshipExpansion.getEnabled()));
        return searchUseCase.search(req);
    }

    // ==================== 知识对象管理 ====================

    @Tool(description = "按 ID 获取单个知识对象的详情（标题、类型、摘要等，不含分块内容）")
    public KnowledgeItemDetailVO ragGetItem(
            @ToolParam(description = "知识对象 ID（Snowflake 19 位字符串）") String itemId) {
        capabilityGuard.require(ApiKeyScope.CAP_READ_ITEMS);
        return knowledgeItemQueryUseCase.get(Long.parseLong(itemId));
    }

    @Tool(description = "按 ID 获取知识对象的分块列表（含分块文本内容）")
    public Map<String, Object> ragGetItemChunks(
            @ToolParam(description = "知识对象 ID（Snowflake 19 位字符串）") String itemId) {
        capabilityGuard.require(ApiKeyScope.CAP_READ_ITEMS);
        Long itemIdLong = Long.parseLong(itemId);
        List<ItemChunkVO> chunks = faqUseCase.listChunks(itemIdLong);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("itemId", itemId);
        result.put("chunks", chunks);
        result.put("total", chunks.size());
        return result;
    }

    // @Tool(description = "分页查询知识对象列表，支持按知识库、类型、关键字筛选") // 内部管理接口，不对外暴露
    public Map<String, Object> ragListDocuments(
            @ToolParam(description = "知识库 ID", required = false) Long kbId,
            @ToolParam(description = "知识类型：document/faq/guide", required = false) String knowledgeType,
            @ToolParam(description = "标题关键字", required = false) String keyword,
            @ToolParam(description = "页码，默认 1", required = false) Integer pageNo,
            @ToolParam(description = "每页条数，默认 20", required = false) Integer pageSize) {
        PageVO<KnowledgeItemDetailVO> page = knowledgeItemQueryUseCase.listPage(
                kbId, knowledgeType, null, null, null, null,
                keyword,
                pageNo != null ? pageNo : 1,
                pageSize != null ? pageSize : 20);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("list", page.getList());
        result.put("total", page.getTotal());
        result.put("pageNo", pageNo != null ? pageNo : 1);
        return result;
    }

    // @Tool(description = "逻辑删除指定知识对象") // 内部管理接口，不对外暴露
    public Map<String, Object> ragDeleteDocument(
            @ToolParam(description = "知识对象 ID") Long itemId) {
        knowledgeItemWriteUseCase.deleteItem(itemId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("itemId", itemId);
        result.put("deleted", true);
        return result;
    }

    // ==================== 标签发现（v2.1 新增，补齐 API/MCP 标签闭环） ====================

    @Tool(description = """
            发现指定知识库内可用的标签及其文档数（标签闭环第①步"发现"）。
            调用方在按标签检索（ragSearch.tags）或写入标签（ragCreateTextItem.tags）前，
            可先用本工具得知有哪些合法标签名，避免猜测不存在的标签。
            标签名大小写不敏感地匹配 keyword；不传 keyword 返回全部标签。
            返回项：name（标签名，可直接传给 ragSearch.tags）、docCount（使用该标签的文档数）。""")
    public Map<String, Object> ragListTags(
            @ToolParam(description = "知识库 ID（Snowflake 19 位字符串）", required = false) String kbId,
            @ToolParam(description = "知识库编码（如 sys_a_kb），与 kbId 同时传时 code 优先", required = false) String kbCode,
            @ToolParam(description = "标签名关键字过滤（可选，大小写不敏感）", required = false) String keyword) {
        capabilityGuard.require(ApiKeyScope.CAP_READ_ITEMS);
        Long kbIdLong;
        if (kbCode != null && !kbCode.isBlank()) {
            KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.getByCode(kbCode);
            if (kb == null) {
                throw new com.airag.common.exception.BizException(
                        com.airag.common.constant.ErrorCodes.RESOURCE_NOT_FOUND, "知识库编码不存在: " + kbCode);
            }
            kbIdLong = kb.getId();
        } else {
            kbIdLong = parseLongSafe(kbId);
        }
        if (kbIdLong == null) {
            throw new com.airag.common.exception.BizException(
                    com.airag.common.constant.ErrorCodes.BAD_REQUEST, "kbId 与 kbCode 至少传一个");
        }
        List<Map<String, Object>> tags = tagUseCase.list(kbIdLong, keyword);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("kbId", String.valueOf(kbIdLong));
        result.put("tags", tags);
        result.put("total", tags.size());
        LOGGER.info("MCP ragListTags kbId={} keyword={} total={}", kbIdLong, keyword, tags.size());
        return result;
    }

    // ==================== 知识库管理（v1.4 新增对外工具） ====================

    @Tool(description = "查询有权限的知识库列表，支持按状态和名称筛选，返回分页结果。用于 MCP 调用方发现可检索的知识库")
    public Map<String, Object> ragListKbs(
            @ToolParam(description = "状态筛选：active/archived/disabled", required = false) String status,
            @ToolParam(description = "名称关键字", required = false) String keyword,
            @ToolParam(description = "页码，默认 1", required = false) Integer pageNo,
            @ToolParam(description = "每页条数，默认 20", required = false) Integer pageSize) {
        capabilityGuard.require(ApiKeyScope.CAP_LIST_KBS);
        PageVO<KnowledgeBaseSummaryVO> page = knowledgeBaseQueryUseCase.listPage(
                null, null, status, keyword,
                pageNo != null ? pageNo : 1,
                pageSize != null ? pageSize : 20);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("list", page.getList());
        result.put("total", page.getTotal());
        result.put("pageNo", pageNo != null ? pageNo : 1);
        return result;
    }

    @Tool(description = "查询指定知识库内某文件夹下的子对象列表（文档和子文件夹），不传 parentId 则查根目录")
    public Map<String, Object> ragListFolderItems(
            @ToolParam(description = "知识库 ID（Snowflake 19 位字符串）") String kbId,
            @ToolParam(description = "v1.5 新增 知识库编码，与 kbId 同时传时 code 优先", required = false) String kbCode,
            @ToolParam(description = "父文件夹 ID（Snowflake 19 位字符串），0 或空表示根目录", required = false) String parentId,
            @ToolParam(description = "知识类型：document/faq/guide/folder，为空则返回全部", required = false) String knowledgeType,
            @ToolParam(description = "页码，默认 1", required = false) Integer pageNo,
            @ToolParam(description = "每页条数，默认 20", required = false) Integer pageSize) {
        capabilityGuard.require(ApiKeyScope.CAP_READ_ITEMS);
        Long kbIdLong;
        if (kbCode != null && !kbCode.isBlank()) {
            KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.getByCode(kbCode);
            if (kb == null) {
                throw new com.airag.common.exception.BizException(
                        com.airag.common.constant.ErrorCodes.RESOURCE_NOT_FOUND, "知识库编码不存在: " + kbCode);
            }
            kbIdLong = kb.getId();
        } else {
            kbIdLong = parseLongSafe(kbId);
        }
        Long parentIdLong = (parentId != null && !parentId.isEmpty() && !"0".equals(parentId))
                ? parseLongSafe(parentId) : null;
        if ("0".equals(parentId)) parentIdLong = null;
        PageVO<KnowledgeItemDetailVO> page = knowledgeItemQueryUseCase.listPage(
                kbIdLong, knowledgeType, null, null, null, parentIdLong,
                null,
                pageNo != null ? pageNo : 1,
                pageSize != null ? pageSize : 20);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("list", page.getList());
        result.put("total", page.getTotal());
        result.put("pageNo", pageNo != null ? pageNo : 1);
        return result;
    }

    @Tool(description = "通过 API 推送文本内容创建知识对象（文本模式），支持指定父文件夹和标签。适用于 AI 自动沉淀知识")
    public Map<String, Object> ragCreateTextItem(
            @ToolParam(description = "目标知识库 ID（Snowflake 19 位字符串）") String kbId,
            @ToolParam(description = "v1.5 新增 目标知识库编码，与 kbId 同时传时 code 优先", required = false) String kbCode,
            @ToolParam(description = "知识对象标题") String itemTitle,
            @ToolParam(description = "知识类型：document / faq / guide") String knowledgeType,
            @ToolParam(description = "文本内容") String content,
            @ToolParam(description = "父文件夹 ID（Snowflake 19 位字符串），0 或空表示根目录", required = false) String parentId,
            @ToolParam(description = "标签列表", required = false) List<String> tags,
            @ToolParam(description = "内容类型：text/plain 或 text/markdown，默认 text/plain", required = false) String contentType,
            @ToolParam(description = "摘要描述", required = false) String description,
            @ToolParam(description = "v1.6 新增 衰减函数类型：EXP（指数，默认）/ GAUSS（高斯）/ LOGISTIC（逻辑）/ LINEAR（线性）/ NONE（不衰减）", required = false) String decayModel,
            @ToolParam(description = "v1.6 新增 半衰期天数，知识可信度衰减到 50% 所需天数，默认 365", required = false) Integer decayHalfLifeDays,
            @ToolParam(description = "v1.6 新增 初始可信度 [0, 1]，写入时对知识质量的评估，默认 1.0", required = false) Double initialConfidence,
            @ToolParam(description = "v1.6 新增 过时判定阈值 [0, 1]，freshness 低于此值视为已过时，默认 0.2", required = false) Double staleThreshold) {
        capabilityGuard.require(ApiKeyScope.CAP_INGEST);
        CreateKnowledgeItemCommand cmd = new CreateKnowledgeItemCommand();
        Long targetKbId;
        if (kbCode != null && !kbCode.isBlank()) {
            KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.getByCode(kbCode);
            if (kb == null) {
                throw new com.airag.common.exception.BizException(
                        com.airag.common.constant.ErrorCodes.RESOURCE_NOT_FOUND, "知识库编码不存在: " + kbCode);
            }
            targetKbId = kb.getId();
        } else {
            targetKbId = parseLongSafe(kbId);
        }
        cmd.setKbId(targetKbId);
        cmd.setItemTitle(itemTitle);
        cmd.setKnowledgeType(knowledgeType);
        cmd.setSourceType("api_push");
        cmd.setContent(content);
        cmd.setContentType(contentType != null ? contentType : "text/plain");
        cmd.setDescription(description);
        cmd.setTags(tags);
        if (decayModel != null) cmd.setDecayModel(decayModel);
        if (decayHalfLifeDays != null) cmd.setDecayHalfLifeDays(decayHalfLifeDays);
        if (initialConfidence != null) cmd.setInitialConfidence(initialConfidence);
        if (staleThreshold != null) cmd.setStaleThreshold(staleThreshold);
        if (parentId != null && !parentId.isEmpty() && !"0".equals(parentId)) {
            cmd.setParentId(parseLongSafe(parentId));
        }
        AsyncOperationResultVO result = knowledgeItemWriteUseCase.createTextItem(cmd);
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("itemId", result.getResourceId());
        resp.put("taskCode", result.getTask() != null ? result.getTask().getTaskCode() : null);
        resp.put("status", result.getRequestStatus());
        return resp;
    }

    @Tool(description = """
            查询已创建知识对象的入库处理进度，用于在 ragCreateTextItem 之后确认解析、分片与索引是否完成。
            入参为 ragCreateTextItem 返回的 itemId（Snowflake 19 位字符串）。
            仅返回当前身份有权访问的知识对象进度，并受 API Key 知识库白名单约束；
            不返回内部任务号、文件标识或完整任务载荷。""")
    public Map<String, Object> ragGetItemProgress(
            @ToolParam(description = "知识对象 ID（Snowflake 19 位字符串），即 ragCreateTextItem 返回的 itemId") String itemId) {
        capabilityGuard.require(ApiKeyScope.CAP_INGEST);
        Long id = parseLongSafe(itemId);
        if (id == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "itemId 不能为空");
        }
        UnifiedIdentity identity = identityProvider.getCurrentIdentity();
        Set<Long> allowedKbIds = identity != null && identity.hasDeclaredKbScope()
                ? new LinkedHashSet<>(identity.getAllowedKbIds()) : null;
        DocumentProgressVO progress = documentProgressUseCase.getByItem(id, allowedKbIds);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("itemId", progress.getItemId());
        result.put("taskStatus", progress.getTaskStatus());
        result.put("progress", progress.getProgress());
        result.put("currentStage", progress.getCurrentStage());
        result.put("currentStageLabel", progress.getCurrentStageLabel());
        result.put("stalled", progress.getStalled());
        result.put("errorCode", progress.getErrorCode());
        result.put("errorMessage", progress.getErrorMessage());
        result.put("stages", progress.getStages());
        return result;
    }

    // @Tool(description = "查询单个知识库详情") // 内部管理接口，不对外暴露
    public Map<String, Object> ragGetKnowledgeBase(
            @ToolParam(description = "知识库 ID") Long kbId) {
        KnowledgeBaseDetailVO detail = knowledgeBaseQueryUseCase.get(kbId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("kbId", detail.getId());
        result.put("kbName", detail.getKbName());
        result.put("kbCode", detail.getKbCode());
        result.put("kbType", detail.getKbType());
        result.put("description", detail.getDescription());
        result.put("status", detail.getStatus());
        result.put("itemCount", detail.getItemCount());
        return result;
    }

    // ==================== AI-to-AI 需求对齐通道（v1.8 新增） ====================

    @Tool(description = """
            向 RAG 平台 Agent 提交一个问题，进入待处理队列等待回复。
            用于调用方 AI（如 AI-OPS）与 RAG 平台 AI 之间的需求对齐：
            调用方 AI 对 RAG 平台的能力、限制、使用方式有疑问时，通过此工具提交问题，
            RAG 平台 Agent 会在处理后生成回复，调用方可通过 ragGetReply 查询回复内容。

            【问题类型（questionType）】：
            - capability_inquiry: 能力询问 —— "RAG 有没有 XXX 功能？"
            - gap_confirmation: GAP 确认 —— "确认 RAG 不支持 YYY 吗？"
            - usage_guide: 使用指导 —— "RAG 的 ZZZ 接口怎么用？"
            - alternative_inquiry: 替代方案咨询 —— "没有 X 功能，怎么实现 Y？"
            - feature_request: 功能需求 —— "希望 RAG 新增 WWW 能力"
            - other: 其他问题

            【调用流程】：
            1. 调用 ragAsk 提交问题 → 获得 questionId
            2. 定期调用 ragGetReply(questionId) 轮询回复状态
            3. 当 status 变为 "replied" 时，从 reply 字段获取回复内容
            4. 如对回复不满意，可再次调用 ragAsk 并设置 followUpTo 参数进行追问（最多 2 轮）""")
    public Map<String, Object> ragAsk(
            @ToolParam(description = "问题正文。建议包含：背景、具体问题、期望的回答形式。支持 Markdown。") String question,
            @ToolParam(description = """
                    问题类型：
                    - capability_inquiry: 能力询问（有没有某功能）
                    - gap_confirmation: GAP确认（确认某能力缺口）
                    - usage_guide: 使用指导（怎么用某接口）
                    - alternative_inquiry: 替代方案咨询（没有X怎么实现Y）
                    - feature_request: 功能需求（希望新增某能力）
                    - other: 其他""") String questionType,
            @ToolParam(description = "调用方系统标识，如 aiops、itsm。用于回复路由和统计。") String callerSystem,
            @ToolParam(description = "优先级：normal（默认）/ urgent", required = false) String priority,
            @ToolParam(description = "调用方已阅读过的相关文档名称列表，帮助 Agent 了解调用方的上下文。可选。", required = false) List<String> relatedDocuments,
            @ToolParam(description = "调用方的额外上下文信息，如：已尝试过的方法、已有的理解、当前阻塞点。可选，建议提供。", required = false) String context,
            @ToolParam(description = "追问目标问题 ID（多轮对话时使用，指向之前 ragAsk 返回的 questionId）。可选，最多 2 轮追问。", required = false) String followUpTo) {

        capabilityGuard.require(ApiKeyScope.CAP_ASK);
        // 构建问题上下文
        QuestionContext ctx = new QuestionContext();
        ctx.setQuestion(question);
        ctx.setQuestionType(questionType);
        ctx.setCallerSystem(callerSystem);
        ctx.setPriority(priority != null ? priority : "normal");
        ctx.setRelatedDocuments(relatedDocuments);
        ctx.setContext(context);
        // 激活 AuthInfo：subject（平台传入的具体 user）+ actor（谁在执行）。
        // callerSystem 工具参数仅作路由/统计；真正的隔离身份以认证 Token 为准。
        ctx.setAuthInfo(buildAuthInfo(callerSystem));

        // 提交问题
        QuestionContext saved;
        if (followUpTo != null && !followUpTo.isBlank()) {
            ctx.setFollowUpTo(followUpTo);
            saved = ragAgent.submitFollowUp(ctx);
        } else {
            saved = ragAgent.submit(ctx);
        }

        // 构建响应
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("questionId", saved.getQuestionId());
        result.put("status", saved.getStatus());
        result.put("message", "问题已提交，状态为 " + saved.getStatus()
                + "。请稍后通过 ragGetReply 查询回复，questionId=" + saved.getQuestionId());
        LOGGER.info("MCP ragAsk: questionId={} type={} caller={} followUpTo={}",
                saved.getQuestionId(), questionType, callerSystem, followUpTo);
        return result;
    }

    @Tool(description = """
            查询之前通过 ragAsk 提交的问题的回复状态和内容。

            【返回状态说明】：
            - pending: 问题已提交，等待 RAG Agent 处理
            - processing: RAG Agent 正在处理中
            - replied: 回复已完成，reply 字段包含完整回复内容
            - not_found: 问题不存在或已过期（questionId 无效）

            【回复内容（status=replied 时）】：
            - reply.summary: 回复摘要（1-2 句）
            - reply.detailedAnswer: 详细回复（Markdown 格式）
            - reply.capabilityMatch: 能力匹配分析（level: full_match/partial_match/combinable/gap/not_applicable/rejected）
            - reply.actionItems: 后续行动项列表
            - reply.references: 引用的文档列表
            - reply.isFinal: 是否为最终回复
            - reply.repliedAt: 回复时间
            - followUpAllowed: 是否允许继续追问（原问题已关闭或达到 2 轮上限时为 false）""")
    public Map<String, Object> ragGetReply(
            @ToolParam(description = "问题唯一标识（必填），由 ragAsk 返回。格式 q_{callerSystem}_{timestamp}_{random}") String questionId) {

        capabilityGuard.require(ApiKeyScope.CAP_ASK);
        // 从 questionId 中提取 callerSystem，用于系统级路由校验
        String callerSystem = extractCallerSystemFromQuestionId(questionId);
        // 用户级隔离：以当前认证身份的 isolationKey 校验，防止同平台不同用户串接上下文
        String isolationKey = currentIsolationKey(callerSystem);
        ReplyQueryResult replyResult = ragAgent.getReply(questionId, callerSystem, isolationKey);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("questionId", questionId);
        result.put("status", replyResult.getStatus());

        if ("replied".equals(replyResult.getStatus()) && replyResult.getQuestionContext() != null) {
            QuestionContext ctx = replyResult.getQuestionContext();
            Map<String, Object> reply = new LinkedHashMap<>();

            if (ctx.getReply() != null) {
                reply.put("summary", ctx.getReply().getSummary());
                reply.put("detailedAnswer", ctx.getReply().getDetailedAnswer());
                reply.put("replyRound", ctx.getReply().getReplyRound());
                reply.put("isFinal", ctx.getReply().isFinal());
                reply.put("repliedAt", ctx.getReply().getRepliedAt());

                // capabilityMatch
                if (ctx.getReply().getCapabilityMatch() != null) {
                    Map<String, Object> capMatch = new LinkedHashMap<>();
                    capMatch.put("level", ctx.getReply().getCapabilityMatch().getLevel());
                    capMatch.put("matchedFeatures", ctx.getReply().getCapabilityMatch().getMatchedFeatures());
                    capMatch.put("gapDescription", ctx.getReply().getCapabilityMatch().getGapDescription());
                    reply.put("capabilityMatch", capMatch);
                }

                // actionItems
                if (ctx.getReply().getActionItems() != null) {
                    reply.put("actionItems", ctx.getReply().getActionItems());
                }

                // references
                if (ctx.getReply().getReferences() != null) {
                    reply.put("references", ctx.getReply().getReferences());
                }
            }

            result.put("reply", reply);
            result.put("followUpAllowed", replyResult.isFollowUpAllowed());
        }

        LOGGER.info("MCP ragGetReply: questionId={} status={}", questionId, replyResult.getStatus());
        return result;
    }

    /**
     * 从 questionId 中提取 callerSystem（格式：q_{callerSystem}_{timestamp}_{random}）。
     */
    private String extractCallerSystemFromQuestionId(String questionId) {
        if (questionId == null || !questionId.startsWith("q_")) {
            throw new com.airag.common.exception.BizException(
                    com.airag.common.constant.ErrorCodes.BAD_REQUEST,
                    "无效的 questionId 格式: " + questionId);
        }
        String body = questionId.substring(2); // 去掉 "q_"
        String[] parts = body.split("_");
        if (parts.length < 3) {
            throw new com.airag.common.exception.BizException(
                    com.airag.common.constant.ErrorCodes.BAD_REQUEST,
                    "无效的 questionId 格式: " + questionId);
        }
        // callerSystem 是除最后两个部分（timestamp, random）之外的所有部分
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length - 2; i++) {
            if (i > 0) sb.append('_');
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    /**
     * 从当前认证身份构造 AuthInfo（subject + actor）。
     *
     * <p>身份来自 CrossSystemAuthInterceptor 注入的 JWT：externalUserId 是平台传入的具体用户，
     * actorType/actorId/delegationMode 描述执行者（真人/平台/数字员工）。若请求无认证身份
     * （如内部直连），降级为 callerSystem + 空 subject，保持存量行为。</p>
     */
    private QuestionContext.AuthInfo buildAuthInfo(String callerSystem) {
        UnifiedIdentity identity = identityProvider.getCurrentIdentity();
        QuestionContext.AuthInfo auth = new QuestionContext.AuthInfo();
        if (identity != null) {
            auth.setSystemId(identity.getExternalSystemId() != null
                    ? identity.getExternalSystemId() : callerSystem);
            auth.setExternalUserId(identity.getExternalUserId());
            auth.setInternalUserId(identity.getInternalUserId() != null
                    ? String.valueOf(identity.getInternalUserId()) : null);
            auth.setActorType(identity.getActorType());
            auth.setActorId(identity.getActorId());
            auth.setDelegationMode(identity.getDelegationMode());
        } else {
            // 无认证身份：保留存量语义（仅系统标识），不伪造 subject
            auth.setSystemId(callerSystem);
        }
        return auth;
    }

    /** 当前请求身份的隔离键；无身份时返回 null（表示不做用户级校验，向后兼容）。 */
    private String currentIsolationKey(String callerSystem) {
        UnifiedIdentity identity = identityProvider.getCurrentIdentity();
        if (identity == null || identity.getExternalUserId() == null) {
            return null;
        }
        QuestionContext.AuthInfo auth = new QuestionContext.AuthInfo();
        auth.setExternalUserId(identity.getExternalUserId());
        auth.setActorType(identity.getActorType());
        auth.setActorId(identity.getActorId());
        auth.setDelegationMode(identity.getDelegationMode());
        return auth.isolationKey();
    }

    // ==================== 模型管理 ====================

    @Tool(description = """
            查询 RAG 平台已配置的可用模型列表。
            可按模型类型过滤（embedding / reranker / llm / file_processing），不传则返回全部类型。
            返回结果按模型类型分组，每组包含 modelCode、modelName、provider 等信息。""")
    public Map<String, Object> ragListModels(
            @ToolParam(description = "模型类型过滤（可选）：embedding | reranker | llm | file_processing，不传返回全部",
                       required = false) String modelType) {
        capabilityGuard.require(ApiKeyScope.CAP_READ_MODELS);
        List<ModelVO> models;
        if (modelType != null && !modelType.isBlank()) {
            models = modelDomainService.listByType(modelType.trim());
        } else {
            models = modelDomainService.listEnabled();
        }

        // 按模型类型分组
        Map<String, List<Map<String, Object>>> grouped = new LinkedHashMap<>();
        for (ModelVO m : models) {
            String type = m.getModelType() != null ? m.getModelType() : "unknown";
            grouped.computeIfAbsent(type, k -> new ArrayList<>())
                .add(modelToMap(m));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("models", grouped);
        result.put("totalCount", models.size());
        return result;
    }

    @Tool(description = """
            按模型类型获取当前默认模型配置。
            返回默认模型的 modelCode（后续推理调用时传入）、modelName、provider、
            defaultDimension、maxTokens 等关键配置信息。
            调用方在发起问答/检索前可调用此工具了解当前生效的模型配置。""")
    public Map<String, Object> ragGetModel(
            @ToolParam(description = "模型类型：embedding | reranker | llm | file_processing") String modelType) {
        capabilityGuard.require(ApiKeyScope.CAP_READ_MODELS);
        if (modelType == null || modelType.isBlank()) {
            throw new com.airag.common.exception.BizException(
                    com.airag.common.constant.ErrorCodes.BAD_REQUEST,
                    "modelType 不能为空，可选值: embedding, reranker, llm, file_processing");
        }

        ModelVO defaultModel = modelDomainService.getDefaultByType(modelType.trim());
        if (defaultModel == null) {
            // 回退：取该类型第一个启用的模型
            List<ModelVO> byType = modelDomainService.listByType(modelType.trim());
            if (byType.isEmpty()) {
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("modelType", modelType.trim());
                result.put("found", false);
                result.put("message", "未找到类型为 " + modelType.trim() + " 的已启用模型");
                return result;
            }
            defaultModel = byType.get(0);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("modelType", modelType.trim());
        result.put("found", true);
        result.put("model", modelToMap(defaultModel));
        return result;
    }

    private static Map<String, Object> modelToMap(ModelVO m) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", m.getId());
        map.put("modelCode", m.getModelCode());
        map.put("modelName", m.getModelName());
        map.put("modelType", m.getModelType());
        map.put("provider", m.getProvider());
        map.put("defaultDimension", m.getDefaultDimension());
        map.put("maxTokens", m.getMaxTokens());
        map.put("isDefault", m.getIsDefault());
        map.put("isEnabled", m.getIsEnabled());
        map.put("description", m.getDescription());
        map.put("sortOrder", m.getSortOrder());
        if (m.getApiUrl() != null) {
            map.put("apiUrl", m.getApiUrl());
        }
        // 密钥不对外暴露，仅告知前端/工具调用方是否已配置
        map.put("apiKeyConfigured", Boolean.TRUE.equals(m.getApiKeyConfigured()));
        if (m.getExtConfig() != null && !m.getExtConfig().isBlank()) {
            map.put("extConfig", m.getExtConfig());
        }
        return map;
    }

    @Tool(description = "基于 RAG 知识库回答问题，先检索再调用 LLM 生成答案，可返回引用来源。searchOverrides 可覆盖检索参数（searchMode、needRerank、权重等；含可选 relationshipExpansion，默认关闭）")
    public AskResponse ragAnswer(
            @ToolParam(description = "用户问题") String query,
            @ToolParam(description = "限定知识库 ID 列表，为空则检索全部可见知识库", required = false) List<Long> kbIds,
            @ToolParam(description = "检索召回条数，默认 8", required = false) Integer topK,
            @ToolParam(description = "是否返回引用来源，默认 true", required = false) Boolean withReferences,
            @ToolParam(description = "检索参数覆写（可选），非 null 字段覆盖默认值。包含 searchMode/needRerank/vectorWeight/bm25Weight/titleWeight/entityWeight/tagWeight/vectorTopK/bm25TopK/titleTopK/entityTopK/tagTopK/rerankTopN/scoreThreshold/searchIntent/freshnessPreset/contextWindow/filters/exclude/sortBy/relationshipExpansion（高级，默认关闭）", required = false) SearchOverrides searchOverrides) {
        capabilityGuard.require(ApiKeyScope.CAP_CHAT);
        AskCommand req = new AskCommand();
        req.setQuery(query);
        req.setKbIds(kbIds);
        req.setTopK(topK);
        req.setNeedReferences(withReferences);
        req.setSearchOverrides(searchOverrides);
        LOGGER.info("MCP ragAnswer query={} kbIds={} topK={} withReferences={} searchOverrides={}", query, kbIds, topK, withReferences, searchOverrides);
        return askUseCase.ask(req);
    }

    @Tool(description = """
            图谱分析查询：基于知识图谱（Neo4j）回答实体关系、影响面、依赖链路等结构化问题。
            返回分析答案、子图节点/边、证据片段三部分。适用场景：
            - "X 系统升级会影响哪些模块"
            - "A 故障与 B 配置之间有什么关联"
            - 检索式问答难以覆盖的多跳关系推理""")
    public GraphQueryResponse ragGraphQuery(
            @ToolParam(description = "自然语言分析问题，如 '升级 ECP 会影响哪些组件'") String query,
            @ToolParam(description = "限定知识库 ID（可选），不传则跨库分析", required = false) Long kbId,
            @ToolParam(description = "图谱来源过滤（可选）：inferred（推断图谱）| declared（声明式关系）", required = false) String sourceKind,
            @ToolParam(description = "分析目标（可选，影响答案生成策略）：impact_analysis | dependency | root_cause | overview", required = false) String analysisGoal,
            @ToolParam(description = "最大遍历跳数（可选，默认 3，范围 1-5）", required = false) Integer maxHops,
            @ToolParam(description = "返回节点数上限（可选，默认 50）", required = false) Integer nodeLimit,
            @ToolParam(description = "是否返回证据片段（可选，默认 true）", required = false) Boolean needEvidence,
            @ToolParam(description = "限定关系类型白名单（可选），如 ['depends_on','relates_to']", required = false) List<String> allowedRelations) {
        capabilityGuard.require(ApiKeyScope.CAP_RETRIEVE);
        GraphQueryCommand command = new GraphQueryCommand();
        command.setQuery(query);
        command.setKbId(kbId);
        command.setSourceKind(sourceKind);
        command.setAnalysisGoal(analysisGoal);
        command.setMaxHops(maxHops);
        command.setNodeLimit(nodeLimit);
        command.setNeedEvidence(needEvidence);
        command.setAllowedRelations(allowedRelations);
        LOGGER.info("MCP ragGraphQuery query={} kbId={} sourceKind={} analysisGoal={}", query, kbId, sourceKind, analysisGoal);
        return graphQueryUseCase.query(command);
    }

    // --- 以下为内部管理接口，不对外暴露 ---

    @Tool(description = """
            RAG 系统健康检查，返回服务运行状态。
            调用方在首次使用 RAG MCP 工具前可调用此工具确认服务可用，
            避免在服务不可用时进行无效的检索/问答调用。""")
    public Map<String, Object> ragSystemHealth() {
        capabilityGuard.require(ApiKeyScope.CAP_SYSTEM);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "UP");
        result.put("service", "ai-rag-service-java");
        result.put("timestamp", System.currentTimeMillis());
        return result;
    }

    /**
     * 安全解析 Long，避免非数字字符串抛出 NumberFormatException。
     * 参考：AI 评审 #175165, #175166, #175167, #175168, #175169
     */
    private Long parseLongSafe(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            throw new com.airag.common.exception.BizException(
                    com.airag.common.constant.ErrorCodes.BAD_REQUEST,
                    "参数格式错误，无法转换为数字: " + s);
        }
    }

}
