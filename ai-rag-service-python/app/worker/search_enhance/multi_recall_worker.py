"""
多路召回 Worker（⚠️ 仅限评测/调优实验使用，非生产检索链路）

生产检索的多路召回由 Java 端 SearchDomainService 完成（设计中 Java 负责权限过滤 +
召回路由编排）。本模块仅供实验场做参数搜索、召回方案对比、A/B 测试使用，不接入
前端实际检索流程。

召回路径权重（五路，与 Java SearchDomainService 默认权重对齐）：
- vector: 0.50（向量语义召回）
- bm25:   0.35（关键词 BM25 召回）
- title:  0.15（标题召回）
- entity: 0.10（GraphRAG 实体锚定召回）
- tag:    0.05（标签召回，在 tags 字段做 match，与标题召回互补）

融合策略（recall(fusion_strategy=...) 可切换）：
- weighted（默认）：各路分数 max-norm 归一化后加权求和（与 Java SearchDomainService 对齐）
- rrf：Reciprocal Rank Fusion，只看排名、不依赖分数尺度（多源尺度不可比的 A/B 基线）
"""

import logging

from app.core.config import load_settings
from app.infra.model_clients import EmbeddingClient
from app.infra.neo4j_client import Neo4jClient
from app.infra.storage import OpenSearchClient, QdrantClient


logger = logging.getLogger(__name__)

_WEIGHT_VECTOR = 0.50
_WEIGHT_BM25 = 0.35
_WEIGHT_TITLE = 0.15
_WEIGHT_ENTITY = 0.10
_WEIGHT_TAG = 0.05
_MULTI_HIT_BONUS = 0.05

# 融合策略（recall(fusion_strategy=...) 可切换）
_FUSION_WEIGHTED = "weighted"
_FUSION_RRF = "rrf"
_RRF_K = 60  # RRF 平滑常数，业界默认 60

# 召回路径连续失败告警阈值（设计文档 §11.1 降级基线：依赖健康检查失败触发降级+告警）
_ALERT_CONSECUTIVE_FAILURES = 3

# 四路召回 + embedding 的运行时健康状态（模块级，全局唯一）
_recall_health = {
    "vector": {"consecutive_failures": 0, "total_failures": 0, "total_successes": 0, "degraded": False},
    "bm25": {"consecutive_failures": 0, "total_failures": 0, "total_successes": 0, "degraded": False},
    "title": {"consecutive_failures": 0, "total_failures": 0, "total_successes": 0, "degraded": False},
    "entity": {"consecutive_failures": 0, "total_failures": 0, "total_successes": 0, "degraded": False},
    "tag": {"consecutive_failures": 0, "total_failures": 0, "total_successes": 0, "degraded": False},
    "embedding": {"consecutive_failures": 0, "total_failures": 0, "total_successes": 0, "degraded": False},
}


def _record_recall_success(path: str) -> None:
    """记录某路召回成功，重置连续失败计数器。"""
    if path not in _recall_health:
        return
    h = _recall_health[path]
    h["total_successes"] += 1
    if h["consecutive_failures"] > 0:
        logger.info("【召回健康】%s 路径恢复 | 之前连续失败=%d 次", path, h["consecutive_failures"])
    h["consecutive_failures"] = 0
    h["degraded"] = False


def _record_recall_failure(path: str, detail: str = "") -> None:
    """记录某路召回失败，超过阈值时打 ERROR 触发告警。"""
    if path not in _recall_health:
        return
    h = _recall_health[path]
    h["consecutive_failures"] += 1
    h["total_failures"] += 1
    consecutive = h["consecutive_failures"]
    if consecutive >= _ALERT_CONSECUTIVE_FAILURES and not h["degraded"]:
        h["degraded"] = True
        logger.error(
            "【召回告警】%s 路径连续失败 %d 次，已触发降级 | detail=%s | total_failures=%d",
            path, consecutive, detail, h["total_failures"],
        )
    else:
        logger.warning(
            "【召回降级】%s 路径失败（连续=%d/%d）| detail=%s",
            path, consecutive, _ALERT_CONSECUTIVE_FAILURES, detail,
        )


def get_recall_health() -> dict:
    """返回各路召回运行时健康状态，供监控/健康检查端点消费。"""
    return {
        path: {
            "consecutive_failures": h["consecutive_failures"],
            "total_failures": h["total_failures"],
            "total_successes": h["total_successes"],
            "degraded": h["degraded"],
        }
        for path, h in _recall_health.items()
    }


class MultiRecallWorker:
    def __init__(self) -> None:
        settings = load_settings()
        self._qdrant = QdrantClient(
            url=settings.qdrant.url,
            collection=settings.qdrant.chunk_collection,
            vector_size=settings.qdrant.vector_size,
            distance=settings.qdrant.distance,
            api_key=settings.qdrant.api_key,
            timeout_ms=settings.qdrant.timeout_ms,
            enabled=settings.qdrant.enabled,
        )
        self._opensearch = OpenSearchClient(
            host=settings.search.host,
            port=settings.search.port,
            chunk_index=settings.search.chunk_index,
            username=settings.search.username,
            password=settings.search.password,
            use_ssl=settings.search.use_ssl,
            timeout_ms=settings.search.timeout_ms,
            enabled=settings.search.enabled,
        )
        self._embedding = EmbeddingClient(
            api_url=settings.model_services.embedding_api_url,
            model=settings.model_services.embedding_model,
            batch_size=settings.model_services.embedding_batch_size,
            timeout_ms=settings.model_services.embedding_timeout_ms,
            api_key=settings.model_services.embedding_api_key,
        )
        self._neo4j = Neo4jClient(
            settings.neo4j,
            embedding_client=self._embedding,
            qdrant_client=self._qdrant,
        )
        self._neo4j_enabled = settings.neo4j.enabled and settings.pipeline.enable_graph_rag
        self._vector_size = settings.qdrant.vector_size

    async def recall(
        self,
        query: str,
        kb_ids: list[str] | None = None,
        search_mode: str = "hybrid",
        top_k: int = 20,
        trace_id: str | None = None,
        filters: list[dict] | None = None,
        fusion_strategy: str = _FUSION_WEIGHTED,
        rrf_k: int = _RRF_K,
        tag_top_k: int | None = None,
    ) -> list[dict]:
        kb_str_ids = [str(k) for k in kb_ids] if kb_ids else None

        # P1 新增：转换过滤条件为 DSL 格式
        qdrant_filter = None
        opensearch_filter = None
        if filters:
            from app.core.search.filter_translator import FilterTranslator
            qdrant_filter = FilterTranslator.to_qdrant_filter(filters)
            opensearch_filter = FilterTranslator.to_opensearch_filter(filters)
            logger.info("【多路召回】过滤条件已转换 | trace_id=%s | filters_count=%d", trace_id, len(filters))

        # 1. 获取 query 向量
        query_vector = []
        if search_mode in ("vector", "hybrid"):
            try:
                vectors = await self._embedding.embed([query], trace_id=trace_id)
                if vectors and len(vectors[0]) > 0:
                    query_vector = vectors[0]
                    _record_recall_success("embedding")
                else:
                    _record_recall_failure("embedding", "返回空向量")
                    logger.warning("【多路召回】Embedding返回空向量 | trace_id=%s", trace_id)
            except Exception as e:
                _record_recall_failure("embedding", str(e)[:100])
                logger.warning("【多路召回】Embedding失败，跳过向量召回 | trace_id=%s | query=%.60s", trace_id, query[:60])

        # 2. 并发发起各路召回
        vector_hits: list[dict] = []
        bm25_hits: list[dict] = []
        title_hits: list[dict] = []
        entity_hits: list[dict] = []
        tag_hits: list[dict] = []

        if search_mode in ("vector", "hybrid") and query_vector:
            try:
                vector_hits = await self._qdrant.search_chunks(
                    query_vector, kb_str_ids, top_k=top_k,
                    extra_filter=qdrant_filter,
                )
                logger.info("【多路召回】向量召回完成 | trace_id=%s | 命中=%d", trace_id, len(vector_hits))
                _record_recall_success("vector")
            except Exception as e:
                _record_recall_failure("vector", str(e)[:100])
                logger.warning("【多路召回】向量召回失败，跳过")

        if search_mode in ("keyword", "hybrid"):
            try:
                # P1：传递 opensearch_filter 给 BM25 关键词检索
                bm25_extra = _extract_opensearch_extra_clauses(opensearch_filter)
                bm25_hits = await self._opensearch.search_chunks(
                    query, kb_str_ids, top_k=top_k,
                    extra_filters=bm25_extra,
                )
                logger.info("【多路召回】BM25召回完成 | trace_id=%s | 命中=%d", trace_id, len(bm25_hits))
                _record_recall_success("bm25")
            except Exception as e:
                _record_recall_failure("bm25", str(e)[:100])
                logger.warning("【多路召回】BM25召回失败，跳过")

        if search_mode in ("title_tag", "hybrid"):
            try:
                title_extra = _extract_opensearch_extra_clauses(opensearch_filter)
                title_hits = await self._opensearch.search_by_title(
                    query, kb_str_ids, top_k=top_k,
                    extra_filters=title_extra,
                )
                logger.info("【多路召回】标题召回完成 | 命中=%d", len(title_hits))
                _record_recall_success("title")
            except Exception as e:
                _record_recall_failure("title", str(e)[:100])
                logger.warning("【多路召回】标题召回失败，跳过")

        # 2.2 标签召回（title_tag / hybrid）— 与 Java SearchDomainService §3.9.6 对齐
        if search_mode in ("title_tag", "hybrid"):
            try:
                tag_extra = _extract_opensearch_extra_clauses(opensearch_filter)
                tag_hits = await self._opensearch.search_by_tags(
                    query, kb_str_ids, top_k=tag_top_k or top_k,
                    extra_filters=tag_extra,
                )
                logger.info("【多路召回】标签召回完成 | 命中=%d", len(tag_hits))
                _record_recall_success("tag")
            except Exception as e:
                _record_recall_failure("tag", str(e)[:100])
                logger.warning("【多路召回】标签召回失败，跳过")

        # 2.1 GraphRAG 实体锚定召回（从 Neo4j 检索与 query 中实体关联的分块）
        if self._neo4j_enabled and kb_str_ids:
            try:
                entity_names = _extract_entity_candidates(query)
                if entity_names:
                    neo4j_records = await self._neo4j.search_entity_chunks(
                        kb_str_ids, entity_names, top_k=top_k,
                    )
                    # 将 Neo4j 返回记录转换为统一 hit 格式
                    entity_hits = [
                        {
                            "chunk_id": r.get("chunk_id"),
                            "item_id": r.get("item_id"),
                            "kb_id": r.get("kb_id"),
                            "chunk_text": r.get("chunk_text", ""),
                            # 全文回退时有 match_score；精确匹配默认 0.85（后续归一化处理）
                            "score": r.get("match_score", 0.85),
                            "recall_source": "entity",
                            "entity_name": r.get("entity_name"),
                            "entity_type": r.get("entity_type"),
                        }
                        for r in neo4j_records
                    ]
                    logger.info(
                        "【多路召回】实体锚定召回完成 | trace_id=%s | candidates=%d | 命中=%d",
                        trace_id, len(entity_names), len(entity_hits),
                    )
                    _record_recall_success("entity")
                else:
                    logger.info("【多路召回】实体锚定召回跳过（query 中未提取到实体候选词）| trace_id=%s", trace_id)
            except Exception as e:
                _record_recall_failure("entity", str(e)[:100])
                logger.warning("【多路召回】实体锚定召回失败，跳过 | trace_id=%s", trace_id)

        # 3. 融合（策略可切换）
        if fusion_strategy == _FUSION_RRF:
            # RRF：只看各路排名，不依赖原始分数尺度（免疫离群值）
            merged = _fuse_by_rrf(
                {
                    "vector": vector_hits,
                    "bm25": bm25_hits,
                    "title": title_hits,
                    "entity": entity_hits,
                    "tag": tag_hits,
                },
                k=rrf_k,
            )
        else:
            # 默认 weighted：max-norm 归一化后加权求和（与 Java SearchDomainService 对齐）
            vector_hits = _normalise_scores(vector_hits)
            bm25_hits = _normalise_scores(bm25_hits)
            title_hits = _normalise_scores(title_hits)
            entity_hits = _normalise_scores(entity_hits)
            tag_hits = _normalise_scores(tag_hits)
            merged = _fuse_weighted(
                vector_hits, bm25_hits, title_hits, entity_hits, tag_hits,
                _WEIGHT_VECTOR, _WEIGHT_BM25, _WEIGHT_TITLE, _WEIGHT_ENTITY, _WEIGHT_TAG,
            )

        # 4. 按融合分数降序排列，返回 top_k
        results = sorted(merged.values(), key=lambda x: x["fused_score"], reverse=True)
        top_results = results[:top_k]

        # 统计各来源命中
        source_counts: dict[str, int] = {}
        for r in top_results:
            for src in r.get("recall_sources", []):
                source_counts[src] = source_counts.get(src, 0) + 1
        logger.info(
            "【多路召回】融合完成 | trace_id=%s | 去重后=%d | top_k=%d | 来源命中=%s",
            trace_id, len(results), len(top_results), source_counts,
        )

        return top_results


def _extract_opensearch_extra_clauses(opensearch_filter: dict | None) -> list[dict] | None:
    """从 FilterTranslator 的 OpenSearch 输出中提取 extra_filters 子句列表。

    FilterTranslator.to_opensearch_filter 返回 {"bool": {"must": [...]}}，
    而 OpenSearchClient.search_chunks / search_by_title 的 extra_filters
    参数期望的是裸子句列表（如 [{"term": {...}}, {"terms": {...}}]）。
    """
    if not opensearch_filter:
        return None
    must_clauses = opensearch_filter.get("bool", {}).get("must", [])
    return must_clauses if must_clauses else None


def _normalise_scores(hits: list[dict]) -> list[dict]:
    """分数归一化到 [0, 1]：除以该路最大值（与 Java SearchDomainService.normalizeScores 对齐）。

    仅当最大值 > 0 时才做除法；若全为 0/负分则不改动，避免把分数压成 0 或产生异常。
    """
    if not hits:
        return hits
    max_score = 0.0
    for h in hits:
        s = h.get("score", 0.0) or 0.0
        if s > max_score:
            max_score = s
    if max_score > 0.0:
        for h in hits:
            s = h.get("score", 0.0) or 0.0
            h["score"] = s / max_score
    return hits


def _fuse_weighted(vector_hits: list[dict], bm25_hits: list[dict],
                  title_hits: list[dict], entity_hits: list[dict], tag_hits: list[dict],
                  w_vector: float, w_bm25: float, w_title: float, w_entity: float, w_tag: float) -> dict[str, dict]:
    """weighted 融合：各路 max-norm 归一化后的分数加权求和（与 Java 对齐）。

    同一 chunk 多路命中额外 +_MULTI_HIT_BONUS（每多一路加一次）。
    """
    merged: dict[str, dict] = {}

    def _merge(hits: list[dict], channel: str, weight: float) -> None:
        for h in hits:
            cid = h.get("chunk_id") or h.get("item_id") or id(h)
            cid = str(cid)
            if cid not in merged:
                merged[cid] = {
                    "chunk_id": h.get("chunk_id"),
                    "item_id": h.get("item_id"),
                    "kb_id": h.get("kb_id"),
                    "title": h.get("title"),
                    "chunk_text": h.get("chunk_text", ""),
                    "chunk_type": h.get("chunk_type"),
                    "chunk_no": h.get("chunk_no", 0),
                    "section_title": h.get("section_title", ""),
                    "knowledge_type": h.get("knowledge_type", ""),
                    "source_type": h.get("source_type"),
                    "source_ref": h.get("source_ref"),
                    "source_url": h.get("source_url"),
                    "recall_sources": [channel],
                    "raw_scores": {channel: h.get("score", 0.0)},
                    "fused_score": weight * h.get("score", 0.0),
                }
            else:
                merged[cid]["recall_sources"].append(channel)
                merged[cid]["raw_scores"][channel] = h.get("score", 0.0)
                merged[cid]["fused_score"] += weight * h.get("score", 0.0)
                merged[cid]["fused_score"] += _MULTI_HIT_BONUS

    _merge(vector_hits, "vector", w_vector)
    _merge(bm25_hits, "bm25", w_bm25)
    _merge(title_hits, "title", w_title)
    _merge(entity_hits, "entity", w_entity)
    _merge(tag_hits, "tag", w_tag)
    return merged


def _fuse_by_rrf(channels: dict[str, list[dict]], k: int = 60) -> dict[str, dict]:
    """RRF（Reciprocal Rank Fusion）融合：只看各路排名，不依赖原始分数尺度。

    公式：score(d) = Σ 1 / (k + rank_i(d))，rank 为该 doc 在对应路结果列表中的位置（1-based）。
    k 默认 60，用于平滑极端排名差异。RRF 对分数离群值免疫，适合多源尺度不可比的 A/B 基线。
    多路命中天然获得更高融合分（每路各贡献一次倒数），故不再额外加 multi-hit bonus。
    """
    merged: dict[str, dict] = {}
    for channel, hits in channels.items():
        if not hits:
            continue
        for rank, h in enumerate(hits, start=1):
            cid = h.get("chunk_id") or h.get("item_id") or id(h)
            cid = str(cid)
            contribution = 1.0 / (k + rank)
            if cid not in merged:
                merged[cid] = {
                    "chunk_id": h.get("chunk_id"),
                    "item_id": h.get("item_id"),
                    "kb_id": h.get("kb_id"),
                    "title": h.get("title"),
                    "chunk_text": h.get("chunk_text", ""),
                    "chunk_type": h.get("chunk_type"),
                    "chunk_no": h.get("chunk_no", 0),
                    "section_title": h.get("section_title", ""),
                    "knowledge_type": h.get("knowledge_type", ""),
                    "source_type": h.get("source_type"),
                    "source_ref": h.get("source_ref"),
                    "source_url": h.get("source_url"),
                    "recall_sources": [channel],
                    "raw_scores": {channel: h.get("score", 0.0)},
                    "fused_score": contribution,
                }
            else:
                merged[cid]["recall_sources"].append(channel)
                merged[cid]["raw_scores"][channel] = h.get("score", 0.0)
                merged[cid]["fused_score"] += contribution
    return merged


_ENTITY_STOP_WORDS = {
    "的", "是", "了", "在", "和", "与", "或", "到", "对", "把", "被", "从", "让",
    "这", "那", "哪", "什么", "怎么", "如何", "为什么", "哪个", "有哪些",
    "一个", "一下", "一些", "一条", "一", "有", "没", "不", "都", "也",
    "可以", "能", "会", "要", "需要", "应该", "请", "帮", "给",
    "我", "你", "他", "她", "它", "们", "这个", "那个",
    "the", "a", "an", "is", "are", "was", "were", "of", "in", "on", "at", "to", "for",
    "with", "by", "from", "and", "or", "not", "this", "that", "what", "which",
    "who", "how", "where", "when", "why", "it", "its", "be", "has", "have",
    "查询", "查找", "搜索", "列出", "显示", "告诉我", "请问", "关于",
}

# 中文实体候选提取的最小/最大字符数
_ENTITY_MIN_CHARS = 2
_ENTITY_MAX_CHARS = 20


def _extract_entity_candidates(query: str) -> list[str]:
    """从用户查询中提取实体名称候选，用于 Neo4j 实体锚定检索。

    策略：
    1. jieba 精确模式分词
    2. 过滤停用词和过短/过长 token
    3. 英文/混合 token 保留原有逻辑（小写去重）
    返回去重后的候选列表（保留原始顺序）。
    """
    import re

    import jieba

    if not query or not query.strip():
        return []

    # 1. jieba 精确模式分词
    words = jieba.lcut(query.strip())

    candidates: list[str] = []
    seen: set[str] = set()
    alpha_re = re.compile(r'[a-zA-Z0-9_\-]')

    for word in words:
        word = word.strip()
        if not word:
            continue
        # 过滤过短/过长 token
        if len(word) < _ENTITY_MIN_CHARS or len(word) > _ENTITY_MAX_CHARS:
            continue
        # 过滤停用词
        if word in _ENTITY_STOP_WORDS:
            continue

        # 英文/混合 token（含字母数字下划线连字符）：小写去重
        if alpha_re.search(word):
            low = word.lower()
            if low not in seen:
                seen.add(low)
                candidates.append(word)
        else:
            # 纯中文 token：直接去重加入
            if word not in seen:
                seen.add(word)
                candidates.append(word)

    logger.debug("【实体候选】query=%.80s | candidates=%s", query, candidates[:20])
    return candidates[:20]  # 限制候选数量，避免 Neo4j IN 查询过大
