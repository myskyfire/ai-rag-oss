package com.airag.application.graph;

import com.airag.application.kb.KnowledgeBaseQueryUseCase;
import com.airag.application.search.SearchUseCase;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.graph.dto.GraphQueryCommand;
import com.airag.domain.graph.vo.GraphQueryResponse;
import com.airag.domain.kb.vo.KnowledgeBaseDetailVO;
import com.airag.domain.permission.service.PermissionCheckService;
import com.airag.domain.permission.service.SearchPermissionFilterService;
import com.airag.domain.permission.service.SearchPermissionFilterService.SearchPermissionFilter;
import com.airag.domain.search.dto.SearchRequest;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.domain.search.vo.SearchResponse;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.QueryLogEntity;
import com.airag.infrastructure.entity.RelationshipSourceEntity;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.repository.QueryLogRepository;
import com.airag.infrastructure.repository.RelationshipSourceRepository;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 通用图谱分析编排。
 *
 * <p>声明式事实、自动抽取参考线索和普通检索补充必须保持分区。所有分区都先经过
 * 单知识库授权和敏感范围校验；调用方不能提供 Cypher、节点标签、关系方向或任意图遍历表达式。</p>
 */
@Component
public class GraphQueryUseCase {

    private static final Set<String> SOURCE_KINDS = Set.of("declared", "inferred", "all");
    private static final Set<String> SCOPES = Set.of("knowledge_base", "related_history");
    private static final Set<String> MODES = Set.of("graph_only", "hybrid");
    private static final Set<String> AUDIENCE_ROLES =
            Set.of("product", "developer", "tester", "operations", "general");
    private static final Set<String> ANALYSIS_GOALS =
            Set.of("related_history", "impact_range", "general_qa");
    private static final int HYBRID_RESULT_LIMIT = 10;

    private static final Logger LOGGER = LoggerFactory.getLogger(GraphQueryUseCase.class);

    private final KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase;
    private final PermissionCheckService permissionCheckService;
    private final SearchPermissionFilterService permissionFilterService;
    private final PythonServiceGateway pythonServiceGateway;
    private final SearchUseCase searchUseCase;
    private final QueryLogRepository queryLogRepository;
    private final GraphImpactSummaryGenerator impactSummaryGenerator;
    private final RelationshipSourceRepository relationshipSourceRepository;

    public GraphQueryUseCase(KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase,
                             PermissionCheckService permissionCheckService,
                             SearchPermissionFilterService permissionFilterService,
                             PythonServiceGateway pythonServiceGateway,
                             SearchUseCase searchUseCase,
                             QueryLogRepository queryLogRepository,
                             GraphImpactSummaryGenerator impactSummaryGenerator) {
        this(knowledgeBaseQueryUseCase, permissionCheckService, permissionFilterService,
                pythonServiceGateway, searchUseCase, queryLogRepository, impactSummaryGenerator, null);
    }

    @Autowired
    public GraphQueryUseCase(KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase,
                             PermissionCheckService permissionCheckService,
                             SearchPermissionFilterService permissionFilterService,
                             PythonServiceGateway pythonServiceGateway,
                             SearchUseCase searchUseCase,
                             QueryLogRepository queryLogRepository,
                             GraphImpactSummaryGenerator impactSummaryGenerator,
                             RelationshipSourceRepository relationshipSourceRepository) {
        this.knowledgeBaseQueryUseCase = knowledgeBaseQueryUseCase;
        this.permissionCheckService = permissionCheckService;
        this.permissionFilterService = permissionFilterService;
        this.pythonServiceGateway = pythonServiceGateway;
        this.searchUseCase = searchUseCase;
        this.queryLogRepository = queryLogRepository;
        this.impactSummaryGenerator = impactSummaryGenerator;
        this.relationshipSourceRepository = relationshipSourceRepository;
    }

    public GraphQueryResponse query(GraphQueryCommand command) {
        long startMs = System.currentTimeMillis();
        LOGGER.info("【图谱分析】收到请求 | query={} | kbId={} | sourceKind={} | mode={} | analysisGoal={}",
                command == null ? null : excerpt(command.getQuery()),
                command == null ? null : command.getKbId(),
                command == null ? null : command.getSourceKind(),
                command == null ? null : command.getMode(),
                command == null ? null : command.getAnalysisGoal());
        NormalizedRequest request = normalize(command);
        LOGGER.info("【图谱分析】参数归一化 | kbId={} | namespace={} | scope={} | audienceRole={} | maxHops={} | "
                        + "nodeLimit={} | edgeLimit={} | pathLimit={} | evidenceLimit={} | needAnswer={} | needEvidence={} | allowedRelations={}",
                request.kbId, request.sourceNamespace, request.scope, request.audienceRole,
                request.maxHops, request.nodeLimit, request.edgeLimit, request.pathLimit, request.evidenceLimit,
                request.needAnswer, request.needEvidence, request.allowedRelations);

        KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.get(request.kbId);
        permissionCheckService.requireAccess("kb", kb.getId(), kb.getVisibilityScope(), kb.getTeamId(), kb.getOwnerId());
        enforceApplicationKbScope(request.kbId);
        rejectSensitiveKnowledgeBase(request.kbId);

        GraphQueryResponse response = new GraphQueryResponse();
        populatePlan(response.getPlan(), request);
        try {
            if (request.requestsDeclared()) {
                LOGGER.info("【图谱分析】执行声明式图查询 | kbId={} | namespace={}", request.kbId, request.sourceNamespace);
                GraphQueryResponse.SourceResult declared = mapDeclaredResult(
                        pythonServiceGateway.declaredGraphQuery(request.toDeclaredPythonPayload()), request);
                response.getSourceResults().setDeclared(declared);
                logPartitionResult("声明式", declared);
                if ("declared".equals(request.sourceKind)) {
                    projectDeclaredCompatibility(response, declared);
                }
            }
            if (request.requestsInferred()) {
                LOGGER.info("【图谱分析】执行自动抽取图查询 | kbId={} | namespace={}", request.kbId, request.sourceNamespace);
                GraphQueryResponse.SourceResult inferred = mapInferredResult(
                        pythonServiceGateway.inferredGraphQuery(request.toInferredPythonPayload()), request);
                response.getSourceResults().setInferred(inferred);
                logPartitionResult("自动抽取", inferred);
                if ("inferred".equals(request.sourceKind)) {
                    projectInferredCompatibility(response, inferred);
                }
            }
            response.setRagSupplement(buildRagSupplement(response, request));
            collectPartitionWarnings(response);
            LOGGER.info("【图谱分析】完成 | kbId={} | 总节点数={} | 总警告数={} | 耗时={}ms",
                    request.kbId, partitionNodeCount(response), response.getWarnings() == null ? 0 : response.getWarnings().size(),
                    System.currentTimeMillis() - startMs);
            return response;
        } catch (RuntimeException ex) {
            LOGGER.error("【图谱分析】失败 | kbId={} | query={} | 耗时={}ms",
                    request.kbId, excerpt(request.query), System.currentTimeMillis() - startMs, ex);
            throw ex;
        } finally {
            saveAuditLog(request, response, startMs);
        }
    }

    /**
     * 实体名补全：供前端图谱预设问法选择实体，复用图谱查询同一套授权与敏感库校验。
     */
    public List<Map<String, Object>> listEntityNames(Long kbId, String keyword) {
        if (kbId == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "kbId is required");
        }
        KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.get(kbId);
        permissionCheckService.requireAccess("kb", kb.getId(), kb.getVisibilityScope(), kb.getTeamId(), kb.getOwnerId());
        enforceApplicationKbScope(kbId);
        rejectSensitiveKnowledgeBase(kbId);
        return pythonServiceGateway.graphEntityNames(String.valueOf(kbId), keyword);
    }

    /**
     * 应用侧 KB 范围收窄（N2）：跨系统代人身份显式声明 kb: scope 时，
     * 单库授权通过（含管理员分支）仍必须把 kbId 收敛到应用声明范围，否则 403。
     *
     * <p>未声明应用 scope 的身份（内部登录用户、内部管理员）直接放行，行为零变化。</p>
     */
    private void enforceApplicationKbScope(Long kbId) {
        if (!permissionFilterService.hasApplicationScope()) {
            return;
        }
        SearchPermissionFilter filter = permissionFilterService.buildSearchFilter();
        List<Long> authorized = permissionFilterService.resolveAuthorizedKbIds(filter, List.of(kbId));
        if (!authorized.contains(kbId)) {
            LOGGER.warn("【图谱分析】应用 scope 收窄后无权访问该知识库 | kbId={} | authorized={}", kbId, authorized);
            throw new BizException(ErrorCodes.FORBIDDEN, "应用授权范围不包含该知识库");
        }
    }

    private static String excerpt(String value) {
        if (value == null || value.length() <= 80) {
            return value;
        }
        return value.substring(0, 80) + "...";
    }

    private void logPartitionResult(String label, GraphQueryResponse.SourceResult partition) {
        if (partition == null) {
            LOGGER.warn("【图谱分析】{}分区为空", label);
            return;
        }
        GraphQueryResponse.Graph graph = partition.getGraph();
        int nodes = graph != null && graph.getNodes() != null ? graph.getNodes().size() : 0;
        int edges = graph != null && graph.getEdges() != null ? graph.getEdges().size() : 0;
        LOGGER.info("【图谱分析】{}分区结果 | 候选={} | 命中实体={} | 未解析词={} | 节点={} | 边={} | 证据={} | "
                        + "answerStatus={} | 警告={}",
                label,
                partition.getCandidates() == null ? 0 : partition.getCandidates().size(),
                partition.getSelectedEntity() != null,
                partition.getUnresolvedTerms() == null ? 0 : partition.getUnresolvedTerms().size(),
                nodes, edges,
                partition.getEvidence() == null ? 0 : partition.getEvidence().size(),
                partition.getAnswerStatus(),
                partition.getWarnings() == null ? 0 : partition.getWarnings().size());
    }

    private GraphQueryResponse.SourceResult mapDeclaredResult(Map<String, Object> result, NormalizedRequest request) {
        GraphQueryResponse.SourceResult partition = new GraphQueryResponse.SourceResult();
        partition.setSourceKind("declared");
        partition.setSourceNamespace(request.sourceNamespace);
        partition.setReferenceOnly(false);
        if (result == null) {
            partition.getWarnings().add("声明式关系图处理面返回空响应。");
            return partition;
        }
        copySourceMapList(result.get("candidates"), partition::setCandidates, "declared");
        setSelectedEntity(result.get("selected_entity"), partition::setSelectedEntity, "declared");
        copyStringList(result.get("unresolved_terms"), partition::setUnresolvedTerms);
        mapGraph(result, partition.getGraph(), "declared");
        copyEvidenceList(result.get("evidence"), partition::setEvidence, "declared");
        Object impactSummary = result.get("impact_summary");
        if ("impact_range".equals(request.analysisGoal) && impactSummary instanceof Map) {
            GraphQueryResponse.ImpactSummary summary = mapImpactSummary((Map<?, ?>) impactSummary);
            applyPolicyOrdering(summary, request.policy);
            partition.setImpactSummary(summary);
        }
        copyStringList(result.get("warnings"), partition::setWarnings);
        copyStringList(result.get("errors"), partition.getWarnings()::addAll);
        addResolutionWarnings(partition, "声明式");
        addTruncationWarnings(partition, "声明式");
        populateDeclaredAnswer(partition, request);
        return partition;
    }

    private GraphQueryResponse.SourceResult mapInferredResult(Map<String, Object> result, NormalizedRequest request) {
        GraphQueryResponse.SourceResult partition = new GraphQueryResponse.SourceResult();
        partition.setSourceKind("inferred");
        partition.setReferenceOnly(true);
        if (result == null) {
            partition.getWarnings().add("自动抽取图处理面返回空响应。");
            return partition;
        }
        copySourceMapList(result.get("candidates"), partition::setCandidates, "inferred");
        setSelectedEntity(result.get("selected_entity"), partition::setSelectedEntity, "inferred");
        copyStringList(result.get("unresolved_terms"), partition::setUnresolvedTerms);
        mapGraph(result, partition.getGraph(), "inferred");
        copyEvidenceList(result.get("evidence"), partition::setEvidence, "inferred");
        if (result.get("reference_impact") instanceof Map) {
            Map<String, Object> referenceImpact = toPublicMap((Map<?, ?>) result.get("reference_impact"));
            normalizeInferredReferenceImpact(referenceImpact);
            orderInferredReferenceItems(referenceImpact, request.policy);
            partition.setReferenceImpact(referenceImpact);
        }
        copyStringList(result.get("warnings"), partition::setWarnings);
        copyStringList(result.get("errors"), partition.getWarnings()::addAll);
        addResolutionWarnings(partition, "自动抽取");
        addTruncationWarnings(partition, "自动抽取");
        populateInferredReferenceAnswer(partition, request);
        return partition;
    }

    private void populateDeclaredAnswer(GraphQueryResponse.SourceResult partition, NormalizedRequest request) {
        if (!request.needAnswer) {
            partition.setAnswerStatus("not_requested");
            return;
        }
        if (partition.getSelectedEntity() == null) {
            partition.setAnswerStatus("skipped_unresolved");
            return;
        }
        GraphImpactSummaryGenerator.GeneratedSummary generated = impactSummaryGenerator.generate(
                request.kbId, request.query, partition.getSelectedEntity(), partition.getImpactSummary(),
                declaredAnchoredEvidence(partition.getEvidence()), request.analysisGoal, request.audienceRole,
                partition.getGraph());
        if (generated == null) {
            partition.setAnswerStatus("unavailable");
            partition.getWarnings().add("声明式图谱总结服务未返回结果。");
            return;
        }
        partition.setAnswer(generated.getAnswer());
        partition.setAnswerStatus(generated.getStatus());
        if (StringUtils.hasText(generated.getWarning())) {
            partition.getWarnings().add(generated.getWarning());
        }
    }

    private void populateInferredReferenceAnswer(GraphQueryResponse.SourceResult partition, NormalizedRequest request) {
        if (!request.needAnswer) {
            partition.setAnswerStatus("not_requested");
            return;
        }
        if (partition.getSelectedEntity() == null) {
            partition.setAnswerStatus("skipped_unresolved");
            return;
        }
        List<?> items = listValue(partition.getReferenceImpact().get("referenceItems"));
        List<String> names = new ArrayList<>();
        for (Object item : items) {
            if (item instanceof Map && StringUtils.hasText(stringValue(((Map<?, ?>) item).get("name"), null))) {
                names.add(stringValue(((Map<?, ?>) item).get("name"), null));
            }
        }
        String listed = names.isEmpty() ? "未返回可直接列出的关联对象" : String.join("、", names);
        String roleFocus = request.policy.roleFocus();
        switch (request.analysisGoal) {
            case "impact_range" -> partition.setAnswer("自动抽取图提供的" + roleFocus + "关联参考线索：" + listed
                    + "。请结合原始正文和实际变更范围复核，不能据此视为确认影响结论。");
            case "related_history" -> partition.setAnswer("自动抽取图仅显示“" + entityLabel(partition.getSelectedEntity())
                    + "”的关联拓扑（" + listed + "），不构成关联历史正文证据，也不替代声明式锚定来源。");
            default -> partition.setAnswer("自动抽取图中“" + entityLabel(partition.getSelectedEntity()) + "”的"
                    + roleFocus + "关联上下文包括：" + listed + "。该内容仅为参考线索，不表示确认影响或因果关系。");
        }
        partition.setAnswerStatus("deterministic_fallback");
    }

    private GraphQueryResponse.RagSupplement buildRagSupplement(GraphQueryResponse response, NormalizedRequest request) {
        GraphQueryResponse.RagSupplement supplement = new GraphQueryResponse.RagSupplement();
        if (!"hybrid".equals(request.mode)) {
            supplement.setEmptyReason("当前选择“仅图谱”，未执行正文检索补充。");
            return supplement;
        }
        if ("related_history".equals(request.analysisGoal)) {
            GraphQueryResponse.SourceResult declared = response.getSourceResults().getDeclared();
            if (declared == null || declared.getSelectedEntity() == null) {
                supplement.setEmptyReason("未定位到唯一声明式实体，未回退至全知识库相似检索。");
                return supplement;
            }
            List<SearchHitVO> history = evidenceAsHistory(declared.getEvidence(), request.kbId);
            if (history.isEmpty()) {
                supplement.setEmptyReason("未返回可用于限定关联历史范围的声明式正文锚点，未回退至全知识库相似检索。");
            } else {
                supplement.setSearchResults(history);
            }
            return supplement;
        }
        SearchRequest searchRequest = new SearchRequest();
        searchRequest.setQuery(request.query);
        searchRequest.setKnowledgeBaseIds(List.of(request.kbId));
        searchRequest.setSearchMode("hybrid");
        searchRequest.setLimit(request.policy.hybridLimit);
        searchRequest.setNeedRerank(Boolean.FALSE);
        SearchResponse searchResponse;
        try {
            searchResponse = searchUseCase.search(searchRequest);
        } catch (RuntimeException ex) {
            supplement.setEmptyReason("正文检索补充暂不可用，已保留图谱分析结果。");
            return supplement;
        }
        supplement.setSearchResults(searchResponse != null && searchResponse.getHits() != null
                ? searchResponse.getHits() : Collections.emptyList());
        if (searchRequest.getKnowledgeBaseIds() == null || searchRequest.getKnowledgeBaseIds().size() != 1
                || !request.kbId.equals(searchRequest.getKnowledgeBaseIds().get(0))
                || containsUntrustedKnowledgeBaseHit(supplement.getSearchResults(), request.kbId)) {
            supplement.setSearchResults(Collections.emptyList());
            supplement.setEmptyReason("正文补充在权限范围复核后不可用，未返回跨知识库结果。");
            return supplement;
        }
        if (supplement.getSearchResults().isEmpty()) {
            supplement.setEmptyReason("当前知识库未检索到可用正文补充。");
        }
        return supplement;
    }

    private boolean containsUntrustedKnowledgeBaseHit(List<SearchHitVO> hits, Long kbId) {
        if (hits == null) {
            return false;
        }
        for (SearchHitVO hit : hits) {
            if (hit == null || !StringUtils.hasText(hit.getKbId()) || !kbId.toString().equals(hit.getKbId())) {
                return true;
            }
        }
        return false;
    }

    private List<SearchHitVO> evidenceAsHistory(List<GraphQueryResponse.Evidence> evidence, Long kbId) {
        List<SearchHitVO> hits = new ArrayList<>();
        if (evidence == null) {
            return hits;
        }
        for (GraphQueryResponse.Evidence item : evidence) {
            if (item == null || !"declared".equals(item.getSourceKind())
                    || !item.isAnchored() || !StringUtils.hasText(item.getItemId())) {
                continue;
            }
            SearchHitVO hit = new SearchHitVO(item.getItemId(), item.getTitle(), item.getSnippet(), 1.0d);
            hit.setChunkId(item.getChunkId());
            hit.setKbId(String.valueOf(kbId));
            hit.setSourceRef(item.getSourceRef());
            hit.setMetadata(Map.of("source", "declared_history_anchor"));
            hits.add(hit);
        }
        return hits;
    }

    private List<GraphQueryResponse.Evidence> declaredAnchoredEvidence(List<GraphQueryResponse.Evidence> evidence) {
        if (evidence == null || evidence.isEmpty()) {
            return Collections.emptyList();
        }
        List<GraphQueryResponse.Evidence> declared = new ArrayList<>();
        for (GraphQueryResponse.Evidence item : evidence) {
            if (item != null && "declared".equals(item.getSourceKind()) && item.isAnchored()) {
                declared.add(item);
            }
        }
        return declared;
    }

    private void projectDeclaredCompatibility(GraphQueryResponse response, GraphQueryResponse.SourceResult declared) {
        response.getPlan().setCandidates(declared.getCandidates());
        response.getPlan().setSelectedEntity(declared.getSelectedEntity());
        response.getPlan().setUnresolvedTerms(declared.getUnresolvedTerms());
        response.setGraph(declared.getGraph());
        response.setEvidence(declared.getEvidence());
        response.setImpactSummary(declared.getImpactSummary());
        response.setAnswer(declared.getAnswer());
        response.setAnswerStatus(declared.getAnswerStatus());
        response.setSearchResults(Collections.emptyList());
    }

    private void projectInferredCompatibility(GraphQueryResponse response, GraphQueryResponse.SourceResult inferred) {
        response.getPlan().setCandidates(inferred.getCandidates());
        response.getPlan().setSelectedEntity(inferred.getSelectedEntity());
        response.getPlan().setUnresolvedTerms(inferred.getUnresolvedTerms());
        response.setGraph(inferred.getGraph());
        response.setEvidence(inferred.getEvidence());
        response.setAnswer(inferred.getAnswer());
        response.setAnswerStatus(inferred.getAnswerStatus());
        response.setSearchResults(Collections.emptyList());
    }

    private void collectPartitionWarnings(GraphQueryResponse response) {
        GraphQueryResponse.SourceResult declared = response.getSourceResults().getDeclared();
        GraphQueryResponse.SourceResult inferred = response.getSourceResults().getInferred();
        if (declared != null) {
            response.getWarnings().addAll(declared.getWarnings());
        }
        if (inferred != null) {
            response.getWarnings().addAll(inferred.getWarnings());
        }
        if (response.getRagSupplement() != null && StringUtils.hasText(response.getRagSupplement().getEmptyReason())) {
            response.getWarnings().add(response.getRagSupplement().getEmptyReason());
        }
    }

    private NormalizedRequest normalize(GraphQueryCommand command) {
        if (command == null || command.getKbId() == null || !StringUtils.hasText(command.getQuery())) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "query and kbId are required");
        }
        String namespace = trimToNull(command.getSourceNamespace());
        String sourceKind = normalizeEnum(command.getSourceKind(), null, SOURCE_KINDS, "sourceKind");
        // 来源分级自动化：未显式指定 sourceKind 时，服务端自动优先已同步的声明式关系，
        // 否则回退自动抽取图；显式传参的老调用方语义完全不变（对外契约只增不改）。
        if (sourceKind == null) {
            String declaredNamespace = resolveDeclaredNamespace(command.getKbId());
            if (declaredNamespace != null) {
                sourceKind = "declared";
                namespace = declaredNamespace;
            } else {
                sourceKind = "inferred";
            }
        }
        String scope = normalizeEnum(command.getScope(), "knowledge_base", SCOPES, "scope");
        String analysisGoal = normalizeAnalysisGoal(command.getAnalysisGoal(), scope);
        if ("related_history".equals(scope) && !"related_history".equals(analysisGoal)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "scope and analysisGoal conflict");
        }
        String mode = normalizeEnum(command.getMode(), "hybrid", MODES, "mode");
        String audienceRole = normalizeEnum(command.getAudienceRole(), "general", AUDIENCE_ROLES, "audienceRole");
        if (("declared".equals(sourceKind) || "all".equals(sourceKind)) && namespace == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "sourceNamespace is required for declared graph query");
        }
        GraphAnalysisPolicy policy = GraphAnalysisPolicy.resolve(analysisGoal, audienceRole);
        return new NormalizedRequest(
                command.getQuery().trim(), command.getKbId(), sourceKind, namespace, scope, analysisGoal, audienceRole,
                mode, command.getNeedAnswer() == null || command.getNeedAnswer(),
                command.getNeedEvidence() == null || command.getNeedEvidence(),
                defaultValue(command.getMaxHops(), 2), defaultValue(command.getNodeLimit(), 100),
                defaultValue(command.getEdgeLimit(), 200), defaultValue(command.getPathLimit(), 50),
                defaultValue(command.getEvidenceLimit(), 20), normalizeRelations(command.getAllowedRelations()), policy);
    }

    /**
     * 查找当前知识库最近一次同步成功的声明式关系来源命名空间；无则返回 null。
     */
    private String resolveDeclaredNamespace(Long kbId) {
        if (relationshipSourceRepository == null || kbId == null) {
            return null;
        }
        try {
            for (RelationshipSourceEntity source : relationshipSourceRepository.findByKbId(kbId, null)) {
                if ("success".equals(source.getStatus())
                        && source.getSourceNamespace() != null && !source.getSourceNamespace().isBlank()) {
                    return source.getSourceNamespace();
                }
            }
        } catch (Exception e) {
            LOGGER.warn("【图谱分析】自动解析声明式来源失败，回退自动抽取图 | kbId={}", kbId, e);
        }
        return null;
    }

    private static String normalizeAnalysisGoal(String value, String scope) {
        String normalized = trimToNull(value);
        if (normalized == null) {
            return "related_history".equals(scope) ? "related_history" : "general_qa";
        }
        normalized = normalized.toLowerCase(Locale.ROOT);
        if ("impact".equals(normalized)) {
            normalized = "impact_range";
        } else if ("general".equals(normalized)) {
            normalized = "general_qa";
        }
        if (!ANALYSIS_GOALS.contains(normalized)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "analysisGoal is invalid");
        }
        return normalized;
    }

    private void rejectSensitiveKnowledgeBase(Long kbId) {
        SearchPermissionFilter filter = permissionFilterService.buildSearchFilter();
        if (!filter.isAdmin() && filter.getSensitivityExcludedKbIds() != null
                && filter.getSensitivityExcludedKbIds().contains(kbId)) {
            throw new BizException(ErrorCodes.FORBIDDEN, "无权访问敏感或受限知识库");
        }
    }

    private void populatePlan(GraphQueryResponse.Plan plan, NormalizedRequest request) {
        plan.setSourceKind(request.sourceKind);
        plan.setSourceNamespace(request.sourceNamespace);
        plan.setScope(request.scope);
        plan.setAnalysisGoal(request.analysisGoal);
        plan.setAudienceRole(request.audienceRole);
        plan.setMode(request.mode);
        plan.setPolicy(request.policy.id);
        GraphQueryResponse.Limits limits = new GraphQueryResponse.Limits();
        limits.setMaxHops(request.maxHops);
        limits.setNodeLimit(request.nodeLimit);
        limits.setEdgeLimit(request.edgeLimit);
        limits.setPathLimit(request.pathLimit);
        limits.setEvidenceLimit(request.evidenceLimit);
        plan.setLimits(limits);
    }

    private void mapGraph(Map<String, Object> result, GraphQueryResponse.Graph graph, String sourceKind) {
        copyGraphMapList(result.get("nodes"), graph::setNodes, sourceKind);
        copyGraphMapList(result.get("edges"), graph::setEdges, sourceKind);
        copyGraphMapList(result.get("paths"), graph::setPaths, sourceKind);
        if (result.get("graph_text") != null) {
            graph.setGraphText(String.valueOf(result.get("graph_text")));
        }
        graph.setTruncated(Boolean.TRUE.equals(result.get("truncated")));
    }

    private void addResolutionWarnings(GraphQueryResponse.SourceResult partition, String label) {
        if (!partition.getUnresolvedTerms().isEmpty() || partition.getSelectedEntity() == null
                && !partition.getCandidates().isEmpty()) {
            partition.getWarnings().add(partition.getCandidates().isEmpty()
                    ? "未能从问题中解析出唯一的" + label + "图实体，请输入完整实体名称后重试。"
                    : "匹配到多个" + label + "实体候选，请补充完整实体名称后重试。");
        }
    }

    private void addTruncationWarnings(GraphQueryResponse.SourceResult partition, String label) {
        if (partition.getGraph().isTruncated()) {
            partition.getWarnings().add(label + "图谱结果已按请求限制截断。");
        }
        if (partition.getImpactSummary() != null && partition.getImpactSummary().isPartial()) {
            partition.getWarnings().add("影响复核清单基于已返回的声明式图结果，可能因限制而不完整。");
        }
    }

    private void applyPolicyOrdering(GraphQueryResponse.ImpactSummary summary, GraphAnalysisPolicy policy) {
        if (summary == null) {
            return;
        }
        Comparator<GraphQueryResponse.ImpactItem> comparator = Comparator
                .comparingInt((GraphQueryResponse.ImpactItem item) -> policy.typePriority(item.getExternalType()))
                .thenComparingInt(GraphQueryResponse.ImpactItem::getDepth)
                .thenComparing(item -> String.valueOf(item.getName()))
                .thenComparing(item -> String.valueOf(item.getExternalId()));
        summary.getDirectReviewItems().sort(comparator);
        summary.getIndirectReviewItems().sort(comparator);
        summary.getContextItems().sort(comparator);
    }

    private void normalizeInferredReferenceImpact(Map<String, Object> referenceImpact) {
        referenceImpact.put("sourceKind", "inferred");
        referenceImpact.put("referenceOnly", true);
        Object value = referenceImpact.get("referenceItems");
        if (!(value instanceof List)) {
            referenceImpact.put("referenceItems", Collections.emptyList());
            return;
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Object item : (List<?>) value) {
            if (item instanceof Map) {
                Map<String, Object> referenceItem = toPublicMap((Map<?, ?>) item);
                referenceItem.put("sourceKind", "inferred");
                referenceItem.put("referenceOnly", true);
                items.add(referenceItem);
            }
        }
        referenceImpact.put("referenceItems", items);
    }

    private static void renameKey(Map<String, Object> target, String sourceKey, String publicKey) {
        if (target.containsKey(sourceKey)) {
            target.put(publicKey, target.remove(sourceKey));
        }
    }

    private void orderInferredReferenceItems(Map<String, Object> referenceImpact, GraphAnalysisPolicy policy) {
        Object value = referenceImpact.get("referenceItems");
        if (!(value instanceof List)) {
            return;
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Object item : (List<?>) value) {
            if (item instanceof Map) {
                Map<String, Object> referenceItem = toPublicMap((Map<?, ?>) item);
                referenceItem.put("sourceKind", "inferred");
                referenceItem.put("referenceOnly", true);
                items.add(referenceItem);
            }
        }
        items.sort(Comparator
                .comparingInt((Map<String, Object> item) -> policy.typePriority(stringValue(item.get("entityType"), null)))
                .thenComparingInt(item -> intValue(item.get("depth")))
                .thenComparing(item -> stringValue(item.get("name"), "")));
        referenceImpact.put("referenceItems", items);
    }

    private void setSelectedEntity(Object value, java.util.function.Consumer<Map<String, Object>> consumer,
                                   String sourceKind) {
        if (value instanceof Map) {
            Map<String, Object> selected = toPublicMap((Map<?, ?>) value);
            selected.put("sourceKind", sourceKind);
            consumer.accept(selected);
        }
    }

    private static String entityLabel(Map<String, Object> entity) {
        if (entity == null) {
            return "未定位实体";
        }
        String name = stringValue(entity.get("name"), null);
        return StringUtils.hasText(name) ? name : stringValue(entity.get("externalId"), "未定位实体");
    }

    private static Map<String, Object> copyMap(Map<?, ?> source) {
        Map<String, Object> copied = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            if (entry.getKey() != null) {
                copied.put(String.valueOf(entry.getKey()), entry.getValue());
            }
        }
        return copied;
    }

    private void copyMapList(Object value, java.util.function.Consumer<List<Map<String, Object>>> consumer) {
        if (!(value instanceof List)) {
            return;
        }
        List<Map<String, Object>> mapped = new ArrayList<>();
        for (Object item : (List<?>) value) {
            if (item instanceof Map) {
                mapped.add(copyMap((Map<?, ?>) item));
            }
        }
        consumer.accept(mapped);
    }

    private void copyGraphMapList(Object value, java.util.function.Consumer<List<Map<String, Object>>> consumer,
                                  String sourceKind) {
        if (!(value instanceof List)) {
            return;
        }
        List<Map<String, Object>> mapped = new ArrayList<>();
        for (Object item : (List<?>) value) {
            if (item instanceof Map) {
                mapped.add(stampGraphProvenance(toPublicMap((Map<?, ?>) item), sourceKind));
            }
        }
        consumer.accept(mapped);
    }

    private static Map<String, Object> stampGraphProvenance(Map<String, Object> graphPart, String sourceKind) {
        graphPart.put("sourceKind", sourceKind);
        Object edges = graphPart.get("edges");
        if (edges instanceof List) {
            List<Object> stampedEdges = new ArrayList<>();
            for (Object edge : (List<?>) edges) {
                if (edge instanceof Map) {
                    Map<String, Object> stampedEdge = toPublicMap((Map<?, ?>) edge);
                    stampedEdge.put("sourceKind", sourceKind);
                    stampedEdges.add(stampedEdge);
                } else {
                    stampedEdges.add(edge);
                }
            }
            graphPart.put("edges", stampedEdges);
        }
        return graphPart;
    }

    private void copySourceMapList(Object value, java.util.function.Consumer<List<Map<String, Object>>> consumer,
                                   String sourceKind) {
        if (!(value instanceof List)) {
            return;
        }
        List<Map<String, Object>> mapped = new ArrayList<>();
        for (Object item : (List<?>) value) {
            if (item instanceof Map) {
                Map<String, Object> sourceMap = toPublicMap((Map<?, ?>) item);
                sourceMap.put("sourceKind", sourceKind);
                mapped.add(sourceMap);
            }
        }
        consumer.accept(mapped);
    }

    private static Map<String, Object> toPublicMap(Map<?, ?> source) {
        Map<String, Object> mapped = copyMap(source);
        for (Map.Entry<String, Object> entry : mapped.entrySet()) {
            entry.setValue(toPublicValue(entry.getValue()));
        }
        renameKey(mapped, "external_id", "externalId");
        renameKey(mapped, "external_type", "externalType");
        renameKey(mapped, "source_kind", "sourceKind");
        renameKey(mapped, "source_namespace", "sourceNamespace");
        renameKey(mapped, "source_ref", "sourceRef");
        renameKey(mapped, "entity_type", "entityType");
        renameKey(mapped, "match_method", "matchMethod");
        renameKey(mapped, "match_length", "matchLength");
        renameKey(mapped, "from_external_id", "fromExternalId");
        renameKey(mapped, "to_external_id", "toExternalId");
        renameKey(mapped, "from_name", "fromName");
        renameKey(mapped, "from_type", "fromType");
        renameKey(mapped, "to_name", "toName");
        renameKey(mapped, "to_type", "toType");
        renameKey(mapped, "entity_ids", "entityIds");
        renameKey(mapped, "evidence_ref", "evidenceRef");
        renameKey(mapped, "anchor_name", "anchorName");
        renameKey(mapped, "reference_items", "referenceItems");
        renameKey(mapped, "representative_path", "representativePath");
        return mapped;
    }

    private static Object toPublicValue(Object value) {
        if (value instanceof Map) {
            return toPublicMap((Map<?, ?>) value);
        }
        if (value instanceof List) {
            List<Object> mapped = new ArrayList<>();
            for (Object item : (List<?>) value) {
                mapped.add(toPublicValue(item));
            }
            return mapped;
        }
        return value;
    }

    private void copyEvidenceList(Object value, java.util.function.Consumer<List<GraphQueryResponse.Evidence>> consumer,
                                  String defaultSourceKind) {
        if (!(value instanceof List)) {
            return;
        }
        List<GraphQueryResponse.Evidence> mapped = new ArrayList<>();
        for (Object item : (List<?>) value) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<?, ?> source = (Map<?, ?>) item;
            GraphQueryResponse.Evidence evidence = new GraphQueryResponse.Evidence();
            evidence.setSourceKind(defaultSourceKind);
            evidence.setAnchored(Boolean.TRUE.equals(source.get("anchored")));
            evidence.setItemId(stringValue(source.get("item_id"), null));
            evidence.setChunkId(stringValue(source.get("chunk_id"), null));
            evidence.setTitle(stringValue(source.get("title"), null));
            evidence.setSnippet(stringValue(source.get("snippet"), null));
            evidence.setSourceRef(stringValue(source.get("source_ref"), null));
            evidence.setVersion(stringValue(source.get("version"), null));
            evidence.setStatus(stringValue(source.get("status"), null));
            evidence.setPathEntityIds(copyStrings(source.get("path_entity_ids")));
            mapped.add(evidence);
        }
        consumer.accept(mapped);
    }

    private GraphQueryResponse.ImpactSummary mapImpactSummary(Map<?, ?> source) {
        GraphQueryResponse.ImpactSummary summary = new GraphQueryResponse.ImpactSummary();
        summary.setAnchorExternalId(stringValue(source.get("anchor_external_id"), null));
        summary.setPartial(Boolean.TRUE.equals(source.get("partial")));
        summary.setTotalReviewCount(intValue(source.get("total_review_count")));
        summary.setDirectReviewItems(mapImpactItems(source.get("direct_review_items")));
        summary.setIndirectReviewItems(mapImpactItems(source.get("indirect_review_items")));
        summary.setContextItems(mapImpactItems(source.get("context_items")));
        return summary;
    }

    private List<GraphQueryResponse.ImpactItem> mapImpactItems(Object value) {
        if (!(value instanceof List)) {
            return new ArrayList<>();
        }
        List<GraphQueryResponse.ImpactItem> items = new ArrayList<>();
        for (Object item : (List<?>) value) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<?, ?> source = (Map<?, ?>) item;
            GraphQueryResponse.ImpactItem mapped = new GraphQueryResponse.ImpactItem();
            mapped.setExternalId(stringValue(source.get("external_id"), null));
            mapped.setExternalType(stringValue(source.get("external_type"), null));
            mapped.setName(stringValue(source.get("name"), null));
            mapped.setTier(stringValue(source.get("tier"), null));
            mapped.setDepth(intValue(source.get("depth")));
            mapped.setReason(stringValue(source.get("reason"), null));
            mapped.setAnchored(Boolean.TRUE.equals(source.get("anchored")));
            mapped.setRepresentativePath(copyStrings(source.get("representative_path")));
            mapped.setRationales(mapImpactRationales(source.get("rationales")));
            items.add(mapped);
        }
        return items;
    }

    private List<GraphQueryResponse.ImpactRationale> mapImpactRationales(Object value) {
        if (!(value instanceof List)) {
            return new ArrayList<>();
        }
        List<GraphQueryResponse.ImpactRationale> rationales = new ArrayList<>();
        for (Object item : (List<?>) value) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<?, ?> source = (Map<?, ?>) item;
            GraphQueryResponse.ImpactRationale rationale = new GraphQueryResponse.ImpactRationale();
            rationale.setRelations(copyStrings(source.get("relations")));
            rationale.setPathEntityIds(copyStrings(source.get("path_entity_ids")));
            rationales.add(rationale);
        }
        return rationales;
    }

    private static List<String> copyStrings(Object value) {
        if (!(value instanceof List)) {
            return new ArrayList<>();
        }
        List<String> copied = new ArrayList<>();
        for (Object item : (List<?>) value) {
            if (item != null) {
                copied.add(String.valueOf(item));
            }
        }
        return copied;
    }

    private static List<?> listValue(Object value) {
        return value instanceof List ? (List<?>) value : Collections.emptyList();
    }

    private static int intValue(Object value) {
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        try {
            return value == null ? 0 : Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static String stringValue(Object value, String defaultValue) {
        return value == null ? defaultValue : String.valueOf(value);
    }

    private void copyStringList(Object value, java.util.function.Consumer<List<String>> consumer) {
        if (!(value instanceof List)) {
            return;
        }
        List<String> mapped = new ArrayList<>();
        for (Object item : (List<?>) value) {
            if (item != null && StringUtils.hasText(String.valueOf(item))) {
                mapped.add(String.valueOf(item));
            }
        }
        consumer.accept(mapped);
    }

    private void saveAuditLog(NormalizedRequest request, GraphQueryResponse response, long startMs) {
        try {
            QueryLogEntity log = new QueryLogEntity();
            log.setTraceId(TraceIdHolder.getOrCreate());
            log.setUserId(PermissionHelper.getCurrentUserId());
            log.setKbId(request.kbId);
            log.setQueryText(request.query);
            log.setQueryType("graph_query");
            log.setResultCount(partitionNodeCount(response));
            log.setLatencyMs((int) (System.currentTimeMillis() - startMs));
            queryLogRepository.save(log);
        } catch (RuntimeException ignored) {
            // 查询审计失败不能伪装成图谱查询失败，也不能阻塞只读分析。
        }
    }

    private int partitionNodeCount(GraphQueryResponse response) {
        if (response == null || response.getSourceResults() == null) {
            return 0;
        }
        int total = 0;
        GraphQueryResponse.SourceResult declared = response.getSourceResults().getDeclared();
        GraphQueryResponse.SourceResult inferred = response.getSourceResults().getInferred();
        if (declared != null && declared.getGraph() != null && declared.getGraph().getNodes() != null) {
            total += declared.getGraph().getNodes().size();
        }
        if (inferred != null && inferred.getGraph() != null && inferred.getGraph().getNodes() != null) {
            total += inferred.getGraph().getNodes().size();
        }
        return total;
    }

    private static String normalizeEnum(String value, String defaultValue, Set<String> allowed, String field) {
        String normalized = trimToNull(value);
        if (normalized == null) {
            return defaultValue;
        }
        normalized = normalized.toLowerCase(Locale.ROOT);
        if (!allowed.contains(normalized)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, field + " is invalid");
        }
        return normalized;
    }

    private static List<String> normalizeRelations(List<String> values) {
        if (values == null || values.isEmpty()) {
            return Collections.emptyList();
        }
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String value : values) {
            String relation = trimToNull(value);
            if (relation != null) {
                if (relation.length() > 64) {
                    throw new BizException(ErrorCodes.BAD_REQUEST, "allowed relation length must not exceed 64");
                }
                normalized.add(relation);
            }
        }
        return new ArrayList<>(normalized);
    }

    private static int defaultValue(Integer value, int defaultValue) {
        return value == null ? defaultValue : value;
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static final class GraphAnalysisPolicy {
        private final String id;
        private final String role;
        private final int hybridLimit;
        private final List<String> typeOrder;

        private GraphAnalysisPolicy(String id, String role, int hybridLimit, List<String> typeOrder) {
            this.id = id;
            this.role = role;
            this.hybridLimit = hybridLimit;
            this.typeOrder = typeOrder;
        }

        private static GraphAnalysisPolicy resolve(String analysisGoal, String role) {
            List<String> types;
            switch (role) {
                case "product" -> types = List.of("feature", "story", "acceptance", "page");
                case "developer" -> types = List.of("page", "stateMachine", "field", "api", "service");
                case "tester" -> types = List.of("acceptance", "story", "page", "field");
                case "operations" -> types = List.of("service", "config", "database", "middleware", "page");
                default -> types = List.of();
            }
            int limit = "related_history".equals(analysisGoal) ? 0 : HYBRID_RESULT_LIMIT;
            return new GraphAnalysisPolicy(analysisGoal + "/" + role, role, limit, types);
        }

        private int typePriority(String type) {
            int index = typeOrder.indexOf(type == null ? "" : type);
            return index < 0 ? Integer.MAX_VALUE : index;
        }

        private String roleFocus() {
            return switch (role) {
                case "product" -> "产品视角的";
                case "developer" -> "研发视角的";
                case "tester" -> "测试视角的";
                case "operations" -> "运维视角的";
                default -> "通用";
            };
        }
    }

    private static final class NormalizedRequest {
        private final String query;
        private final Long kbId;
        private final String sourceKind;
        private final String sourceNamespace;
        private final String scope;
        private final String analysisGoal;
        private final String audienceRole;
        private final String mode;
        private final boolean needAnswer;
        private final boolean needEvidence;
        private final int maxHops;
        private final int nodeLimit;
        private final int edgeLimit;
        private final int pathLimit;
        private final int evidenceLimit;
        private final List<String> allowedRelations;
        private final GraphAnalysisPolicy policy;

        private NormalizedRequest(String query, Long kbId, String sourceKind, String sourceNamespace, String scope,
                                  String analysisGoal, String audienceRole, String mode, boolean needAnswer,
                                  boolean needEvidence, int maxHops, int nodeLimit, int edgeLimit, int pathLimit,
                                  int evidenceLimit, List<String> allowedRelations, GraphAnalysisPolicy policy) {
            this.query = query;
            this.kbId = kbId;
            this.sourceKind = sourceKind;
            this.sourceNamespace = sourceNamespace;
            this.scope = scope;
            this.analysisGoal = analysisGoal;
            this.audienceRole = audienceRole;
            this.mode = mode;
            this.needAnswer = needAnswer;
            this.needEvidence = needEvidence;
            this.maxHops = maxHops;
            this.nodeLimit = nodeLimit;
            this.edgeLimit = edgeLimit;
            this.pathLimit = pathLimit;
            this.evidenceLimit = evidenceLimit;
            this.allowedRelations = allowedRelations;
            this.policy = policy;
        }

        private boolean requestsDeclared() { return "declared".equals(sourceKind) || "all".equals(sourceKind); }
        private boolean requestsInferred() { return "inferred".equals(sourceKind) || "all".equals(sourceKind); }

        private Map<String, Object> toDeclaredPythonPayload() {
            Map<String, Object> payload = basePythonPayload();
            payload.put("source_namespace", sourceNamespace);
            payload.put("allowed_relations", allowedRelations);
            return payload;
        }

        private Map<String, Object> toInferredPythonPayload() {
            return basePythonPayload();
        }

        private Map<String, Object> basePythonPayload() {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("query", query);
            payload.put("kb_id", String.valueOf(kbId));
            payload.put("analysis_goal", analysisGoal);
            payload.put("max_hops", maxHops);
            payload.put("node_limit", nodeLimit);
            payload.put("edge_limit", edgeLimit);
            payload.put("path_limit", pathLimit);
            payload.put("evidence_limit", evidenceLimit);
            payload.put("need_evidence", needEvidence);
            return payload;
        }
    }
}
