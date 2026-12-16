package com.airag.domain.graph.vo;

import com.airag.domain.search.vo.SearchHitVO;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 通用图谱分析响应。图事实、正文证据和普通检索补充分区返回，避免弱证据被误读为确定影响。
 */
public class GraphQueryResponse {

    private Plan plan = new Plan();
    private Graph graph = new Graph();
    private ImpactSummary impactSummary;
    private List<Evidence> evidence = new ArrayList<>();
    private List<SearchHitVO> searchResults = new ArrayList<>();
    private SourceResults sourceResults = new SourceResults();
    private RagSupplement ragSupplement;
    private String answer = "";
    private String answerStatus = "not_requested";
    private List<String> warnings = new ArrayList<>();

    public Plan getPlan() { return plan; }
    public void setPlan(Plan plan) { this.plan = plan; }
    public Graph getGraph() { return graph; }
    public void setGraph(Graph graph) { this.graph = graph; }
    public ImpactSummary getImpactSummary() { return impactSummary; }
    public void setImpactSummary(ImpactSummary impactSummary) { this.impactSummary = impactSummary; }
    public List<Evidence> getEvidence() { return evidence; }
    public void setEvidence(List<Evidence> evidence) { this.evidence = evidence; }
    public List<SearchHitVO> getSearchResults() { return searchResults; }
    public void setSearchResults(List<SearchHitVO> searchResults) { this.searchResults = searchResults; }
    public SourceResults getSourceResults() { return sourceResults; }
    public void setSourceResults(SourceResults sourceResults) { this.sourceResults = sourceResults; }
    public RagSupplement getRagSupplement() { return ragSupplement; }
    public void setRagSupplement(RagSupplement ragSupplement) { this.ragSupplement = ragSupplement; }
    public String getAnswer() { return answer; }
    public void setAnswer(String answer) { this.answer = answer; }
    public String getAnswerStatus() { return answerStatus; }
    public void setAnswerStatus(String answerStatus) { this.answerStatus = answerStatus; }
    public List<String> getWarnings() { return warnings; }
    public void setWarnings(List<String> warnings) { this.warnings = warnings; }

    public static class SourceResults {
        private SourceResult declared;
        private SourceResult inferred;

        public SourceResult getDeclared() { return declared; }
        public void setDeclared(SourceResult declared) { this.declared = declared; }
        public SourceResult getInferred() { return inferred; }
        public void setInferred(SourceResult inferred) { this.inferred = inferred; }
    }

    /** 单一来源的事实分区；declared 和 inferred 绝不合并。 */
    public static class SourceResult {
        private String sourceKind;
        private String sourceNamespace;
        private boolean referenceOnly;
        private List<Map<String, Object>> candidates = new ArrayList<>();
        private Map<String, Object> selectedEntity;
        private List<String> unresolvedTerms = new ArrayList<>();
        private Graph graph = new Graph();
        private List<Evidence> evidence = new ArrayList<>();
        private ImpactSummary impactSummary;
        private Map<String, Object> referenceImpact = new java.util.LinkedHashMap<>();
        private String answer = "";
        private String answerStatus = "not_requested";
        private List<String> warnings = new ArrayList<>();

        public String getSourceKind() { return sourceKind; }
        public void setSourceKind(String sourceKind) { this.sourceKind = sourceKind; }
        public String getSourceNamespace() { return sourceNamespace; }
        public void setSourceNamespace(String sourceNamespace) { this.sourceNamespace = sourceNamespace; }
        public boolean isReferenceOnly() { return referenceOnly; }
        public void setReferenceOnly(boolean referenceOnly) { this.referenceOnly = referenceOnly; }
        public List<Map<String, Object>> getCandidates() { return candidates; }
        public void setCandidates(List<Map<String, Object>> candidates) { this.candidates = candidates; }
        public Map<String, Object> getSelectedEntity() { return selectedEntity; }
        public void setSelectedEntity(Map<String, Object> selectedEntity) { this.selectedEntity = selectedEntity; }
        public List<String> getUnresolvedTerms() { return unresolvedTerms; }
        public void setUnresolvedTerms(List<String> unresolvedTerms) { this.unresolvedTerms = unresolvedTerms; }
        public Graph getGraph() { return graph; }
        public void setGraph(Graph graph) { this.graph = graph; }
        public List<Evidence> getEvidence() { return evidence; }
        public void setEvidence(List<Evidence> evidence) { this.evidence = evidence; }
        public ImpactSummary getImpactSummary() { return impactSummary; }
        public void setImpactSummary(ImpactSummary impactSummary) { this.impactSummary = impactSummary; }
        public Map<String, Object> getReferenceImpact() { return referenceImpact; }
        public void setReferenceImpact(Map<String, Object> referenceImpact) { this.referenceImpact = referenceImpact; }
        public String getAnswer() { return answer; }
        public void setAnswer(String answer) { this.answer = answer; }
        public String getAnswerStatus() { return answerStatus; }
        public void setAnswerStatus(String answerStatus) { this.answerStatus = answerStatus; }
        public List<String> getWarnings() { return warnings; }
        public void setWarnings(List<String> warnings) { this.warnings = warnings; }
    }

    /** 普通检索补充，与图关系和图证据严格隔离。 */
    public static class RagSupplement {
        private String sourceKind = "rag_supplement";
        private boolean referenceOnly = true;
        private String scope = "single_authorized_kb";
        private List<SearchHitVO> searchResults = new ArrayList<>();
        private String emptyReason = "";
        private String disclaimer = "正文检索补充仅用于理解当前知识库内容，不构成图谱关系或确认影响结论。";

        public String getSourceKind() { return sourceKind; }
        public void setSourceKind(String sourceKind) { this.sourceKind = sourceKind; }
        public boolean isReferenceOnly() { return referenceOnly; }
        public void setReferenceOnly(boolean referenceOnly) { this.referenceOnly = referenceOnly; }
        public String getScope() { return scope; }
        public void setScope(String scope) { this.scope = scope; }
        public List<SearchHitVO> getSearchResults() { return searchResults; }
        public void setSearchResults(List<SearchHitVO> searchResults) { this.searchResults = searchResults; }
        public String getEmptyReason() { return emptyReason; }
        public void setEmptyReason(String emptyReason) { this.emptyReason = emptyReason; }
        public String getDisclaimer() { return disclaimer; }
        public void setDisclaimer(String disclaimer) { this.disclaimer = disclaimer; }
    }

    public static class Plan {
        private String intent = "subgraph";
        private String sourceKind = "declared";
        private String sourceNamespace;
        private String scope = "knowledge_base";
        private String analysisGoal = "general_qa";
        private String audienceRole = "general";
        private String mode = "hybrid";
        private String policy = "general_qa/general";
        private List<Map<String, Object>> candidates = new ArrayList<>();
        private Map<String, Object> selectedEntity;
        private List<String> unresolvedTerms = new ArrayList<>();
        private Limits limits = new Limits();

        public String getIntent() { return intent; }
        public void setIntent(String intent) { this.intent = intent; }
        public String getSourceKind() { return sourceKind; }
        public void setSourceKind(String sourceKind) { this.sourceKind = sourceKind; }
        public String getSourceNamespace() { return sourceNamespace; }
        public void setSourceNamespace(String sourceNamespace) { this.sourceNamespace = sourceNamespace; }
        public String getScope() { return scope; }
        public void setScope(String scope) { this.scope = scope; }
        public String getAnalysisGoal() { return analysisGoal; }
        public void setAnalysisGoal(String analysisGoal) { this.analysisGoal = analysisGoal; }
        public String getAudienceRole() { return audienceRole; }
        public void setAudienceRole(String audienceRole) { this.audienceRole = audienceRole; }
        public String getMode() { return mode; }
        public void setMode(String mode) { this.mode = mode; }
        public String getPolicy() { return policy; }
        public void setPolicy(String policy) { this.policy = policy; }
        public List<Map<String, Object>> getCandidates() { return candidates; }
        public void setCandidates(List<Map<String, Object>> candidates) { this.candidates = candidates; }
        public Map<String, Object> getSelectedEntity() { return selectedEntity; }
        public void setSelectedEntity(Map<String, Object> selectedEntity) { this.selectedEntity = selectedEntity; }
        public List<String> getUnresolvedTerms() { return unresolvedTerms; }
        public void setUnresolvedTerms(List<String> unresolvedTerms) { this.unresolvedTerms = unresolvedTerms; }
        public Limits getLimits() { return limits; }
        public void setLimits(Limits limits) { this.limits = limits; }
    }

    public static class Limits {
        private int maxHops;
        private int nodeLimit;
        private int edgeLimit;
        private int pathLimit;
        private int evidenceLimit;

        public int getMaxHops() { return maxHops; }
        public void setMaxHops(int maxHops) { this.maxHops = maxHops; }
        public int getNodeLimit() { return nodeLimit; }
        public void setNodeLimit(int nodeLimit) { this.nodeLimit = nodeLimit; }
        public int getEdgeLimit() { return edgeLimit; }
        public void setEdgeLimit(int edgeLimit) { this.edgeLimit = edgeLimit; }
        public int getPathLimit() { return pathLimit; }
        public void setPathLimit(int pathLimit) { this.pathLimit = pathLimit; }
        public int getEvidenceLimit() { return evidenceLimit; }
        public void setEvidenceLimit(int evidenceLimit) { this.evidenceLimit = evidenceLimit; }
    }

    public static class Graph {
        private List<Map<String, Object>> nodes = new ArrayList<>();
        private List<Map<String, Object>> edges = new ArrayList<>();
        private List<Map<String, Object>> paths = new ArrayList<>();
        private String graphText = "";
        private boolean truncated;

        public List<Map<String, Object>> getNodes() { return nodes; }
        public void setNodes(List<Map<String, Object>> nodes) { this.nodes = nodes; }
        public List<Map<String, Object>> getEdges() { return edges; }
        public void setEdges(List<Map<String, Object>> edges) { this.edges = edges; }
        public List<Map<String, Object>> getPaths() { return paths; }
        public void setPaths(List<Map<String, Object>> paths) { this.paths = paths; }
        public String getGraphText() { return graphText; }
        public void setGraphText(String graphText) { this.graphText = graphText; }
        public boolean isTruncated() { return truncated; }
        public void setTruncated(boolean truncated) { this.truncated = truncated; }
    }

    public static class ImpactSummary {
        private String anchorExternalId;
        private boolean partial;
        private int totalReviewCount;
        private List<ImpactItem> directReviewItems = new ArrayList<>();
        private List<ImpactItem> indirectReviewItems = new ArrayList<>();
        private List<ImpactItem> contextItems = new ArrayList<>();

        public String getAnchorExternalId() { return anchorExternalId; }
        public void setAnchorExternalId(String anchorExternalId) { this.anchorExternalId = anchorExternalId; }
        public boolean isPartial() { return partial; }
        public void setPartial(boolean partial) { this.partial = partial; }
        public int getTotalReviewCount() { return totalReviewCount; }
        public void setTotalReviewCount(int totalReviewCount) { this.totalReviewCount = totalReviewCount; }
        public List<ImpactItem> getDirectReviewItems() { return directReviewItems; }
        public void setDirectReviewItems(List<ImpactItem> directReviewItems) { this.directReviewItems = directReviewItems; }
        public List<ImpactItem> getIndirectReviewItems() { return indirectReviewItems; }
        public void setIndirectReviewItems(List<ImpactItem> indirectReviewItems) { this.indirectReviewItems = indirectReviewItems; }
        public List<ImpactItem> getContextItems() { return contextItems; }
        public void setContextItems(List<ImpactItem> contextItems) { this.contextItems = contextItems; }
    }

    public static class ImpactItem {
        private String externalId;
        private String externalType;
        private String name;
        private String tier;
        private int depth;
        private String reason;
        private boolean anchored;
        private List<String> representativePath = new ArrayList<>();
        private List<ImpactRationale> rationales = new ArrayList<>();

        public String getExternalId() { return externalId; }
        public void setExternalId(String externalId) { this.externalId = externalId; }
        public String getExternalType() { return externalType; }
        public void setExternalType(String externalType) { this.externalType = externalType; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getTier() { return tier; }
        public void setTier(String tier) { this.tier = tier; }
        public int getDepth() { return depth; }
        public void setDepth(int depth) { this.depth = depth; }
        public String getReason() { return reason; }
        public void setReason(String reason) { this.reason = reason; }
        public boolean isAnchored() { return anchored; }
        public void setAnchored(boolean anchored) { this.anchored = anchored; }
        public List<String> getRepresentativePath() { return representativePath; }
        public void setRepresentativePath(List<String> representativePath) { this.representativePath = representativePath; }
        public List<ImpactRationale> getRationales() { return rationales; }
        public void setRationales(List<ImpactRationale> rationales) { this.rationales = rationales; }
    }

    public static class ImpactRationale {
        private List<String> relations = new ArrayList<>();
        private List<String> pathEntityIds = new ArrayList<>();

        public List<String> getRelations() { return relations; }
        public void setRelations(List<String> relations) { this.relations = relations; }
        public List<String> getPathEntityIds() { return pathEntityIds; }
        public void setPathEntityIds(List<String> pathEntityIds) { this.pathEntityIds = pathEntityIds; }
    }

    public static class Evidence {
        private String sourceKind;
        private boolean anchored;
        private String itemId;
        private String chunkId;
        private String title;
        private String snippet;
        private String sourceRef;
        private String version;
        private String status;
        private List<String> pathEntityIds = new ArrayList<>();

        public String getSourceKind() { return sourceKind; }
        public void setSourceKind(String sourceKind) { this.sourceKind = sourceKind; }
        public boolean isAnchored() { return anchored; }
        public void setAnchored(boolean anchored) { this.anchored = anchored; }
        public String getItemId() { return itemId; }
        public void setItemId(String itemId) { this.itemId = itemId; }
        public String getChunkId() { return chunkId; }
        public void setChunkId(String chunkId) { this.chunkId = chunkId; }
        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public String getSnippet() { return snippet; }
        public void setSnippet(String snippet) { this.snippet = snippet; }
        public String getSourceRef() { return sourceRef; }
        public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }
        public String getVersion() { return version; }
        public void setVersion(String version) { this.version = version; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
        public List<String> getPathEntityIds() { return pathEntityIds; }
        public void setPathEntityIds(List<String> pathEntityIds) { this.pathEntityIds = pathEntityIds; }
    }
}
