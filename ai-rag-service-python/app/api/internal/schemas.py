from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator


class InternalBaseRequest(BaseModel):
    trace_id: str | None = Field(default=None, description="Trace id from Java control plane")
    caller: str | None = Field(default=None, description="Internal caller identity")
    effective_config_version: str | None = Field(default=None, description="Knowledge base config version")


class RewriteRequest(InternalBaseRequest):
    query: str = Field(..., description="Original user query")
    enable_question_normalize: bool = Field(default=True, description="Enable question normalization (strip question prefixes/suffixes)")
    enable_correction: bool = Field(default=True, description="Enable query spelling correction")
    enable_domain_dict: bool = Field(default=True, description="Enable domain dictionary expansion")
    enable_synonym_expansion: bool = Field(default=True, description="Enable synonym expansion for recall")
    max_synonyms: int = Field(default=5, ge=0, le=20, description="Max synonym groups to expand")


class RewriteResponse(BaseModel):
    rewritten_query: str
    enhanced_query: str | None = Field(default=None, description="Synonym-expanded query for embedding")


class RouteRequest(InternalBaseRequest):
    """查询路由请求。

    - mode=binary（默认）：LLM 二分类 direct/rag，兼容既有调用方。
    - mode=intent：LLM 三分类 chat/kb/web（统一意图路由层）。
    - intent：调用方显式指定的意图档位；提供时跳过 LLM 判定，原样回显。
    """
    query: str = Field(..., description="用户原始问题")
    mode: Literal["binary", "intent"] = Field(default="binary", description="分类模式：binary=二分类；intent=三分类")
    intent: Literal["chat", "kb", "web"] | None = Field(default=None, description="调用方显式指定意图档位，优先于 LLM 判定")
    model_params: dict | None = Field(default=None, description="LLM model config from kb_model (model_name, api_url, api_key, max_tokens, ext_config)；未传时保守降级")


class RouteResponse(BaseModel):
    route: Literal["direct", "rag"] = Field(..., description="兼容字段：direct=无需检索；rag=走检索（含 web 档）")
    intent: Literal["chat", "kb", "web"] | None = Field(default=None, description="统一意图档位；binary 模式为 None")
    reason: str = Field(default="", description="分类依据或降级原因")


class HydeRequest(InternalBaseRequest):
    """HyDE 假设文档请求：LLM 根据 query 生成假设答案文档。"""
    query: str = Field(..., description="用户原始问题")
    model_params: dict | None = Field(default=None, description="LLM model config from kb_model；未传时保守降级")


class HydeResponse(BaseModel):
    hypothetical_doc: str = Field(default="", description="LLM 生成的假设答案文档，用于替代 query 做向量检索")


class MultiHopRequest(InternalBaseRequest):
    """多跳问题识别请求：LLM 判断问题是否需要综合多篇文档/实体关系。"""
    query: str = Field(..., description="用户原始问题")
    model_params: dict | None = Field(default=None, description="LLM model config from kb_model；未传时保守降级")


class MultiHopResponse(BaseModel):
    is_multihop: bool = Field(default=False, description="True=多跳问题，优先走子图检索；False=普通问题")
    reason: str = Field(default="", description="分类依据或降级原因")


class SimilarityCheckRequest(InternalBaseRequest):
    """L3 影子模式：文档相似度预检。

    用待入库文档的文本生成向量，检索同 KB 已有 chunk，返回高相似命中。
    仅报告、不拦截、不写库——是否采纳由 Java 侧预审流程决定（默认影子关闭）。
    """
    text: str = Field(..., description="待入库文档文本（截取片段即可）")
    kb_id: str = Field(..., description="同 KB 内比对，避免跨库噪声")
    exclude_item_id: str | None = Field(default=None, description="排除自身（重入库场景）")
    threshold: float = Field(default=0.92, ge=0.0, le=1.0, description="相似度阈值")
    top_k: int = Field(default=3, ge=1, le=20, description="最多返回命中数")
    embedding_config: dict | None = Field(default=None, description="Embedding model config from kb_model (api_url, api_key, model, batch_size)；未传时用默认")


class SimilarityCheckResponse(BaseModel):
    matches: list[dict] = Field(default_factory=list, description="[{item_id,title,chunk_id,score}]")
    total: int = 0
    degraded: bool = Field(default=False, description="是否降级（embedding/Qdrant 不可用）")
    reason: str = Field(default="", description="降级原因")


class RerankRequest(InternalBaseRequest):
    query: str
    candidates: list[dict] = Field(default_factory=list)
    model_params: dict | None = Field(default=None, description="Reranker model config from kb_model (model_name, api_url, api_key, max_tokens, ext_config)")


class RerankResponse(BaseModel):
    total: int
    candidates: list[dict]


class TaskTriggerRequest(InternalBaseRequest):
    task_code: str | None = Field(default=None, description="Optional precise task code to trigger")
    direct_task: dict | None = Field(default=None, description="Optional direct task payload from Java control plane")
    worker_id: str = Field(default="worker-java-trigger", description="Worker id recorded during manual trigger")
    limit: int = Field(default=1, ge=1, le=20, description="How many pending tasks to poll when task_code is absent")


class TaskTriggerResponse(BaseModel):
    mode: str
    triggered_count: int
    results: list[dict] = Field(default_factory=list)


class AskRequest(InternalBaseRequest):
    query: str = Field(..., description="User question")
    context: list[dict] = Field(default_factory=list, description="Retrieved context chunks from Java")
    model_params: dict | None = Field(default=None, description="LLM model config from kb_model (model_name, api_url, api_key, max_tokens, ext_config)")


class AskResponse(BaseModel):
    answer: str
    prompt: str | None = None


class FilterItem(BaseModel):
    """过滤条件项（P1 新增）。"""
    field: str = Field(..., description="Filter field name (white-listed)")
    operator: str = Field(default="eq", description="eq / in / range / contains")
    value: str | list | dict = Field(..., description="Filter value")


class SortByItem(BaseModel):
    """排序项（P2 新增）。"""
    field: str = Field(..., description="Sort field (white-listed: score/rerankScore/updatedAt/createdAt/verified)")
    order: str = Field(default="desc", description="asc / desc")


class MultiRecallRequest(InternalBaseRequest):
    query: str = Field(..., description="User query (already rewritten if applicable)")
    kb_ids: list[str] = Field(default_factory=list, description="Knowledge base IDs to scope recall")
    search_mode: str = Field(default="hybrid", description="vector / keyword / title_tag / hybrid")
    top_k: int = Field(default=20, ge=1, le=100)
    filters: list[FilterItem] | None = Field(default=None, description="P1 新增：过滤条件")
    sort_by: list[SortByItem] | None = Field(default=None, description="P2 新增：排序策略")
    return_fields: list[str] | None = Field(default=None, description="P1 新增：返回字段列表")
    result_view: str | None = Field(default="snippet", description="P1 新增：snippet / structured")


class MultiRecallResponse(BaseModel):
    total: int
    results: list[dict] = Field(default_factory=list)


class RecoverTasksRequest(BaseModel):
    """定时任务补偿请求 —— 回收长时间无心跳的 processing 任务。"""
    stale_timeout_seconds: int = Field(
        default=300, ge=30, le=1800,
        description="超时阈值（秒），超过此时间无心跳的 processing 任务将被标记为 failed",
    )


class RecoverTasksResponse(BaseModel):
    recovered_count: int = Field(default=0, description="被回收的任务数量")
    recovered: list[dict] = Field(default_factory=list, description="被回收的任务详情列表 [{taskCode, taskStatus}]")


class TaskNotifyRequest(BaseModel):
    """fire-and-forget 通知请求，Java 只传 task_code，不等待执行结果。"""
    caller: str = Field(default="java-control-plane")
    trace_id: str = Field(default="")
    task_code: str = Field(..., description="待执行的任务编码")


class TaskNotifyResponse(BaseModel):
    accepted: bool = Field(default=True)
    task_code: str = Field(default="")
    message: str = Field(default="accepted")


# ================================================================
#  一致性巡检接口 schemas
# ================================================================

class ReplicaCountRequest(BaseModel):
    """请求查询指定 item 在 ES/Qdrant 中的文档/向量数。"""
    item_id: str = Field(..., description="知识对象 ID")
    kb_id: str | None = Field(default=None, description="知识库 ID（可选，用于过滤）")


class ReplicaCountResponse(BaseModel):
    item_id: str
    mysql_chunks: int = Field(default=0, description="MySQL kb_item_chunk 中 active 的 chunk 数")
    opensearch_docs: int = Field(default=0, description="OpenSearch rag-chunk 索引中该 item 的文档数")
    qdrant_points: int = Field(default=0, description="Qdrant rag-chunk 集合中该 item 的点数")
    consistent: bool = Field(default=True, description="三方是否一致（计数 + 集合级）")
    set_level_checked: bool = Field(default=False, description="是否完成 chunk_id 集合级对比（False 表示仅计数对比）")
    missing_in_es: list[str] = Field(default_factory=list, description="MySQL 有而 ES 缺失的 chunk_id 样本")
    extra_in_es: list[str] = Field(default_factory=list, description="ES 有而 MySQL 无的 chunk_id 样本")
    missing_in_vector: list[str] = Field(default_factory=list, description="MySQL 有而向量库缺失的 chunk_id 样本")
    extra_in_vector: list[str] = Field(default_factory=list, description="向量库有而 MySQL 无的 chunk_id 样本")


class ReconcileRequest(BaseModel):
    """批量一致性巡检请求 —— 对比指定 items 的三方数据。"""
    item_ids: list[str] = Field(..., description="待巡检的知识对象 ID 列表")
    kb_id: str | None = Field(default=None, description="知识库 ID 过滤")


class ReconcileResultItem(BaseModel):
    item_id: str
    mysql_chunks: int
    opensearch_docs: int
    qdrant_points: int
    consistent: bool
    set_level_checked: bool = False
    missing_in_es: list[str] = Field(default_factory=list)
    extra_in_es: list[str] = Field(default_factory=list)
    missing_in_vector: list[str] = Field(default_factory=list)
    extra_in_vector: list[str] = Field(default_factory=list)


class ReconcileResponse(BaseModel):
    total: int
    consistent_count: int = Field(default=0)
    inconsistent_count: int = Field(default=0)
    items: list[ReconcileResultItem] = Field(default_factory=list)


# ================================================================
#  GraphRAG 知识图谱接口 schemas
# ================================================================

class GraphEntitySearchRequest(BaseModel):
    """实体锚定检索请求：按实体名查找关联的分块。"""
    kb_ids: list[str] = Field(..., description="知识库 ID 列表")
    entity_names: list[str] = Field(..., description="实体名称列表")
    top_k: int = Field(default=50, ge=1, le=200, description="最大返回数")


class GraphEntitySearchResponse(BaseModel):
    total: int
    results: list[dict] = Field(default_factory=list)


class GraphDeleteByItemRequest(InternalBaseRequest):
    """按 item_id 删除 Neo4j 图数据请求。"""
    item_id: str = Field(..., description="知识对象 ID")


class GraphDeleteByItemResponse(BaseModel):
    item_id: str
    deleted_chunks: int = Field(default=0)
    orphan_entities_deleted: int = Field(default=0)


class GraphDeleteByChunkIdsRequest(InternalBaseRequest):
    """按 chunk_ids 删除 Neo4j 图数据请求（单分块精确删除补偿）。"""
    chunk_ids: list[str] = Field(..., description="待删除的 chunk_id 列表")


class GraphDeleteByChunkIdsResponse(BaseModel):
    deleted_chunks: int = Field(default=0)
    orphan_entities_deleted: int = Field(default=0)


class GraphNeighborRequest(BaseModel):
    """邻居扩展请求：从给定实体出发做 N-hop 扩展。"""
    entity_name: str = Field(..., description="起始实体名称")
    kb_id: str = Field(..., description="知识库 ID")
    hops: int = Field(default=1, ge=1, le=3, description="跳数（1-3）")
    top_k: int = Field(default=50, ge=1, le=200, description="最大返回分块数")


class GraphNeighborResponse(BaseModel):
    neighbors: list[dict] = Field(default_factory=list)
    chunks: list[dict] = Field(default_factory=list)


class GraphSubgraphRequest(InternalBaseRequest):
    """局部子图检索请求：从多个实体出发做 N-hop 扩展。"""
    kb_id: str = Field(..., description="知识库 ID")
    entity_names: list[str] = Field(..., description="起始实体名称列表")
    hops: int = Field(default=2, ge=1, le=3, description="跳数（1-3）")
    top_k: int = Field(default=50, ge=1, le=200, description="最大返回分块数")


class GraphSubgraphResponse(BaseModel):
    nodes: list[dict] = Field(default_factory=list)
    edges: list[dict] = Field(default_factory=list)
    chunks: list[dict] = Field(default_factory=list)
    graph_text: str = Field(default="", description="子图序列化后的自然语言描述（Graph-to-Text）")


class GraphStatsRequest(BaseModel):
    """图谱统计请求。默认保留 inferred 图统计，避免改变既有调用语义。"""
    kb_id: str = Field(..., description="知识库 ID")
    source_kind: Literal["inferred", "declared", "all"] = Field(
        default="inferred", description="图谱来源：inferred（既有自动抽取）、declared（来源声明）或 all"
    )
    source_namespace: str | None = Field(
        default=None, min_length=1, max_length=64, description="声明式来源命名空间；仅 declared/all 时生效"
    )


class GraphStatsResponse(BaseModel):
    kb_id: str
    entity_count: int = Field(default=0)
    relation_count: int = Field(default=0)
    relation_type_count: int = Field(default=0)


class GraphEntityNamesRequest(InternalBaseRequest):
    """图谱实体补全请求：供前端预设问法选择实体，不暴露 Cypher。"""
    kb_id: str = Field(..., description="知识库 ID")
    keyword: str = Field(default="", max_length=100, description="实体名关键字")
    limit: int = Field(default=50, ge=1, le=200, description="最多返回实体数")


class GraphEntityNamesResponse(BaseModel):
    entities: list[dict] = Field(default_factory=list)


class ImpactRule(BaseModel):
    """影响分析规则：关系 → 影响等级映射。"""
    relation: str = Field(..., description="关系类型（如 dependsOn、implements）")
    sourceType: str = Field(default="*", description="源端实体类型，* 表示通配")
    targetType: str = Field(default="*", description="目标端实体类型，* 表示通配")
    impactLevel: str = Field(default="MEDIUM", description="影响等级：DIRECT/HIGH/MEDIUM/LOW")


class GraphImpactAnalysisRequest(BaseModel):
    """影响分析请求：从给定实体出发做 BFS 图遍历。"""
    kb_id: str = Field(..., description="知识库 ID")
    entity_name: str = Field(..., description="变更的实体名称")
    max_depth: int = Field(default=2, ge=1, le=3, description="BFS 扩展深度（1-3）")
    impact_rules: list[ImpactRule] = Field(
        default_factory=list,
        description="关系 → 影响等级映射列表，未匹配的关系默认一阶 MEDIUM、二阶 LOW",
    )


class ImpactEntity(BaseModel):
    """影响分析中的实体。"""
    name: str
    type: str
    description: str = ""
    relation: str = ""
    depth: int = 0
    via_entity: str = ""


class GraphImpactAnalysisResponse(BaseModel):
    """影响分析结果：按影响等级分类的实体列表。"""
    direct: list[dict] = Field(default_factory=list, description="变更实体本身")
    high: list[dict] = Field(default_factory=list, description="一阶 HIGH 影响实体")
    medium: list[dict] = Field(default_factory=list, description="一阶 MEDIUM 或二阶 HIGH 降级实体")
    low: list[dict] = Field(default_factory=list, description="低影响实体（纯引用等）")


class GraphFullGraphRequest(BaseModel):
    """全量图谱导出请求；默认仅返回既有 inferred 图，声明图须显式选择。"""
    kb_id: str = Field(..., description="知识库 ID")
    source_kind: Literal["inferred", "declared", "all"] = Field(
        default="inferred", description="图谱来源：inferred（既有自动抽取）、declared（来源声明）或 all"
    )
    source_namespace: str | None = Field(
        default=None, min_length=1, max_length=64, description="声明式来源命名空间；仅 declared/all 时生效"
    )


class GraphFullGraphResponse(BaseModel):
    """全量图谱导出响应：nodes + edges 格式，适合前端 vis-network 直接渲染。"""
    nodes: list[dict] = Field(default_factory=list)
    edges: list[dict] = Field(default_factory=list)


# ================================================================
#  声明式关系同步与关系增强检索接口 schemas
# ================================================================

class DeclaredRelationshipEntity(BaseModel):
    """Java 控制面声明的实体线框模型。

    接受 Python 字段名和 Java 使用的 camelCase 别名；``extra=\"forbid\"`` 是内部 wire
    契约边界，确保未知字段不会被静默丢弃。字段语义、端点和来源白名单仍由 worker 校验。
    """

    model_config = ConfigDict(extra="forbid", populate_by_name=True)
    external_id: str = Field(..., alias="externalId", min_length=1, max_length=128)
    external_type: str = Field(..., alias="externalType", min_length=1, max_length=64)
    name: str = Field(..., min_length=1, max_length=512)
    status: str | None = Field(default=None, max_length=64)
    version: str | None = Field(default=None, max_length=128)
    source_ref: str | None = Field(default=None, alias="sourceRef", max_length=512)
    content_hash: str | None = Field(default=None, alias="contentHash", max_length=256)
    description: str | None = Field(default=None, max_length=4000)


class DeclaredRelationship(BaseModel):
    """声明关系线框模型；拒绝未知字段，端点必须由同一 manifest 声明。"""

    model_config = ConfigDict(extra="forbid", populate_by_name=True)
    from_external_id: str = Field(..., alias="fromExternalId", min_length=1, max_length=128)
    to_external_id: str = Field(..., alias="toExternalId", min_length=1, max_length=128)
    relation: str = Field(..., min_length=1, max_length=64)
    impact_direction: Literal["follow", "reverse", "both"] = Field(
        default="both", alias="impactDirection", max_length=8
    )
    source_ref: str | None = Field(default=None, alias="sourceRef", max_length=512)
    evidence_ref: str | None = Field(default=None, alias="evidenceRef", max_length=512)
    evidence: str | None = Field(default=None, max_length=4000)
    version: str | None = Field(default=None, max_length=128)


class RelationshipManifest(BaseModel):
    """受控声明图快照；各层均禁止未知字段，避免跨服务契约被静默扩展。"""

    model_config = ConfigDict(extra="forbid", populate_by_name=True)
    schema_version: str = Field(..., alias="schemaVersion", min_length=1, max_length=32)
    kb_id: str = Field(..., alias="kbId", min_length=1, max_length=64)
    source_namespace: str = Field(..., alias="sourceNamespace", min_length=1, max_length=64)
    source_ref: str = Field(..., alias="sourceRef", min_length=1, max_length=512)
    version: str = Field(..., min_length=1, max_length=128)
    entities: list[DeclaredRelationshipEntity] = Field(default_factory=list, max_length=1000)
    relations: list[DeclaredRelationship] = Field(default_factory=list, max_length=5000)


class RelationshipManifestRequest(InternalBaseRequest):
    """Java 到 Python 的受控 manifest 请求，白名单仅作为额外收紧条件。"""

    model_config = ConfigDict(extra="forbid", populate_by_name=True)
    manifest: RelationshipManifest
    allowed_entity_types: list[str] | None = Field(default=None, max_length=100)
    allowed_relation_types: list[str] | None = Field(default=None, max_length=100)


class RelationshipSyncRequest(RelationshipManifestRequest):
    run_id: str | None = Field(default=None, min_length=1, max_length=64)
    dry_run: bool = Field(default=False, alias="dryRun")


class RelationshipReanchorRequest(RelationshipManifestRequest):
    """仅重建 declared 实体到既有 Chunk 的锚点，不重放来源关系替换。

    该请求沿用严格 manifest 线框；其来源范围由 Java 服务端保存的快照派生，不能由浏览器传入。
    """


class RelationshipSyncResponse(BaseModel):
    accepted: bool = Field(default=False)
    dry_run: bool = Field(default=False)
    kb_id: str = Field(default="")
    source_namespace: str = Field(default="")
    source_ref: str = Field(default="")
    version: str = Field(default="")
    entity_count: int = Field(default=0)
    relation_count: int = Field(default=0)
    relation_counts: dict[str, int] = Field(default_factory=dict)
    anchor_candidates: int = Field(default=0)
    written_entities: int = Field(default=0)
    written_relations: int = Field(default=0)
    anchored_entities: int = Field(default=0)
    unanchored_entities: int = Field(default=0)
    deleted_relations: int = Field(default=0)
    deleted_entities: int = Field(default=0)
    errors: list[str] = Field(default_factory=list)


class RelationshipExpandRequest(InternalBaseRequest):
    kb_ids: list[str] = Field(..., min_length=1, max_length=100)
    source_namespace: str = Field(..., min_length=1, max_length=64)
    anchor_entity_ids: list[str] = Field(..., min_length=1, max_length=20)
    max_hops: int = Field(default=1, ge=1, le=2)
    neighbor_limit: int = Field(default=50, ge=1, le=200)
    chunk_limit: int = Field(default=50, ge=1, le=200)
    allowed_relations: list[str] = Field(default_factory=list, max_length=100)


class RelationshipExpandResponse(BaseModel):
    candidates: list[dict] = Field(default_factory=list)
    truncated: bool = Field(default=False)


class DeclaredGraphQueryRequest(InternalBaseRequest):
    """Java 控制面发起的单知识库 declared 图只读查询。"""

    model_config = ConfigDict(extra="forbid", populate_by_name=True)
    query: str = Field(..., min_length=1, max_length=500)
    kb_id: str = Field(..., min_length=1, max_length=64)
    source_namespace: str = Field(..., min_length=1, max_length=64)
    scope: Literal["knowledge_base", "related_history"] | None = Field(
        default=None,
        description="Deprecated rolling-upgrade compatibility field; ignored in favor of analysis_goal",
    )
    analysis_goal: Literal["related_history", "impact_range", "general_qa"] = Field(default="general_qa")
    max_hops: int = Field(default=2, ge=1, le=3)
    node_limit: int = Field(default=100, ge=1, le=200)
    edge_limit: int = Field(default=200, ge=1, le=400)
    path_limit: int = Field(default=50, ge=1, le=100)
    evidence_limit: int = Field(default=20, ge=1, le=50)
    need_evidence: bool = Field(default=True)
    allowed_relations: list[str] = Field(default_factory=list, max_length=100)

    @model_validator(mode="after")
    def normalize_legacy_scope(self) -> "DeclaredGraphQueryRequest":
        if self.scope != "related_history":
            return self
        if "analysis_goal" in self.model_fields_set and self.analysis_goal != "related_history":
            raise ValueError("scope and analysis_goal conflict")
        if "analysis_goal" not in self.model_fields_set:
            self.analysis_goal = "related_history"
        return self


class DeclaredGraphQueryResponse(BaseModel):
    """固定 declared 图查询响应；空路径与处理失败由路由 HTTP 语义区分。"""

    candidates: list[dict] = Field(default_factory=list)
    selected_entity: dict | None = None
    unresolved_terms: list[str] = Field(default_factory=list)
    nodes: list[dict] = Field(default_factory=list)
    edges: list[dict] = Field(default_factory=list)
    paths: list[dict] = Field(default_factory=list)
    evidence: list[dict] = Field(default_factory=list)
    impact_summary: dict = Field(default_factory=dict)
    graph_text: str = Field(default="")
    truncated: bool = Field(default=False)
    warnings: list[str] = Field(default_factory=list)
    errors: list[str] = Field(default_factory=list)


class InferredGraphQueryRequest(InternalBaseRequest):
    """Java 控制面发起的单知识库自动抽取图只读查询。"""

    model_config = ConfigDict(extra="forbid", populate_by_name=True)
    query: str = Field(..., min_length=1, max_length=500)
    kb_id: str = Field(..., min_length=1, max_length=64)
    analysis_goal: Literal["related_history", "impact_range", "general_qa"] = Field(default="general_qa")
    max_hops: int = Field(default=2, ge=1, le=3)
    node_limit: int = Field(default=100, ge=1, le=200)
    edge_limit: int = Field(default=200, ge=1, le=400)
    path_limit: int = Field(default=50, ge=1, le=100)
    evidence_limit: int = Field(default=20, ge=1, le=50)
    need_evidence: bool = Field(default=True)


class InferredGraphQueryResponse(BaseModel):
    """自动抽取图的参考线索响应，绝不表示确认关系或确认影响。"""

    candidates: list[dict] = Field(default_factory=list)
    selected_entity: dict | None = None
    unresolved_terms: list[str] = Field(default_factory=list)
    nodes: list[dict] = Field(default_factory=list)
    edges: list[dict] = Field(default_factory=list)
    paths: list[dict] = Field(default_factory=list)
    evidence: list[dict] = Field(default_factory=list)
    reference_impact: dict = Field(default_factory=dict)
    graph_text: str = Field(default="")
    truncated: bool = Field(default=False)
    reference_only: bool = Field(default=True)
    warnings: list[str] = Field(default_factory=list)
    errors: list[str] = Field(default_factory=list)


# ================================================================
#  评测体系接口 schemas（§8.19 Phase 4）
# ================================================================

class EvalCaseItem(BaseModel):
    """评测用例数据项 — Java 传给 Python 的单个用例。"""
    case_id: int | None = Field(default=None, description="用例 ID")
    question: str = Field(..., description="评测问题")
    expected_doc_ids: str | None = Field(default=None, description="预期召回文档 ID（JSON 数组字符串）")
    expected_chunk_ids: str | None = Field(default=None, description="预期召回分块 ID（JSON 数组字符串）")
    expected_answer: str | None = Field(default=None, description="预期答案（answer 模式判官参考）")
    case_key: str | None = Field(default=None, description="用例业务键（gold 里的 case id，如 simple-001）")
    eval_mode: str | None = Field(default=None, description="用例评测模式：id / anchor / answer")
    anchor_json: str | dict | None = Field(default=None, description="anchor 模式的 {expected,forbidden,scope,cat}（JSON 字符串或对象）")


class EvalExecuteRequest(BaseModel):
    """评测执行请求 — Java 触发 Python 执行评测任务。"""
    caller: str = Field(default="java-control-plane")
    trace_id: str = Field(default="")
    task_code: str = Field(..., description="评测任务编码（EVAL-xxx）")
    dataset_id: int | None = Field(default=None, description="数据集 ID")
    kb_id: int | None = Field(default=None, description="评测目标知识库 ID")
    eval_config: str | None = Field(default=None, description="评测参数配置（JSON 字符串）")
    cases: list[EvalCaseItem] = Field(default_factory=list, description="评测用例列表")


class EvalExecuteResponse(BaseModel):
    """评测执行响应 — fire-and-forget 模式，立即返回受理状态。"""
    accepted: bool = Field(default=True)
    task_code: str = Field(default="")
    message: str = Field(default="accepted")


# ================================================================
#  导入前真实解析预览接口 schemas（P1.1）
# ================================================================

class ImportPreviewRequest(BaseModel):
    """Java 控制面发起的导入预览请求；正文或文件字节二选一。"""

    caller: str = Field(default="java-control-plane")
    trace_id: str = Field(default="")
    kb_id: str = Field(..., description="知识库 ID")
    preview_id: str = Field(..., description="预览草稿 ID，用于回传关联")
    parse_mode: str = Field(default="text", description="解析模式")
    file_name: str = Field(default="", description="文件名（用于扩展名识别）")
    raw_text: str | None = Field(default=None, description="文本/URL 抓取后的正文")
    raw_bytes_base64: str | None = Field(default=None, description="二进制文件 base64 编码")
    runtime_config: dict = Field(default_factory=dict, description="解析/分块运行时配置快照")


class ImportPreviewResponse(BaseModel):
    accepted: bool = Field(default=True)
    preview_id: str = Field(default="")
    result_summary: dict = Field(default_factory=dict, description="受控预览报告")
    error_code: str | None = Field(default=None)
    error_summary: str | None = Field(default=None)


# ================================================================
#  参数微调实验接口 schemas（评测设计文档 §10 三期）
# ================================================================

class TuningExecuteRequest(BaseModel):
    """微调执行请求 — Java 触发 Python 执行参数搜索任务。"""
    caller: str = Field(default="java-control-plane")
    trace_id: str = Field(default="")
    task_code: str = Field(..., description="微调任务编码（TUNE-xxx）")
    dataset_id: int | None = Field(default=None, description="数据集 ID")
    kb_id: int | None = Field(default=None, description="目标知识库 ID")
    search_space: str = Field(..., description="参数搜索空间（JSON 字符串）")
    n_trials: int = Field(default=10, ge=1, le=100, description="搜索试验次数")
    cases: list[EvalCaseItem] = Field(default_factory=list, description="评测用例列表")


class TuningExecuteResponse(BaseModel):
    """微调执行响应 — fire-and-forget 模式，立即返回受理状态。"""
    accepted: bool = Field(default=True)
    task_code: str = Field(default="")


# ================================================================
#  查询侧图片 OCR 接口 schemas（图文问答模式2）
# ================================================================

class OcrImageItem(BaseModel):
    """单张待 OCR 图片：base64（可带 data URI 前缀），mime 可选。"""
    base64: str = Field(..., description="图片内容 base64，可带 data:image/...;base64, 前缀")
    mime: str | None = Field(default=None, description="图片 MIME，可为空（从 data URI 解析或默认 image/png）")


class OcrRequest(InternalBaseRequest):
    """查询侧 OCR 请求：把 N 张图里的文字抽出来，供问答侧并入 query。"""
    images: list[OcrImageItem] = Field(..., min_length=1, description="待 OCR 图片列表")
    model_params: dict | None = Field(
        default=None,
        description="视觉模型配置（model/api_url/api_key/timeout），来自 Java 模型管理页解析后的明文；未传则保守降级为空结果",
    )


class OcrImageResult(BaseModel):
    """单张图片的 OCR 结果。"""
    index: int = Field(..., description="对应请求 images 下标")
    text: str = Field(default="", description="OCR 文字；无文字或失败为空串")
    ok: bool = Field(default=True, description="是否成功；失败时为 False 并给出 error")

    error: str | None = Field(default=None, description="失败原因（fail-soft，不阻断其他图片）")


class OcrResponse(BaseModel):
    """查询侧 OCR 响应：按图片顺序返回结果，并给出合并文字。"""
    results: list[OcrImageResult] = Field(default_factory=list)
    merged_text: str = Field(default="", description="按图片顺序合并的非空 OCR 文字，段落间以空行分隔")
    message: str = Field(default="accepted")
