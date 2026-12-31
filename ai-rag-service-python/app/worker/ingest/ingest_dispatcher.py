"""
文档入库调度器。

设计依据：
- RAG文档处理链路设计文档（解析-清洗-分片）.md — 文档解析/清洗/分块
- RAG索引双写一致性与可靠性设计文档.md — Qdrant + OpenSearch 双写保护
- RAG异步任务与状态机设计文档.md — 任务回调 Java 通知
- RAG能力矩阵与分期落地清单.md §22 Graph RAG — 知识图谱构建

双写策略：Qdrant 先写，OpenSearch 后写，任一方失败 = 回滚 + 抛异常。
GraphRAG 写入在双写完成后异步执行，失败不阻断主流程。
"""

import asyncio
import hashlib
import logging
import os
from dataclasses import dataclass, field

from app.core.config import KnowledgeBaseRuntimeConfig, load_settings
from app.infra.storage import ObjectStorageClient, OpenSearchClient
from app.infra.vector_store import create_vector_store
from app.infra.model_clients import EmbeddingClient, MultimodalEmbeddingClient
from app.infra.neo4j_client import Neo4jClient
from app.worker.ingest.parser_service import ParserService
from app.worker.ingest.cleaner_service import CleanerService
from app.worker.ingest.chunk_service import ChunkService
from app.worker.ingest.chunk_quality import ChunkQualityChecker
from app.worker.ingest.code_entity_extractor import CodeEntityExtractor
from app.worker.ingest.content_security_scanner import ContentSecurityScanner
from app.worker.ingest.metadata_extractor import MetadataExtractor
from app.worker.ingest.graph_extract_worker import GraphExtractWorker


logger = logging.getLogger(__name__)


def is_deferred_effective(payload: dict) -> bool:
    """是否为「排期待生效」版本。

    仅当 payload 显式携带布尔 true 时才延迟生效；字符串 "true"/1 等一律按立即生效处理，
    避免调用方类型错位导致新版本悄悄不上线（fail-safe 到存量行为）。
    """
    return payload.get("deferEffective") is True


def build_stable_chunk_id(
    item_id: object,
    seq: int,
    section_title: str = "",
    chunk_text: str = "",
    version: int = 1,
) -> str:
    """生成基于内容的稳定 chunk_id，与任务码/时间戳无关。

    格式：
    - v1（存量/默认）：{item_id}-c{seq:04d}-{hash8} —— 与历史数据完全兼容，不改动存量 chunk_id。
    - v2+（多版本）：{item_id}-v{version}-c{seq:04d}-{hash8} —— 带版本段，

    为什么 v2+ 要带版本段：
      同一 item 的不同版本允许 chunk 共存于同一个 Qdrant collection / ES index，
      靠 is_effective 标记区分生效版本。若 chunk_id 不含版本，两个版本的同序号
      chunk 内容相同（如只有一处小改动，其余段落未变）时会算出相同 ID，
      Qdrant point_id = uuid5(chunk_id) 也相同 → 新版本覆盖旧版本向量，
      历史版本被破坏、无法回滚。带版本段后各版本 chunk_id 天然隔离。

    - 同一文档、同一版本、同一序号、同一正文+标题 → 永远同一个 ID（重建幂等）。
    - 内容变化 → hash 变化 → ID 变化（内容变了本就应重新评测）。
    - section_title 截断到 500 与 kb_item_chunk.section_title 列对齐，
      保证主入库与 reembed（从 MySQL 读回）算出的 hash 一致。
    """
    safe_item = str(item_id or "")
    title = (section_title or "")[:500]
    basis = f"{title}\n{chunk_text or ''}"
    digest = hashlib.sha256(basis.encode("utf-8")).hexdigest()[:8]
    ver = int(version or 1)
    if ver > 1:
        return f"{safe_item}-v{ver}-c{seq:04d}-{digest}"
    return f"{safe_item}-c{seq:04d}-{digest}"


@dataclass(slots=True)
class _WriteRecord:
    """跟踪双写副作用，用于局部失败时回滚。"""
    qdrant_chunk_ids: list[str] = field(default_factory=list)
    opensearch_chunk_ids: list[str] = field(default_factory=list)
    qdrant_degraded: bool = False
    opensearch_degraded: bool = False


def _write_degraded_summary(record: _WriteRecord) -> dict:
    """将双写降级状态汇总为回调详情字段，避免把未写入伪装成成功。"""
    replicas: list[str] = []
    if record.qdrant_degraded:
        replicas.append("qdrant")
    if record.opensearch_degraded:
        replicas.append("opensearch")
    return {"degraded": bool(replicas), "degradedReplicas": replicas}


class IngestDispatcher:
    @staticmethod
    def _resolve_semantic_llm_config(payload: dict) -> tuple[str, str, str]:
        """从任务 payload 读取 KB 级语义分块模型配置，返回 (apiUrl, model, apiKey)。

        未启用或配置缺失时返回空三元组，ChunkService 自动降级为段落分块。
        """
        semantic_config = payload.get("semanticChunkConfig")
        if not isinstance(semantic_config, dict) or not semantic_config.get("enabled"):
            return "", "", ""
        return (
            semantic_config.get("apiUrl") or "",
            semantic_config.get("model") or "",
            semantic_config.get("apiKey") or "",
        )

    def __init__(self) -> None:
        self._settings = load_settings()
        self._parser_service = ParserService()
        self._cleaner_service = CleanerService()
        self._chunk_service = ChunkService()
        self._quality_checker = ChunkQualityChecker()
        self._code_entity_extractor = CodeEntityExtractor()
        self._metadata_extractor = MetadataExtractor()
        # 内容安全扫描（PII/凭据）：默认关闭，避免改变既有入库行为
        self._security_scanner = ContentSecurityScanner(
            enabled=self._settings.pipeline.enable_content_security,
            mode=self._settings.pipeline.content_security_mode,
            max_findings=self._settings.pipeline.content_security_max_findings,
        )
        self._embedding_client = EmbeddingClient(
            api_url=self._settings.model_services.embedding_api_url,
            model=self._settings.model_services.embedding_model,
            batch_size=self._settings.model_services.embedding_batch_size,
            timeout_ms=self._settings.model_services.embedding_timeout_ms,
            api_key=self._settings.model_services.embedding_api_key,
            default_dim=self._settings.qdrant.vector_size,
        )
        # 多模态 Embedding 客户端（图片向量化，与文本共享向量空间）。
        # 客户端只作占位构造，实际模型/端点/密钥逐任务从 payload.multimodalEmbeddingConfig 解析；
        # 无任何环境变量兜底，未下发时链路按 runtime_config.multimodal_embedding_model 为空直接跳过。
        self._multimodal_embedding_client = MultimodalEmbeddingClient(
            api_url="",
            model="",
            timeout_ms=self._settings.model_services.embedding_timeout_ms,
            api_key=None,
            default_dim=self._settings.qdrant.vector_size,
        )
        self._object_storage_client = ObjectStorageClient(
            endpoint=self._settings.object_storage.endpoint,
            bucket=self._settings.object_storage.bucket,
            access_key=self._settings.object_storage.access_key,
            secret_key=self._settings.object_storage.secret_key,
            secure=self._settings.object_storage.secure,
            enabled=self._settings.object_storage.enabled,
        )
        self._qdrant_client = create_vector_store(self._settings)
        self._opensearch_client = OpenSearchClient(
            host=self._settings.search.host,
            port=self._settings.search.port,
            chunk_index=self._settings.search.chunk_index,
            username=self._settings.search.username,
            password=self._settings.search.password,
            use_ssl=self._settings.search.use_ssl,
            timeout_ms=self._settings.search.timeout_ms,
            enabled=self._settings.search.enabled,
            allow_memory_fallback=self._settings.pipeline.allow_in_memory_index_fallback,
        )
        # GraphRAG：知识图谱客户端
        self._neo4j_client = Neo4jClient(self._settings.neo4j)
        self._graph_extract_worker = GraphExtractWorker(
            llm_api_url=self._settings.model_services.llm_api_url,
            llm_model=self._settings.model_services.llm_model,
            llm_api_key=self._settings.model_services.llm_api_key or "",
            llm_timeout_ms=self._settings.model_services.llm_timeout_ms,
        )
        self._graph_rag_enabled = (
            self._settings.pipeline.enable_graph_rag
            and self._settings.neo4j.enabled
        )

    @staticmethod
    def _kb_graph_enabled(kb_config: dict | None) -> bool:
        """读取 KB 级图谱开关（enable_graph / enableGraph），缺省 False（关闭）。

        历史配置未带该字段时按关闭处理：图谱是可选增强，默认不应产生 Neo4j/LLM 开销。
        """
        if not kb_config:
            return False
        value = kb_config.get("enable_graph")
        if value is None:
            value = kb_config.get("enableGraph")
        return bool(value) if value is not None else False

    def _graph_enabled(self, kb_config: dict | None) -> bool:
        """部署级总闸 AND KB 级开关。

        部署级 _graph_rag_enabled = ENABLE_GRAPH_RAG and NEO4J_ENABLED：
        未部署 Neo4j 的环境即便 KB 打开也不会触碰图库；KB 关闭则整条图谱链路短路。
        """
        return self._graph_rag_enabled and self._kb_graph_enabled(kb_config)

    @staticmethod
    def _payload_kb_config(payload: dict | None) -> dict:
        """从任务 payload 中取出 KB 配置快照（兼容 configSnapshot / runtime_config）。"""
        if not payload:
            return {}
        cfg = payload.get("configSnapshot")
        if isinstance(cfg, dict):
            return cfg
        rc = payload.get("runtimeConfig") or payload.get("runtime_config")
        return rc if isinstance(rc, dict) else {}

    @staticmethod
    def _embedding_text(chunk: dict) -> str:
        """构造用于 embedding 的文本：标题路径 + 正文。

        标题背景对语义召回很关键——「订单超时怎么处理」这种块若只 embed 正文，
        缺少所属文档/章节语义；拼上 heading_path 能显著提升召回命中率。
        注意：只影响 embedding 输入，chunk['content']（存库原文）保持不变。
        """
        content = (chunk.get("content") or chunk.get("chunk_text") or "").strip()
        if not content:
            return content
        # 优先用切分/元数据提取产出的真实标题路径；否则退回 section_title / title
        heading = (
            chunk.get("heading_path")
            or chunk.get("section_title")
            or chunk.get("title")
            or ""
        ).strip()
        if not heading or heading in content:
            return content
        return f"{heading}\n{content}"

    @staticmethod
    def _embedding_text_digest(chunk: dict) -> str:
        """实际 embedding 输入文本的摘要，用于 chunk 级增量的精确匹配。"""
        return hashlib.sha256(
            IngestDispatcher._embedding_text(chunk).encode("utf-8")
        ).hexdigest()[:16]

    def _should_use_chunk_incremental(
        self,
        payload: dict,
        item_id: str | None,
        version_suffix: str,
        in_place_reindex: bool,
        defer_effective: bool,
    ) -> bool:
        """chunk 级增量仅允许在版本链主路径生效，与排期/蓝绿/就地重建完全互斥。"""
        explicit = payload.get("enableChunkIncremental")
        if explicit is not None:
            enabled = explicit is True
        else:
            enabled = bool(getattr(self._settings.pipeline, "enable_chunk_incremental", False))
        if not enabled or not item_id:
            return False
        if version_suffix or in_place_reindex or defer_effective or payload.get("fromChunks"):
            return False
        return True

    async def _embed_chunks_with_incremental(
        self,
        chunks: list[dict],
        runtime_config,
        trace_id: str,
        item_id: str,
    ) -> tuple[int, int, int]:
        """复用上一生效版本向量，仅对新增/变化分块调用 embedding。

        基线缺失、模型/配置指纹不匹配、向量维度不一致或任何异常，均整体回退全量。
        """
        try:
            baseline = await self._qdrant_client.fetch_effective_vectors(
                str(item_id),
                embedding_model=runtime_config.embedding_model,
                embedding_version=runtime_config.effective_config_version,
            )
            reused: dict[str, list[float]] = {}
            pending: list[dict] = []
            for chunk in chunks:
                digest = chunk.get("embedding_text_digest")
                if (chunk.get("chunk_type") != "image" and digest and digest in baseline
                        and chunk.get("chunk_id")):
                    reused[chunk["chunk_id"]] = baseline[digest]
                else:
                    pending.append(chunk)
            if not reused:
                raise RuntimeError("no reusable baseline vectors")
            embeddings = []
            if pending:
                embeddings = await self._embedding_client.embed(
                    [self._embedding_text(chunk) for chunk in pending],
                    knowledge_base_config=runtime_config.model_dump(),
                    trace_id=trace_id,
                )
                if len(embeddings) != len(pending):
                    raise RuntimeError("embedding count mismatch")
            expected_dim = len(embeddings[0]) if embeddings else len(next(iter(reused.values())))
            if expected_dim <= 0 or any(len(v) != expected_dim for v in reused.values()):
                raise RuntimeError("reused vector dimension mismatch")
            for chunk, embedding in zip(pending, embeddings):
                chunk["embedding"] = embedding
            for chunk in chunks:
                if chunk.get("chunk_id") in reused:
                    chunk["embedding"] = reused[chunk["chunk_id"]]
            logger.info(
                "【文档处理】分块级增量Embedding | trace_id=%s | item_id=%s | 复用=%d | 重算=%d | 维度=%d",
                trace_id, item_id, len(reused), len(pending), expected_dim,
            )
            return len(chunks), expected_dim, len(reused)
        except Exception as exc:
            logger.warning(
                "【文档处理】分块级增量不可用，回退全量Embedding | item_id=%s | err=%s",
                item_id, exc,
            )
            embeddings = await self._embedding_client.embed(
                [self._embedding_text(chunk) for chunk in chunks],
                knowledge_base_config=runtime_config.model_dump(),
                trace_id=trace_id,
            )
            for chunk, embedding in zip(chunks, embeddings):
                chunk["embedding"] = embedding
            actual_dim = len(embeddings[0]) if embeddings else 0
            return len(embeddings), actual_dim, 0

    async def _build_embedded_image_chunks(
        self,
        embedded_images: list[dict],
        *,
        item_id: str | None,
        kb_id: str | None,
        file_id: str | None,
        doc_title: str,
        item_title: str,
        runtime_config: KnowledgeBaseRuntimeConfig,
        source_type: str,
        source_ref: str,
        source_url: str,
        knowledge_type: str,
        item_ext_attrs: dict | None,
        task_code: str,
        content_version: int = 1,
        team_id: int | None = None,
        vision_config: dict | None = None,
        enable_vlm: bool = False,
        vlm_mode: str = "describe",
        vlm_max_images: int = 20,
    ) -> list[dict]:
        """把 PDF/PPT 内嵌图片落盘到 MinIO，并生成 image chunk。

        设计要点：
        - 存稳定 object_key（images/{itemId}/p{page}_{idx}_{hash}.{ext}），幂等；
        - chunk 自带可检索文本（文档标题 + 页码 + 图注占位），保证未配多模态模型时
          也能被文本 query 命中；配了多模态模型时可用图片字节向量化（调用方处理）；
        - 可选 VLM 描述 / OCR 增强：默认关闭，开启且具备多模态模型配置时，对前 N 张
          内嵌图片调用视觉模型，把描述或 OCR 文字并入 chunk_text 供文本检索命中；
          单张失败回退图注，不阻断主文本链路。
        """
        if not embedded_images:
            return []
        from app.worker.ingest.vision_ocr import (
            DESCRIBE_PROMPT, OCR_PROMPT, call_vision, resolve_vision_config,
        )

        vision_cfg = resolve_vision_config(vision_config, self._settings.pipeline)
        vlm_active = (
            enable_vlm
            and vision_cfg["enabled"]
            and bool(vision_cfg["model"])
            and bool(vision_cfg["api_url"])
            and vlm_max_images > 0
        )
        is_ocr_mode = (vlm_mode or "describe").lower() == "ocr"
        vlm_prompt = OCR_PROMPT if is_ocr_mode else DESCRIBE_PROMPT
        vlm_max_tokens = 1024 if is_ocr_mode else 300
        processed_vlm = 0
        image_chunks: list[dict] = []
        for idx, img in enumerate(embedded_images):
            try:
                data = img.get("data") or b""
                if not data:
                    continue
                ext = (img.get("ext") or "png").lower().lstrip(".")
                digest = hashlib.sha256(data).hexdigest()[:12]
                page = img.get("page") or 0
                object_key = f"images/{item_id or 'unknown'}/p{page}_{idx}_{digest}.{ext}"
                await self._object_storage_client.save_bytes(
                    object_key, data, content_type=self._image_content_type(ext)
                )

                caption = f"[文档内图片 第{page}页]"
                chunk_text = f"{item_title or doc_title} {caption}"
                if vlm_active and processed_vlm < vlm_max_images:
                    processed_vlm += 1
                    try:
                        description = await call_vision(
                            data,
                            f"p{page}.{ext}",
                            api_url=vision_cfg["api_url"],
                            model=vision_cfg["model"],
                            api_key=vision_cfg["api_key"],
                            timeout=vision_cfg["timeout"],
                            prompt=vlm_prompt,
                            max_tokens=vlm_max_tokens,
                            normalize_no_text=True,
                        )
                        if description:
                            chunk_text = f"{chunk_text}\n{description[:800]}"
                    except Exception as exc:
                        logger.warning(
                            "【文档处理】单张内嵌图片 VLM/OCR 失败，保留图注 | task_code=%s | page=%s | err=%s",
                            task_code, page, exc,
                        )
                image_chunk = {
                    "item_id": item_id,
                    "kb_id": kb_id,
                    "file_id": file_id,
                    "chunk_type": "image",
                    "chunk_text": chunk_text,
                    "content": chunk_text,
                    "section_title": caption,
                    "title": caption,
                    "item_title": item_title or doc_title,
                    "image_object_key": object_key,
                    "source_page": page,
                    "embedding_model": runtime_config.embedding_model,
                    "embedding_version": runtime_config.effective_config_version,
                    "version_no": content_version,
                    "is_effective": 1,
                    # 临时字段：供配了多模态模型时向量化，不写入 payload（白名单构造）
                    "_image_bytes": data,
                    "_image_ext": ext,
                }
                if source_type:
                    image_chunk["source_type"] = source_type
                if source_ref:
                    image_chunk["source_ref"] = source_ref
                if source_url:
                    image_chunk["source_url"] = source_url
                if knowledge_type:
                    image_chunk["knowledge_type"] = knowledge_type
                if item_ext_attrs:
                    image_chunk["ext_attrs"] = item_ext_attrs
                if team_id is not None:
                    image_chunk["team_id"] = team_id
                image_chunks.append(image_chunk)
            except Exception as exc:
                logger.warning(
                    "【文档处理】单张内嵌图片落盘失败，跳过 | task_code=%s | page=%s | err=%s",
                    task_code, img.get("page"), exc,
                )
        if image_chunks:
            logger.info(
                "【文档处理】内嵌图片已落盘 | task_code=%s | 图片数=%d",
                task_code, len(image_chunks),
            )
        return image_chunks

    @staticmethod
    def _parse_team_id(value) -> int | None:
        """把可选的团队归属字段安全转为 int；缺失/非法返回 None（不猜测默认团队）。"""
        if value is None or isinstance(value, bool):
            return None
        if isinstance(value, int):
            return value
        if isinstance(value, str):
            text = value.strip()
            if not text:
                return None
            try:
                return int(text)
            except ValueError:
                return None
        return None

    async def _resolve_kb_team_id(self, mysql_client, kb_id) -> int | None:
        """按知识库回查所属团队（知识库是团队归属的权威来源）；客户端无此方法时返回 None。"""
        getter = getattr(mysql_client, "get_kb_team_id", None)
        if getter is None:
            return None
        try:
            raw = getter(kb_id)
            if asyncio.iscoroutine(raw) or asyncio.isfuture(raw):
                raw = await raw
            return self._parse_team_id(raw)
        except Exception as exc:  # noqa: BLE001 - 归属兜底失败不阻断主链路
            logger.warning("【文档处理】按知识库回查团队归属失败 | kb_id=%s | err=%s", kb_id, str(exc)[:100])
            return None

    @staticmethod
    def _image_content_type(ext: str) -> str:
        return {
            "jpg": "image/jpeg", "jpeg": "image/jpeg", "png": "image/png",
            "gif": "image/gif", "bmp": "image/bmp", "tif": "image/tiff",
            "tiff": "image/tiff", "webp": "image/webp",
        }.get(ext, "application/octet-stream")

    def _resolve_runtime_config(self, payload: dict) -> KnowledgeBaseRuntimeConfig:
        config_snapshot = payload.get("configSnapshot") or {}
        effective_version = payload.get("effectiveConfigVersion", "draft")
        if not isinstance(effective_version, str):
            effective_version = str(effective_version)

        # Known config keys from KnowledgeBaseRuntimeConfig (excluding raw_extra)
        _known_keys = {
            "embeddingModel", "embeddingDimension", "rerankerModel", "fileProcessingModel",
            "chunkStrategy", "chunkSize", "overlapSize", "chunkSeparator",
            "tableChunkStrategy", "faqChunkStrategy", "titlePriorityEnabled",
            "sourcePageBackfillEnabled",
            "cleanLevel", "removeHeadersFooters", "removeTocNoise", "fixBrokenLines",
            "unifyFullwidthChars", "removeSpecialSymbols", "normalizeListMarkers",
            "removeDuplicateParagraphs",
            "multimodalModel", "multimodalEmbeddingModel",
            "multimodalEmbeddingApiUrl", "multimodalEmbeddingApiKey",
            "enableGraph",
        }
        raw_extra = {k: v for k, v in config_snapshot.items() if k not in _known_keys}

        # 文本 Embedding 完整配置由 Java 从 kb_model 解析后随 payload 下发（不再读配置文件/环境变量兜底）。
        embedding_config = payload.get("embeddingConfig") or {}
        embedding_model = (
            embedding_config.get("model")
            or config_snapshot.get("embeddingModel")
            or ""
        )
        embedding_api_url = embedding_config.get("apiUrl") or None
        embedding_api_key = embedding_config.get("apiKey") or None

        # 每模型限流：优先取 kb_model.ext_config 下发值，回退 KB 快照里的旧字段。
        def _limit(value: object, default: int = 0) -> int:
            try:
                parsed = int(value) if value is not None else default
                return max(0, parsed)
            except (ValueError, TypeError):
                return default

        ext = embedding_config.get("extConfig") or {}
        if not isinstance(ext, dict):
            ext = {}

        # 多模态 Embedding（图片向量化）：只认 Java 从 kb_model 解析后随 payload 下发的
        # multimodalEmbeddingConfig；缺失或 enabled=false 即关闭，不再回退任何环境变量/快照旧字段。
        mm_config = payload.get("multimodalEmbeddingConfig")
        if isinstance(mm_config, dict) and bool(mm_config.get("enabled")) and bool(mm_config.get("model")):
            mm_model = mm_config.get("model")
            mm_api_url = mm_config.get("apiUrl")
            mm_api_key = mm_config.get("apiKey")
        else:
            mm_model = None
            mm_api_url = None
            mm_api_key = None

        return KnowledgeBaseRuntimeConfig(
            effective_config_version=effective_version,
            embedding_model=embedding_model,
            embedding_api_url=embedding_api_url,
            embedding_api_key=embedding_api_key,
            embedding_dimension=int(config_snapshot.get("embeddingDimension", self._settings.qdrant.vector_size)),
            embedding_max_concurrency=_limit(
                ext.get("maxConcurrency", embedding_config.get("maxConcurrency"))
            ),
            embedding_qps=_limit(ext.get("qps", embedding_config.get("qps"))),
            reranker_model=config_snapshot.get("rerankerModel", self._settings.model_services.rerank_model),
            file_processing_model=config_snapshot.get("fileProcessingModel"),
            chunk_strategy=config_snapshot.get("chunkStrategy", self._settings.pipeline.chunk_default_strategy),
            chunk_size=int(config_snapshot.get("chunkSize", self._settings.pipeline.chunk_max_chars)),
            overlap_size=int(config_snapshot.get("overlapSize", int(self._settings.pipeline.chunk_max_chars * self._settings.pipeline.chunk_overlap_ratio))),
            chunk_separator=config_snapshot.get("chunkSeparator", self._settings.pipeline.chunk_default_separator),
            table_chunk_strategy=config_snapshot.get("tableChunkStrategy", ""),
            faq_chunk_strategy=config_snapshot.get("faqChunkStrategy", ""),
            title_priority_enabled=config_snapshot.get("titlePriorityEnabled", True),
            source_page_backfill_enabled=config_snapshot.get("sourcePageBackfillEnabled", False),
            clean_level=config_snapshot.get("cleanLevel", "standard"),
            remove_headers_footers=config_snapshot.get("removeHeadersFooters", True),
            remove_toc_noise=config_snapshot.get("removeTocNoise", True),
            fix_broken_lines=config_snapshot.get("fixBrokenLines", True),
            unify_fullwidth_chars=config_snapshot.get("unifyFullwidthChars", True),
            remove_special_symbols=config_snapshot.get("removeSpecialSymbols", True),
            normalize_list_markers=config_snapshot.get("normalizeListMarkers", True),
            remove_duplicate_paragraphs=config_snapshot.get("removeDuplicateParagraphs", True),
            multimodal_model=config_snapshot.get("multimodalModel"),
            multimodal_embedding_model=mm_model,
            multimodal_embedding_api_url=mm_api_url,
            multimodal_embedding_api_key=mm_api_key,
            enable_graph=bool(config_snapshot.get("enableGraph", False)),
            raw_extra=raw_extra,
        )

    @staticmethod
    def _declared_name_resolution_config(graph_config: dict | None) -> tuple[str, list[str]] | None:
        """解析结构化来源显式传入的声明名称解析配置。

        通用入库链路不识别任何来源的 ID 格式；调用方必须明确给出来源 namespace
        和候选 external IDs，缺失或非法配置一律跳过。
        """
        if not isinstance(graph_config, dict):
            return None
        resolution = graph_config.get("canonicalNameResolution")
        if not isinstance(resolution, dict) or resolution.get("enabled") is not True:
            return None
        source_namespace = resolution.get("sourceNamespace")
        external_ids = resolution.get("externalIds")
        if not isinstance(source_namespace, str) or not isinstance(external_ids, list):
            return None
        source_namespace = source_namespace.strip()
        candidate_ids = sorted({
            value.strip()
            for value in external_ids
            if isinstance(value, str) and value.strip()
        })
        if not source_namespace or not candidate_ids:
            return None
        return source_namespace, candidate_ids

    async def _resolve_declared_inferred_names(
        self,
        *,
        kb_id: str,
        entities: list[dict],
        relations: list[dict],
        links: list[dict],
        task_code: str,
        graph_config: dict | None,
    ) -> None:
        """按结构化来源显式配置 best-effort 规范 inferred 图展示名称。

        ``externalIds`` 是候选的当前抽取名称而非 ID 格式提示；仅精确匹配才会替换。查询失败
        或无映射时保留原始推断图名称，保证 GraphRAG 主链路不因该增强能力失败。
        """
        resolution = self._declared_name_resolution_config(graph_config)
        if resolution is None:
            return
        source_namespace, external_ids = resolution
        try:
            name_mapping = await self._neo4j_client.resolve_declared_entity_names(
                kb_id=kb_id,
                source_namespace=source_namespace,
                external_ids=external_ids,
            )
            replacements = self._apply_declared_name_mapping(
                entities, relations, links, name_mapping
            )
            logger.info(
                "【GraphRAG】声明名称解析 | task_code=%s | namespace=%s | candidates=%d | resolved=%d | replacements=%d",
                task_code, source_namespace, len(external_ids), len(name_mapping), replacements,
            )
        except Exception as exc:
            logger.warning(
                "【GraphRAG】声明名称解析失败，保留自动抽取名称 | task_code=%s | namespace=%s | candidates=%d | error=%s",
                task_code, source_namespace, len(external_ids), str(exc)[:200],
            )

    @staticmethod
    def _apply_declared_name_mapping(
        entities: list[dict],
        relations: list[dict],
        links: list[dict],
        name_mapping: dict[str, str],
    ) -> int:
        """在写入 inferred 图前同步改写实体、边端点和 chunk 链接。

        映射键必须与当前抽取名称精确相等；三类视图一并改写，避免 Neo4j 实体、关系端点和
        Chunk 链接因只替换部分名称而失去一致性。
        """
        if not name_mapping:
            return 0
        replacements = 0
        for entity in entities:
            name = entity.get("name")
            if name in name_mapping:
                entity["name"] = name_mapping[name]
                replacements += 1
        for relation in relations:
            for field_name in ("from_name", "to_name"):
                name = relation.get(field_name)
                if name in name_mapping:
                    relation[field_name] = name_mapping[name]
                    replacements += 1
        for link in links:
            name = link.get("entity_name")
            if name in name_mapping:
                link["entity_name"] = name_mapping[name]
                replacements += 1
        return replacements

    async def _protected_dual_write(
        self,
        chunks: list[dict],
        item_id: str | None,
        kb_id: str | None,
        task_code: str,
        mysql_client: object | None,
        version_suffix: str = "",
    ) -> _WriteRecord:
        """先写 Qdrant 再写 OpenSearch，任一路失败回滚另一路 + 写补偿记录。

        大文档（最多 5000 块）按 100 块分批双写，避免单次索引请求体过大或超时；
        每批内部仍保持「Qdrant → OpenSearch → 失败回滚」语义，chunk_id 稳定故重试幂等。
        """
        if len(chunks) > 100:
            merged = _WriteRecord()
            for start in range(0, len(chunks), 100):
                part = await self._protected_dual_write(
                    chunks[start:start + 100], item_id, kb_id, task_code, mysql_client,
                    version_suffix=version_suffix,
                )
                merged.qdrant_chunk_ids.extend(part.qdrant_chunk_ids)
                merged.opensearch_chunk_ids.extend(part.opensearch_chunk_ids)
                merged.qdrant_degraded = merged.qdrant_degraded or part.qdrant_degraded
                merged.opensearch_degraded = merged.opensearch_degraded or part.opensearch_degraded
            return merged
        chunk_ids = [chunk.get("chunk_id", "") for chunk in chunks]
        record = _WriteRecord()

        # 步骤1: 写入 Qdrant
        logger.info("【双写】→ 第1步 Qdrant | task_code=%s | chunks=%d", task_code, len(chunks))
        try:
            qdrant_written = await self._qdrant_client.upsert_chunks(chunks, version_suffix=version_suffix)
            if qdrant_written == 0 and chunk_ids:
                record.qdrant_degraded = True
                logger.warning("【双写】Qdrant 未实际写入，标记 degraded | task_code=%s", task_code)
            else:
                record.qdrant_chunk_ids = chunk_ids
                logger.info("【双写】Qdrant 写入成功 | task_code=%s | chunk_ids_count=%d", task_code, len(chunk_ids))
        except Exception:
            logger.exception("【双写】Qdrant 写入失败 | task_code=%s", task_code)
            raise

        # 步骤2: 写入 OpenSearch
        logger.info("【双写】→ 第2步 OpenSearch | task_code=%s | chunks=%d", task_code, len(chunks))
        try:
            opensearch_written = await self._opensearch_client.index_chunks(chunks, version_suffix=version_suffix)
            if opensearch_written == 0 and chunk_ids:
                record.opensearch_degraded = True
                logger.warning("【双写】OpenSearch 未实际写入，标记 degraded | task_code=%s", task_code)
            else:
                record.opensearch_chunk_ids = chunk_ids
                logger.info("【双写】OpenSearch 写入成功 | task_code=%s | chunk_ids_count=%d", task_code, len(chunk_ids))
        except Exception as e:
            logger.error("【双写】OpenSearch 写入失败，回滚 Qdrant | task_code=%s", task_code)
            try:
                await self._qdrant_client.delete_by_ids(record.qdrant_chunk_ids)
                logger.info("【双写】Qdrant 回滚成功 | task_code=%s", task_code)
            except Exception:
                logger.exception("【双写】Qdrant 回滚也失败，写补偿记录 | task_code=%s", task_code)
                if mysql_client is not None:
                    try:
                        await mysql_client.write_compensation_record(
                            item_id=item_id,
                            kb_id=kb_id,
                            chunk_ids=record.qdrant_chunk_ids,
                            replica_type="qdrant",
                            reason=f"OpenSearch write failed: {repr(e)[:200]}",
                            task_code=task_code,
                        )
                    except Exception:
                        logger.exception("【双写】补偿记录写入失败 | task_code=%s", task_code)
            raise

        return record

    async def handle_task(
        self,
        task: dict,
        mysql_client: object | None = None,
        trace_id: str | None = None,
        stage_reporter=None,
    ) -> dict:
        """处理文档入库任务。

        stage_reporter: 可选的 async callable(stage, status, progress, metrics=None)，
        由 TaskConsumer 注入用于上报阶段时间线；缺省时阶段追踪静默降级。
        """
        async def report(stage: str, status: str, progress: int, metrics: dict | None = None) -> None:
            if stage_reporter is None:
                return
            try:
                await stage_reporter(stage, status, progress, metrics)
            except Exception:  # noqa: BLE001 - 阶段上报不阻断主流程
                logger.exception("【阶段上报】回调异常（已忽略）| task_code=%s | stage=%s", task_code, stage)

        payload = task.get("payload", {})
        raw_text: str = payload.get("rawText", "")
        object_key: str | None = payload.get("objectKey")
        parse_mode: str = payload.get("parseMode", "text")
        item_id = payload.get("itemId") or task.get("item_id")
        kb_id = payload.get("kbId") or task.get("kb_id")
        file_id = payload.get("fileId") or task.get("file_id")
        task_code = task.get("task_code", "")
        # 团队归属：Java 下发 payload.teamId（知识库所属团队，权威来源），分片入库与索引 payload 均冗余该字段
        team_id = self._parse_team_id(payload.get("teamId"))
        # 内容版本号：Java 在 create/update/sync 时递增 current_version 后写入 payload。
        # 缺省 1 保持存量任务与旧调用方完全兼容（v1 chunk_id 格式不变）。
        content_version = payload.get("contentVersion", 1)
        try:
            content_version = int(content_version)
        except (TypeError, ValueError):
            content_version = 1
        if content_version < 1:
            content_version = 1

        # 定时生效排期（deferEffective=true）：新版本 chunk 以 is_effective=0 入库，
        # 且跳过第 7.5 步的生效翻转——旧版本保持生效，直到 Java 定时调度器到点投递
        # ROLLBACK 翻转任务。缺省 False 保持存量入库「写完即生效」行为完全不变。
        defer_effective = is_deferred_effective(payload)
        scheduled_effective_at = payload.get("effectiveAt")

        # 切片编辑触发的 re-embed：直接从 MySQL 读 chunk 文本，跳过解析/清洗/分块
        if payload.get("fromChunks") and item_id and mysql_client:
            return await self._reembed_from_chunks(task, mysql_client)

        target_version: str = payload.get("targetVersion", "")
        # 就地重建：写回在线集合（alias 指向的集合），不写版本后缀集合。
        # version_suffix 只用于「蓝绿 alias 切换」路径；单条目 reindex 若写版本集合，
        # 该集合仅含本条目 chunk，切 alias 会让其它条目不可见，且现场从未真正切 alias。
        in_place_reindex = bool(payload.get("inPlaceReindex"))
        version_suffix = "" if in_place_reindex else (f"-v{target_version}" if target_version else "")
        runtime_config = self._resolve_runtime_config(payload)
        short_name = object_key.rsplit("/", 1)[-1] if object_key else raw_text[:50].replace("\n", " ") if raw_text else "无内容"

        logger.info(
            "【文档处理】开始 | trace_id=%s | task_code=%s | item_id=%s | 文件=%s | parse_mode=%s | "
            "chunk_strategy=%s | chunk_size=%d",
            trace_id, task_code, item_id or "-", short_name, parse_mode,
            runtime_config.chunk_strategy, runtime_config.chunk_size,
        )
        await report("queued", "success", 100, {"itemId": str(item_id) if item_id else ""})

        # 如果 payload 中没有 object_key，从 MySQL 按 item_id 回查
        item_meta = None
        if not raw_text and not object_key and item_id and mysql_client:
            try:
                item_meta = await mysql_client.get_item_metadata(str(item_id))
                if item_meta:
                    object_key = item_meta.get("object_key")
                    if not parse_mode or parse_mode == "text":
                        parse_mode = item_meta.get("parse_mode", "text")
                    if not kb_id:
                        kb_id = item_meta.get("kb_id")
                    if not file_id:
                        file_id = item_meta.get("file_id")
                    if team_id is None:
                        team_id = self._parse_team_id(item_meta.get("team_id"))
                    logger.info(
                        "【文档处理】从DB回查元数据 | task_code=%s | object_key=%s | parse_mode=%s | kb_id=%s",
                        task_code, object_key, parse_mode, kb_id or "-",
                    )
            except Exception as exc:
                logger.warning(
                    "【文档处理】DB回查失败，继续使用默认值 | task_code=%s | 错误=%s",
                    task_code, str(exc)[:100],
                )

        # 兜底解析团队归属：payload / item 元数据均缺失时，按 kb_id 回查知识库所属团队。
        # 仅当客户端提供该方法时调用；查不到则保持 None（不猜测默认团队）。
        if team_id is None and kb_id and mysql_client:
            team_id = await self._resolve_kb_team_id(mysql_client, kb_id)

        # API 文本条目重建时，rawText 可能为空，需要依赖 objectKey 恢复原文。
        # 两者都缺失说明源内容已不可恢复，不能伪装为空文档继续分块。
        if not raw_text and not object_key:
            raise RuntimeError(f"SOURCE_CONTENT_MISSING: task_code={task_code}, item_id={item_id}")

        # 根据文件扩展名自动修正 parse_mode（兼容旧数据 parse_mode=text 的情况）
        # 映射与预览链路共用 ParserService.fix_parse_mode，避免两条链路行为漂移
        parse_mode = ParserService.fix_parse_mode(parse_mode, object_key)

        # ===== 第1步: 下载文件 =====
        # 二进制大文件（如一两百兆 PDF）流式落临时文件，避免整份字节常驻 worker 内存。
        file_bytes: bytes | None = None
        file_path = None
        if not raw_text and object_key:
            logger.info("【文档处理】→ 第1步: 下载文件 | task_code=%s | object_key=%s", task_code, object_key)
            await report("download", "running", 10)
            if ParserService.is_binary_mode(parse_mode):
                ext = "." + object_key.rsplit(".", 1)[-1].lower() if "." in object_key else ".bin"
                file_path = await self._object_storage_client.load_file(object_key, suffix=ext[:16])
                size = file_path.stat().st_size
                logger.info("【文档处理】下载完成（二进制临时文件）| task_code=%s | 大小=%d bytes | path=%s",
                            task_code, size, file_path)
            else:
                raw_text = await self._object_storage_client.load_text(object_key)
                logger.info("【文档处理】下载完成（文本）| task_code=%s | 长度=%d chars", task_code, len(raw_text))
            await report("download", "success", 100, {
                "bytes": (file_path.stat().st_size if file_path else (len(file_bytes) if file_bytes else len(raw_text or "")))
            })
        else:
            await report("download", "skipped", 100)

        # 解析侧第二道大小闸：与 Java 上传上限保持同口径（默认 300MB），
        # 直接调 Python 内部任务或手工改配置时防止超大文件打爆 worker。
        max_parse_mb = getattr(self._settings.pipeline, "parse_max_file_size_mb", 300) or 300
        downloaded_bytes = (
            file_path.stat().st_size if file_path is not None
            else (len(file_bytes) if file_bytes else len((raw_text or "").encode("utf-8")))
        )
        if downloaded_bytes > max_parse_mb * 1024 * 1024:
            if file_path is not None:
                file_path.unlink(missing_ok=True)
            raise ValueError(
                f"FILE_TOO_LARGE: file size {downloaded_bytes} bytes exceeds parse limit {max_parse_mb} MB"
            )

        # 重复文件检查（大文件流式计算 SHA256，不整份读入内存）
        if kb_id and mysql_client:
            file_hash = None
            try:
                if file_path is not None:
                    digest = hashlib.sha256()
                    with file_path.open("rb") as fp:
                        for chunk in iter(lambda: fp.read(1024 * 1024), b""):
                            digest.update(chunk)
                    file_hash = digest.hexdigest()
                elif file_bytes:
                    file_hash = hashlib.sha256(file_bytes).hexdigest()
                elif raw_text:
                    file_hash = hashlib.sha256(raw_text.encode("utf-8")).hexdigest()
            except Exception as exc:
                logger.warning("【文档处理】重复文件哈希计算失败，跳过查重 | task_code=%s | err=%s", task_code, exc)
            if file_hash:
                dup_item_id = await mysql_client.check_duplicate_by_hash(kb_id, file_hash)
                if dup_item_id:
                    logger.info(
                        "【文档处理】检测到重复文件，跳过处理 | task_code=%s | 重复item_id=%s | hash=%.16s...",
                        task_code, dup_item_id, file_hash,
                    )
                    if file_path is not None:
                        file_path.unlink(missing_ok=True)
                    return {
                        "taskCode": task_code,
                        "taskType": task.get("task_type"),
                        "status": "duplicate",
                        "existingItemId": dup_item_id,
                        "itemId": item_id,
                        "kbId": kb_id,
                    }
                payload["fileHash"] = file_hash

        filename = object_key.rsplit("/", 1)[-1] if object_key else "unknown"

        # ===== 第2步: 文档解析 =====
        # 从 task payload 注入多模态配置（来自 Java 端已解析的 API Key）
        # pdf 模式同样需要：扫描件 PDF 无文本层时，用多模态模型逐页 OCR 回填正文。
        multimodal_config = payload.get("multimodalConfig")
        if multimodal_config and parse_mode in ("mixed", "ocr", "pdf"):
            parser = self._parser_service._registry.get_parser(parse_mode)
            if hasattr(parser, "apply_multimodal_overrides"):
                parser.apply_multimodal_overrides(multimodal_config)
                logger.info(
                    "【文档处理】注入多模态配置 | task_code=%s | parse_mode=%s | enabled=%s",
                    task_code, parse_mode, multimodal_config.get("enabled", False),
                )
        # 音频 ASR：KB 页面开关 + asr 模型，经 payload.asrConfig 下发（覆盖部署级 env 默认）
        asr_config = payload.get("asrConfig")
        if isinstance(asr_config, dict) and ParserService.is_audio_mode(parse_mode):
            self._parser_service.apply_asr_overrides(asr_config)
            logger.info(
                "【文档处理】注入ASR配置 | task_code=%s | parse_mode=%s | enabled=%s",
                task_code, parse_mode, asr_config.get("enabled", False),
            )

        logger.info(
            "【文档处理】→ 第2步: 文档解析 | task_code=%s | parse_mode=%s | 文件=%s",
            task_code, parse_mode, filename,
        )
        await report("parse", "running", 10)
        try:
            if file_path is not None and ParserService.is_binary_mode(parse_mode):
                parsed = await self._parser_service.parse_source(
                    file_path, parse_mode=parse_mode, filename=filename,
                )
            elif file_bytes and ParserService.is_binary_mode(parse_mode):
                parsed = await self._parser_service.parse_source(
                    file_bytes, parse_mode=parse_mode, filename=filename,
                )
            elif raw_text:
                parsed = await self._parser_service.parse_text(raw_text, parse_mode=parse_mode, filename=filename)
            else:
                logger.warning("【文档处理】无可用内容，使用空文档 | task_code=%s", task_code)
                parsed = {"title": filename or "Empty Document", "raw_text": "", "sections": []}
        finally:
            # 临时文件仅在解析阶段需要；小图片多模态嵌入回读一次字节，其余场景不保留大字节。
            if file_path is not None:
                try:
                    if parse_mode == "mixed" and file_path.stat().st_size <= 20 * 1024 * 1024:
                        file_bytes = file_path.read_bytes()
                finally:
                    file_path.unlink(missing_ok=True)
                    file_path = None

        if payload.get("title"):
            parsed["title"] = payload["title"]

        doc_title = parsed.get("title", filename or "未命名文档")
        logger.info(
            "【文档处理】解析完成 | task_code=%s | 标题=%s | 原文长度=%d",
            task_code, doc_title, len(parsed.get("raw_text", "")),
        )
        await report("parse", "success", 100, {"characters": len(parsed.get("raw_text", "")), "title": doc_title[:80]})

        # ===== 第3步: 文本清洗 =====
        logger.info("【文档处理】→ 第3步: 文本清洗 | task_code=%s", task_code)
        await report("clean", "running", 10)
        cleaning_rules = runtime_config.raw_extra.get("cleaning_rules")
        preserve_markers = runtime_config.raw_extra.get("preserve_markers")
        cleaned = await self._cleaner_service.clean_document(
            parsed,
            cleaning_rules=cleaning_rules,
            preserve_markers=preserve_markers,
            remove_headers_footers=runtime_config.remove_headers_footers,
            remove_toc_noise=runtime_config.remove_toc_noise,
            fix_broken_lines=runtime_config.fix_broken_lines,
            unify_fullwidth_chars=runtime_config.unify_fullwidth_chars,
            remove_special_symbols=runtime_config.remove_special_symbols,
            normalize_list_markers=runtime_config.normalize_list_markers,
            remove_duplicate_paragraphs=runtime_config.remove_duplicate_paragraphs,
        )
        logger.info(
            "【文档处理】清洗完成 | task_code=%s | cleanLevel=%s | 清洗前=%d | 清洗后=%d",
            task_code, runtime_config.clean_level,
            len(parsed.get("raw_text", "")), len(cleaned.get("cleaned_text", "")),
        )
        await report("clean", "success", 100, {"characters": len(cleaned.get("cleaned_text", ""))})

        # ===== 第3.5步: 内容安全扫描（PII / 凭据）=====
        # 位置选择：清洗后、切片前。扫清洗后文本而非原文，因为入库的是清洗后内容，
        # 扫原文会把清洗阶段已移除的内容（页眉页脚/水印）也算成风险，产生无效告警。
        security_summary: dict = {}
        if self._security_scanner.enabled:
            scan_result = self._security_scanner.scan(cleaned.get("cleaned_text", ""))
            security_summary = scan_result.summary()
            if scan_result.blocked:
                # 按 block 策略拒绝入库。抛出让上层把任务标失败，不产生半成品索引。
                raise ValueError(
                    f"Content security blocked: {security_summary.get('highRiskCount')} high-risk findings"
                )
            if scan_result.masked_text is not None:
                # mask 策略：用掩码后的文本覆盖，后续切片/向量化都基于脱敏内容
                cleaned["cleaned_text"] = scan_result.masked_text
                logger.info(
                    "【内容安全】已脱敏正文 | task_code=%s | 命中=%d",
                    task_code, scan_result.hit_count,
                )
            elif scan_result.hit_count:
                logger.warning(
                    "【内容安全】按 warn 策略仅记录，正文未改动 | task_code=%s | 命中=%d | 高风险=%d",
                    task_code, scan_result.hit_count, security_summary.get("highRiskCount"),
                )

        # ===== 第4步: 文本分块 =====
        logger.info(
            "【文档处理】→ 第4步: 文本分块 | task_code=%s | 策略=%s | chunk_size=%d | overlap=%d",
            task_code, runtime_config.chunk_strategy, runtime_config.chunk_size, runtime_config.overlap_size,
        )
        await report("chunk", "running", 10)
        file_ext = os.path.splitext(filename)[1].lower() if filename else ""
        # 语义分块模型来自 KB 级配置（payload.semanticChunkConfig，Java 解析 kb_model 后下发）；
        # 未启用/未配置时 endpoint 为空，ChunkService 自动降级为段落分块。
        semantic_llm_endpoint, semantic_llm_model, semantic_llm_api_key = self._resolve_semantic_llm_config(payload)
        chunks = await self._chunk_service.chunk_text(
            cleaned,
            chunk_strategy=runtime_config.chunk_strategy,
            chunk_size=runtime_config.chunk_size,
            overlap_size=runtime_config.overlap_size,
            chunk_separator=runtime_config.chunk_separator,
            table_chunk_strategy=runtime_config.table_chunk_strategy,
            faq_chunk_strategy=runtime_config.faq_chunk_strategy,
            title_priority_enabled=runtime_config.title_priority_enabled,
            file_ext=file_ext,
            file_name=filename,
            # 语义分块 LLM 只认任务 payload 下发的模型配置，不回退配置文件/占位模型
            llm_endpoint=semantic_llm_endpoint or "",
            llm_model=semantic_llm_model or "",
            llm_api_key=semantic_llm_api_key or "",
            source_page_backfill=runtime_config.source_page_backfill_enabled,
        )
        logger.info("【文档处理】分块完成 | task_code=%s | 块数=%d", task_code, len(chunks))
        await report("chunk", "running", 80, {"chunks": len(chunks)})

        # 质量检查：过滤不合格分块
        chunks = self._quality_checker.check(chunks)
        if not chunks:
            error_msg = "No valid chunks after quality check"
            logger.error("【文档处理】质量检查后无有效分块 | task_code=%s", task_code)
            raise RuntimeError(error_msg)

        # 补充 chunk 元数据
        source_type = payload.get("sourceType", "")
        source_ref = payload.get("sourceRef", "")
        source_url = payload.get("sourceUrl", "")
        knowledge_type = payload.get("knowledgeType", "") or (item_meta.get("knowledge_type", "") if item_meta else "")
        item_title = payload.get("itemTitle", "") or doc_title or filename or ""
        total_chunks = len(chunks)
        await report("chunk", "success", 100, {"chunks": total_chunks})

        # P1: 从 item 元数据获取 ext_attrs 附加到每个 chunk（供 Qdrant/OpenSearch 过滤检索）
        item_ext_attrs = None
        if item_meta and item_meta.get("ext_attrs"):
            import json
            try:
                raw = item_meta["ext_attrs"]
                if isinstance(raw, str):
                    item_ext_attrs = json.loads(raw)
                elif isinstance(raw, dict):
                    item_ext_attrs = raw
            except (json.JSONDecodeError, TypeError) as e:
                logger.warning("【文档处理】ext_attrs 解析失败 | item_id=%s | error=%s", item_id, str(e)[:100])

        for idx, chunk in enumerate(chunks):
            if item_id:
                chunk["item_id"] = item_id
            if kb_id:
                chunk["kb_id"] = kb_id
            if file_id:
                chunk["file_id"] = file_id
            chunk["chunk_no"] = idx + 1
            chunk["chunk_text"] = chunk.get("content", "")
            chunk["section_title"] = chunk.get("title", "")
            # 稳定 chunk_id：基于 item + 版本 + 序号 + 标题/正文 hash，与任务码无关，重建幂等。
            chunk["chunk_id"] = build_stable_chunk_id(
                item_id, idx + 1, chunk["section_title"], chunk["chunk_text"],
                version=content_version,
            )
            chunk["item_title"] = item_title
            chunk["total_chunks_in_doc"] = total_chunks
            chunk["embedding_model"] = runtime_config.embedding_model
            chunk["embedding_version"] = runtime_config.effective_config_version
            chunk["embedding_text_digest"] = self._embedding_text_digest(chunk)
            chunk["version_no"] = content_version
            # 新写入的版本默认即为生效版本；旧版本在写库前由 deactivate 流程标记 0。
            # 排期版本（deferEffective）写 is_effective=0，到点由 ROLLBACK 翻转任务切成 1。
            chunk["is_effective"] = 0 if defer_effective else 1
            if source_type:
                chunk["source_type"] = source_type
            if source_ref:
                chunk["source_ref"] = source_ref
            if source_url:
                chunk["source_url"] = source_url
            if knowledge_type:
                chunk["knowledge_type"] = knowledge_type
            if item_ext_attrs:
                chunk["ext_attrs"] = item_ext_attrs
            if team_id is not None:
                chunk["team_id"] = team_id

        # ===== 内嵌图片落盘 + image chunk（PDF/PPT）=====
        # 从解析结果取真实图片字节，存 MinIO，生成带 object_key 的 image chunk。
        # 图片 chunk 与文本 chunk 一起走后续 embedding / 双写；失败不影响文本链路。
        embedded_images = (parsed or {}).get("embedded_images") or []
        if embedded_images:
            try:
                enable_vlm = payload.get("enableEmbeddedImageVlm")
                if enable_vlm is None:
                    enable_vlm = self._settings.pipeline.enable_embedded_image_vlm
                vlm_mode = (
                    payload.get("embeddedImageVlmMode")
                    or self._settings.pipeline.embedded_image_vlm_mode
                )
                vlm_max_images = payload.get("embeddedImageVlmMaxImages")
                if vlm_max_images is None:
                    vlm_max_images = self._settings.pipeline.embedded_image_vlm_max_images
                image_chunks = await self._build_embedded_image_chunks(
                    embedded_images,
                    item_id=item_id, kb_id=kb_id, file_id=file_id,
                    doc_title=doc_title, item_title=item_title,
                    runtime_config=runtime_config,
                    source_type=source_type, source_ref=source_ref, source_url=source_url,
                    knowledge_type=knowledge_type, item_ext_attrs=item_ext_attrs,
                    task_code=task_code, content_version=content_version,
                    team_id=team_id,
                    vision_config=payload.get("multimodalConfig"),
                    enable_vlm=bool(enable_vlm),
                    vlm_mode=vlm_mode,
                    vlm_max_images=int(vlm_max_images),
                )
                # 稳定 chunk_id：基于 item + 版本 + 序号 + 标题/正文 hash
                base_no = len(chunks)
                for j, img_chunk in enumerate(image_chunks):
                    img_chunk["chunk_no"] = base_no + j + 1
                    img_chunk["chunk_id"] = build_stable_chunk_id(
                        item_id, base_no + j + 1,
                        img_chunk["section_title"], img_chunk["chunk_text"],
                        version=content_version,
                    )
                chunks.extend(image_chunks)
                total_chunks = len(chunks)
                for c in chunks:
                    c["total_chunks_in_doc"] = total_chunks
                logger.info(
                    "【文档处理】内嵌图片 chunk 已加入 | task_code=%s | 图片块=%d | 总块=%d",
                    task_code, len(image_chunks), total_chunks,
                )
            except Exception as exc:
                logger.warning(
                    "【文档处理】内嵌图片 chunk 生成失败，文本链路继续 | task_code=%s | err=%s",
                    task_code, exc,
                )

        # 分块数量上限：防止超大文档导致 embedding / 索引写入过载
        if len(chunks) > 5000:
            logger.error(
                "【文档处理】分块数超上限，拒绝处理 | task_code=%s | chunks=%d | max=5000",
                task_code, len(chunks),
            )
            raise ValueError(f"Chunk count {len(chunks)} exceeds max 5000, task_code={task_code}")

        # ===== 代码实体提取（后处理）=====
        code_entity_config = runtime_config.raw_extra.get("code_entity_extraction")
        if code_entity_config:
            chunks = await self._code_entity_extractor.extract(chunks, code_entity_config)

        # ===== 元数据提取（后处理）=====
        # heading_path 默认开启：embed 拼标题、检索标题路径都依赖它。
        # 显式配置（presetOverrides.metadata_extraction）可覆盖/扩展，但不要因为没配就跳过。
        metadata_config = runtime_config.raw_extra.get("metadata_extraction")
        if not metadata_config:
            metadata_config = {"heading_path": {"enabled": True, "delimiter": " > "}}
        elif "heading_path" not in metadata_config:
            metadata_config = dict(metadata_config)
            metadata_config["heading_path"] = {"enabled": True, "delimiter": " > "}
        chunks = await self._metadata_extractor.extract(chunks, metadata_config)

        # ===== 第5步: Embedding 向量化 =====
        # 多模态 Embedding：图片文件使用 qwen3-vl-embedding 统一向量空间
        multimodal_embedding_model = runtime_config.multimodal_embedding_model
        is_image_file = parse_mode == "mixed" and file_bytes is not None
        use_multimodal = (
            is_image_file
            and self._multimodal_embedding_client is not None
            and multimodal_embedding_model
        )

        if use_multimodal:
            logger.info(
                "【文档处理】→ 第5步: 多模态Embedding | task_code=%s | 文本块=%d | model=%s",
                task_code, len(chunks), multimodal_embedding_model,
            )
            await report("embed", "running", 10)
            # 构建 multimodal runtime config 传给客户端
            multimodal_runtime_config = runtime_config.model_dump()

            # 为图片创建 image chunk（chunk_type="image"）
            image_chunk = {
                "item_id": item_id,
                "kb_id": kb_id,
                "file_id": file_id,
                "chunk_no": 0,  # image chunk 排在文本块之前
                "chunk_type": "image",
                "chunk_text": cleaned.get("cleaned_text", "")[:500],  # OCR 文本片段
                "section_title": "",
                "item_title": item_title,
                "total_chunks_in_doc": total_chunks + 1,  # +1 for image chunk
                "embedding_model": multimodal_embedding_model,
                "embedding_version": runtime_config.effective_config_version,
                "version_no": 1,
                "content": cleaned.get("cleaned_text", "")[:500],
                "title": doc_title,
            }
            # 稳定 chunk_id：图片块固定序号 0 + 内容 hash，与任务码无关。
            image_chunk["chunk_id"] = build_stable_chunk_id(
                item_id, 0, image_chunk["section_title"], image_chunk["chunk_text"]
            )
            if source_type:
                image_chunk["source_type"] = source_type
            if source_ref:
                image_chunk["source_ref"] = source_ref
            if source_url:
                image_chunk["source_url"] = source_url
            if knowledge_type:
                image_chunk["knowledge_type"] = knowledge_type
            if item_ext_attrs:
                image_chunk["ext_attrs"] = item_ext_attrs
            if team_id is not None:
                image_chunk["team_id"] = team_id

            # 生成图片访问 URL（预签名 URL）
            if object_key:
                try:
                    image_chunk["image_url"] = await self._object_storage_client.get_presigned_url(object_key)
                except Exception:
                    logger.warning(
                        "【文档处理】生成预签名URL失败，使用原始key | task_code=%s | object_key=%s",
                        task_code, object_key,
                    )
                    image_chunk["image_url"] = object_key

            # 图片向量化
            image_embeddings = await self._multimodal_embedding_client.embed_images(
                [file_bytes],
                knowledge_base_config=multimodal_runtime_config,
                trace_id=trace_id,
            )
            image_chunk["embedding"] = image_embeddings[0] if image_embeddings else [0.0] * self._settings.qdrant.vector_size

            # 文本分块向量化（同一模型、同一向量空间）
            text_embeddings = await self._multimodal_embedding_client.embed_texts(
                [self._embedding_text(chunk) for chunk in chunks],
                knowledge_base_config=multimodal_runtime_config,
                trace_id=trace_id,
            )
            for chunk, embedding in zip(chunks, text_embeddings):
                chunk["embedding"] = embedding

            # 将 image chunk 插入到 chunks 列表最前面
            chunks.insert(0, image_chunk)
            # 更新后续文本块的编号
            for idx, chunk in enumerate(chunks):
                chunk["chunk_no"] = idx + 1

            actual_dim = len(image_embeddings[0]) if image_embeddings and image_embeddings[0] else (
                len(text_embeddings[0]) if text_embeddings and text_embeddings[0] else 0
            )
            total_vectors = len(image_embeddings) + len(text_embeddings)
            reused_vectors = 0
            logger.info(
                "【文档处理】多模态Embedding完成 | task_code=%s | 图片向量=%d | 文本向量=%d | 维度=%d",
                task_code, len(image_embeddings), len(text_embeddings), actual_dim,
            )
        else:
            logger.info(
                "【文档处理】→ 第5步: Embedding向量化 | task_code=%s | 块数=%d | 模型=%s",
                task_code, len(chunks), runtime_config.embedding_model,
            )
            await report("embed", "running", 10)
            use_incremental = self._should_use_chunk_incremental(
                payload, item_id, version_suffix, in_place_reindex, defer_effective,
            )
            reused_vectors = 0
            if use_incremental:
                total_vectors, actual_dim, reused_vectors = await self._embed_chunks_with_incremental(
                    chunks, runtime_config, trace_id, str(item_id),
                )
            else:
                embeddings = await self._embedding_client.embed(
                    [self._embedding_text(chunk) for chunk in chunks],
                    knowledge_base_config=runtime_config.model_dump(),
                    trace_id=trace_id,
                )
                for chunk, embedding in zip(chunks, embeddings):
                    chunk["embedding"] = embedding
                actual_dim = len(embeddings[0]) if embeddings else 0
                total_vectors = len(embeddings)
        logger.info(
            "【文档处理】Embedding完成 | task_code=%s | 向量数=%d | 维度=%d | 复用=%d",
            task_code, total_vectors, actual_dim, reused_vectors,
        )
        embed_metrics = {"vectors": total_vectors, "dimension": actual_dim}
        if reused_vectors:
            embed_metrics["reusedVectors"] = reused_vectors
        await report("embed", "success", 100, embed_metrics)

        # 内嵌图片可选多模态向量：配了多模态 Embedding 模型时，用图片字节替换文本向量；
        # 未配模型时保留上面的文本向量（用图注/标题召回）。用户配完模型即可自动生效，无需改代码。
        embedded_image_chunks = [
            c for c in chunks
            if c.get("chunk_type") == "image" and c.get("_image_bytes")
        ]
        if (embedded_image_chunks and self._multimodal_embedding_client is not None
                and runtime_config.multimodal_embedding_model):
            try:
                mm_model = runtime_config.multimodal_embedding_model
                mm_cfg = runtime_config.model_dump()
                img_vectors = await self._multimodal_embedding_client.embed_images(
                    [c["_image_bytes"] for c in embedded_image_chunks],
                    knowledge_base_config=mm_cfg,
                    trace_id=trace_id,
                )
                for c, vec in zip(embedded_image_chunks, img_vectors):
                    if vec:
                        c["embedding"] = vec
                logger.info(
                    "【文档处理】内嵌图片已用多模态向量 | task_code=%s | 数量=%d | model=%s",
                    task_code, len(embedded_image_chunks), mm_model,
                )
            except Exception as exc:
                logger.warning(
                    "【文档处理】内嵌图片多模态向量失败，保留文本向量 | task_code=%s | err=%s",
                    task_code, exc,
                )

        # 清理图片向量化用的临时字节字段（不写入 MySQL/Qdrant/OpenSearch/GraphRAG）
        for c in chunks:
            c.pop("_image_bytes", None)
            c.pop("_image_ext", None)

        # 自动检测并适配 Qdrant collection 维度
        if actual_dim > 0:
            await self._qdrant_client.ensure_dimension(actual_dim)

        # ===== 第6步前: 就地重建先清理该 item 的旧副本 =====
        # chunk_id 已改为基于内容生成、重建恒定，按理幂等覆盖即可；
        # 但需清掉"文档内容变少"后残留的旧 chunk（新写入不会覆盖它们），
        # 以及历史遗留的空 payload 孤立点。失败不致命，由一致性巡检补偿。
        if in_place_reindex and item_id:
            logger.info("【就地重建】清理旧副本 | task_code=%s | item_id=%s", task_code, item_id)
            try:
                await self._qdrant_client.delete_by_item_id(str(item_id))
            except Exception:
                logger.exception("【就地重建】Qdrant 旧副本清理失败 | item_id=%s", item_id)
            # 清理历史遗留的空 payload 孤立点：它们无法按 item_id 匹配，
            # 若不清除会与重建新数据共存导致重复（曾实测 110→220）。
            try:
                await self._qdrant_client.delete_orphan_points()
            except Exception:
                logger.exception("【就地重建】Qdrant 孤立脏点清理失败")
            try:
                await self._opensearch_client.delete_by_item_id(str(item_id))
            except Exception:
                logger.exception("【就地重建】OpenSearch 旧副本清理失败 | item_id=%s", item_id)

        # ===== 第6步: 双写 Qdrant + OpenSearch =====
        logger.info("【文档处理】→ 第6步: 双写向量库+检索引擎 | task_code=%s", task_code)
        await report("index", "running", 10)
        write_record = await self._protected_dual_write(
            chunks, item_id, kb_id, task_code, mysql_client,
            version_suffix=version_suffix,
        )
        logger.info(
            "【文档处理】双写完成 | task_code=%s | Qdrant=%d | OpenSearch=%d",
            task_code, len(write_record.qdrant_chunk_ids), len(write_record.opensearch_chunk_ids),
        )
        await report("index", "success", 100, {
            "qdrant": len(write_record.qdrant_chunk_ids),
            "opensearch": len(write_record.opensearch_chunk_ids),
            "degraded": _write_degraded_summary(write_record)["degraded"],
        })

        # ===== 第7步: 写 MySQL 分块表（供前端切片预览） =====
        if mysql_client:
            try:
                chunk_count = await mysql_client.save_chunks(chunks)
                logger.info("【文档处理】分块写入MySQL | task_code=%s | 写入数=%d", task_code, chunk_count)
            except Exception as e:
                logger.exception("【文档处理】MySQL分块写入失败，写补偿记录 | task_code=%s", task_code)
                try:
                    chunk_ids = [chunk.get("chunk_id", "") for chunk in chunks]
                    await mysql_client.write_compensation_record(
                        item_id=item_id,
                        kb_id=kb_id,
                        chunk_ids=chunk_ids,
                        replica_type="mysql",
                        reason=f"MySQL chunk write failed: {repr(e)[:200]}",
                        task_code=task_code,
                    )
                except Exception:
                    logger.exception("【文档处理】补偿记录写入失败 | task_code=%s", task_code)
                raise

        # ===== 第7.5步: 翻转生效版本标记（多版本隔离核心）=====
        # 新版本 chunk 已按 content_version 写入三处存储（自带 is_effective=1）。
        # 这里把该 item 其余版本标记为非生效，保证检索只召回当前版本。
        # 仅在线集合执行：version_suffix 是蓝绿重建的临时集合，不参与在线生效切换。
        # 存量 content_version=1 的任务执行本步骤是幂等的（v1 仍为生效），零行为变化。
        # 排期版本跳过：新版本 chunk 已写 is_effective=0，翻转留到到点的 ROLLBACK 任务执行。
        if item_id and not version_suffix and not defer_effective:
            logger.info(
                "【版本切换】翻转生效版本 | task_code=%s | item_id=%s | version=%d",
                task_code, item_id, content_version,
            )
            for store_name, store in (
                ("Qdrant", self._qdrant_client),
                ("OpenSearch", self._opensearch_client),
            ):
                try:
                    await store.set_effective_version(str(item_id), content_version)
                except Exception:
                    logger.exception(
                        "【版本切换】%s 生效版本翻转失败 | item_id=%s", store_name, item_id,
                    )
            if mysql_client:
                try:
                    await mysql_client.set_effective_version(str(item_id), content_version)
                except Exception:
                    logger.exception("【版本切换】MySQL 生效版本翻转失败 | item_id=%s", item_id)

        # ===== 第8步: GraphRAG 知识图谱写入（异步，失败不阻断主流程）=====
        graph_config = runtime_config.raw_extra.get("graphConfig")
        graph_stats = await self._write_graph(
            chunks,
            kb_id,
            item_id,
            task_code,
            doc_title,
            graph_config=graph_config,
            knowledge_base_config=runtime_config.model_dump(),
        )

        logger.info(
            "【文档处理】全部完成 | trace_id=%s | task_code=%s | item_id=%s | 标题=%s | 块数=%d | "
            "向量数=%d | 索引数=%d | graph=%s",
            trace_id, task_code, item_id or "-", doc_title, len(chunks),
            len(write_record.qdrant_chunk_ids), len(write_record.opensearch_chunk_ids),
            graph_stats,
        )
        await report("finalize", "success", 100, {
            "chunks": len(chunks),
            "vectors": len(write_record.qdrant_chunk_ids),
        })
        return {
            "taskCode": task_code,
            "taskType": task.get("task_type"),
            "objectKey": object_key,
            "itemId": item_id,
            "kbId": kb_id,
            "parsedDocument": parsed,
            "cleanedDocument": cleaned,
            "chunks": chunks,
            "vectorCount": len(write_record.qdrant_chunk_ids),
            "indexCount": len(write_record.opensearch_chunk_ids),
            **_write_degraded_summary(write_record),
            "securityScan": security_summary,
            "runtimeConfig": runtime_config.model_dump(),
        }

    async def _upsert_entity_vectors(
        self,
        entities: list[dict],
        kb_id: str | None,
        task_code: str,
        knowledge_base_config: dict | None = None,
    ) -> None:
        """将实体 embedding 写入 Qdrant entity collection（GraphRAG 向量回退检索用）。

        对每个实体取 name + description 做向量化，失败不阻断主流程。
        """
        if not kb_id:
            return
        try:
            # 构建待向量化的文本：name + description（description 有额外语义信息）
            texts_to_embed = [
                f"{e.get('name', '')}: {e.get('description', '')}" if e.get("description")
                else e.get("name", "")
                for e in entities
            ]
            # 过滤空文本
            valid_indices = [i for i, t in enumerate(texts_to_embed) if t]
            if not valid_indices:
                return
            valid_texts = [texts_to_embed[i] for i in valid_indices]
            valid_entities = [entities[i] for i in valid_indices]

            logger.info(
                "【GraphRAG】实体向量化开始 | task_code=%s | entities=%d",
                task_code, len(valid_entities),
            )
            vectors = await self._embedding_client.embed(
                valid_texts,
                knowledge_base_config=knowledge_base_config,
            )

            # 组装实体向量列表
            entity_vectors = []
            for ent, vec in zip(valid_entities, vectors):
                entity_vectors.append({
                    "name": ent.get("name", ""),
                    "type": ent.get("type", ""),
                    "description": ent.get("description", ""),
                    "kb_id": str(kb_id),
                    "embedding": vec,
                })

            written = await self._qdrant_client.upsert_entities(entity_vectors)
            logger.info(
                "【GraphRAG】实体向量写入完成 | task_code=%s | entities=%d | written=%d",
                task_code, len(entity_vectors), written,
            )
        except Exception as exc:
            logger.warning(
                "【GraphRAG】实体向量写入失败（不阻断主流程）| task_code=%s | error=%s",
                task_code, str(exc)[:200],
            )

    async def _write_graph(
        self,
        chunks: list[dict],
        kb_id: str | None,
        item_id: str | None,
        task_code: str,
        doc_title: str,
        graph_config: dict | None = None,
        knowledge_base_config: dict | None = None,
    ) -> dict:
        """GraphRAG 知识图谱写入：实体提取 → Neo4j 写入。

        声明名称解析发生在可选实体归一化和 Neo4j/Qdrant 写入之前；实体向量显式使用当前任务
        的知识库 embedding 配置。失败不抛异常，仅记录日志，避免图谱增强阻断正文主流程。
        """
        if not self._graph_enabled(knowledge_base_config) or not kb_id or not item_id:
            return {"enabled": False}
        if not self._graph_extract_worker.is_available:
            logger.info("【GraphRAG】LLM 不可用，跳过图写入 | task_code=%s", task_code)
            return {"enabled": False, "reason": "llm_unavailable"}

        logger.info(
            "【GraphRAG】→ 第8步: 知识图谱构建 | task_code=%s | item_id=%s | chunks=%d",
            task_code, item_id, len(chunks),
        )
        try:
            # 1. 确保 Neo4j 约束和索引已就绪
            await self._neo4j_client.ensure_constraints()

            # 2. LLM 提取实体和关系
            entities, relations, links = await self._graph_extract_worker.extract(
                chunks, kb_id=str(kb_id), item_id=str(item_id),
                graph_config=graph_config,
            )
            # GraphExtractWorker only emits fields needed for inference. Preserve the
            # ordinary RAG sourceRef from the originating chunk so a declared graph
            # manifest can later anchor its authoritative entity to this body chunk.
            source_ref_by_chunk_id = {
                str(chunk.get("chunk_id")): chunk.get("source_ref", "")
                for chunk in chunks if chunk.get("chunk_id")
            }
            for link in links:
                source_ref = source_ref_by_chunk_id.get(str(link.get("chunk_id")), "")
                if source_ref:
                    link["source_ref"] = source_ref

            if not entities:
                logger.info("【GraphRAG】未提取到实体，跳过图写入 | task_code=%s", task_code)
                return {"enabled": True, "entities": 0, "relations": 0, "links": 0}

            # 结构化来源仅在显式提供 namespace 和候选 external IDs 时参与名称解析。
            # 通用图谱链路不猜测来源、ID 格式或映射规则，失败时保留自动抽取结果。
            await self._resolve_declared_inferred_names(
                kb_id=str(kb_id),
                entities=entities,
                relations=relations,
                links=links,
                task_code=task_code,
                graph_config=graph_config,
            )

            # 2.5 实体归一化合并（可选开关，默认关闭；纯规则无 LLM 调用）
            if self._settings.pipeline.enable_entity_normalization:
                entities, relations, links = self._graph_extract_worker.normalize_entities(
                    entities, relations, links
                )

            # 3. 写入 Neo4j（实体 → 关系 → 实体-分块链接 → 文档归属）
            entity_count = await self._neo4j_client.upsert_entities(entities)
            relation_count = await self._neo4j_client.upsert_relations(relations)
            link_count = await self._neo4j_client.link_entities_to_chunks(links)

            # 3.5 实体向量写入 Qdrant（GraphRAG 向量回退检索用）
            await self._upsert_entity_vectors(
                entities,
                kb_id,
                task_code,
                knowledge_base_config=knowledge_base_config,
            )

            # 4. 文档归属链接
            doc_links = [
                {"chunk_id": c["chunk_id"], "item_id": str(item_id),
                 "title": doc_title or "", "kb_id": str(kb_id)}
                for c in chunks
            ]
            doc_count = await self._neo4j_client.link_chunks_to_document(doc_links)

            stats = {
                "enabled": True,
                "entities": entity_count,
                "relations": relation_count,
                "links": link_count,
                "doc_chunks": doc_count,
            }
            logger.info(
                "【GraphRAG】知识图谱构建完成 | task_code=%s | %s",
                task_code, stats,
            )
            return stats
        except Exception as exc:
            logger.exception(
                "【GraphRAG】知识图谱构建失败（不阻断主流程）| task_code=%s | error=%s",
                task_code, str(exc)[:200],
            )
            return {"enabled": True, "error": str(exc)[:200]}

    async def handle_version_switch(self, task_code: str, payload: dict) -> dict:
        """索引版本切换：将 alias 原子性切换到新版本 collection/index，可选清理旧副本。

        调用时机：INDEX 任务完成后，若 payload 中包含 targetVersion，
        由 task_consumer 调用来完成 alias 切换。
        """
        target_version: str = payload.get("targetVersion", "")
        if not target_version:
            logger.warning("【版本切换】跳过，无 targetVersion | task_code=%s", task_code)
            return {"switched": False, "reason": "no_target_version"}

        version_suffix = f"-v{target_version}"
        delete_old = payload.get("deleteOldReplicaAfterSwitch", False)

        logger.info(
            "【版本切换】开始 | task_code=%s | version_suffix=%s | delete_old=%s",
            task_code, version_suffix, delete_old,
        )

        # 1. Qdrant alias 原子切换
        qdrant_ok = await self._qdrant_client.switch_version(version_suffix)
        if not qdrant_ok:
            logger.error("【版本切换】Qdrant 切换失败 | task_code=%s", task_code)

        # 2. OpenSearch alias 原子切换
        opensearch_ok = await self._opensearch_client.switch_version(version_suffix)
        if not opensearch_ok:
            logger.error("【版本切换】OpenSearch 切换失败 | task_code=%s", task_code)

        # 3. 可选：清理旧版本副本
        old_version = payload.get("oldVersion", "")
        cleanup_result = {}
        if delete_old and old_version:
            old_suffix = f"-v{old_version}"
            logger.info(
                "【版本切换】清理旧副本 | task_code=%s | old_version=%s",
                task_code, old_version,
            )
            qdrant_deleted = await self._qdrant_client.delete_collection(old_suffix)
            opensearch_deleted = await self._opensearch_client.delete_index(old_suffix)
            cleanup_result = {
                "qdrantDeleted": qdrant_deleted,
                "opensearchDeleted": opensearch_deleted,
            }

        switched = qdrant_ok and opensearch_ok
        logger.info(
            "【版本切换】完成 | task_code=%s | switched=%s | qdrant=%s | opensearch=%s",
            task_code, switched, qdrant_ok, opensearch_ok,
        )

        return {
            "switched": switched,
            "versionSuffix": version_suffix,
            "qdrantSwitched": qdrant_ok,
            "opensearchSwitched": opensearch_ok,
            **cleanup_result,
        }

    async def handle_rollback(self, task: dict, mysql_client: object | None = None) -> dict:
        """版本回滚：优先尝试 fast-path（alias 原子切换），失败则走 slow-path（删除+重建）。"""
        task_code = task.get("task_code", "")
        payload = task.get("payload", {})
        item_id = task.get("item_id") or payload.get("itemId")

        if not item_id or not mysql_client:
            raise ValueError("ROLLBACK requires item_id and mysql_client")

        target_version: str = payload.get("targetVersion", "")
        version_suffix = f"-v{target_version}" if target_version else ""

        logger.info(
            "【版本回滚】开始 | task_code=%s | item_id=%s | target_version=%s",
            task_code, item_id, target_version or "（无，走慢路径）",
        )

        # 内容版本回滚（多版本 chunk 共存）：Java 传来 contentVersion（整数 version_seq）。
        # 历史版本的 chunk 仍在库里（v2+ 的 chunk_id 带版本段），无需删除重建，
        # 直接把三处存储的生效标记翻到目标版本即可，瞬时完成。
        content_version = payload.get("contentVersion")
        if content_version is not None:
            try:
                content_version = int(content_version)
            except (TypeError, ValueError):
                content_version = None
        if content_version is not None and content_version >= 1:
            logger.info(
                "【版本回滚】内容版本标记翻转 | task_code=%s | item_id=%s | version=%d",
                task_code, item_id, content_version,
            )
            flipped = False
            try:
                await self._qdrant_client.set_effective_version(str(item_id), content_version)
                await self._opensearch_client.set_effective_version(str(item_id), content_version)
                await mysql_client.set_effective_version(str(item_id), content_version)
                flipped = True
            except Exception:
                logger.exception(
                    "【版本回滚】标记翻转失败，回退到重建路径 | item_id=%s", item_id,
                )
            if flipped:
                return {
                    "taskCode": task_code,
                    "taskType": task.get("task_type"),
                    "itemId": item_id,
                    "status": "rolled_back",
                    "fastPath": True,
                    "mode": "effective_flag_flip",
                    "versionNo": content_version,
                }

        # Fast-path：若目标版本索引已存在，直接 alias 原子切换，无需重建
        if version_suffix:
            qdrant_exists = await self._qdrant_client.collection_exists(version_suffix)
            opensearch_exists = await self._opensearch_client.index_exists(version_suffix)

            if qdrant_exists and opensearch_exists:
                logger.info(
                    "【版本回滚】快路径：目标版本索引已存在，直接 alias 切换 | task_code=%s | version=%s",
                    task_code, version_suffix,
                )
                switch_result = await self.handle_version_switch(task_code, payload)
                if switch_result.get("switched"):
                    # 清理当前 item 在图数据库中的数据并重建图链接
                    if self._graph_enabled(self._payload_kb_config(payload)):
                        try:
                            await self._neo4j_client.delete_by_item_id(str(item_id))
                        except Exception:
                            logger.exception("【GraphRAG】版本回滚时图数据清理失败 | item_id=%s", item_id)
                    return {
                        "taskCode": task_code,
                        "taskType": task.get("task_type"),
                        "itemId": item_id,
                        "status": "rolled_back",
                        "fastPath": True,
                        "versionSwitch": switch_result,
                    }

            logger.info(
                "【版本回滚】快路径不可用（qdrant=%s, opensearch=%s），走慢路径重建",
                qdrant_exists, opensearch_exists,
            )

        # Slow-path：删除当前索引，从已有 chunks 重新向量化并双写
        logger.info("【版本回滚】慢路径：删除+重建 | task_code=%s | item_id=%s", task_code, item_id)

        # 1. 清理当前线上索引
        await self._qdrant_client.delete_by_item_id(str(item_id))
        await self._opensearch_client.delete_by_item_id(str(item_id))
        # 清理图数据
        if self._graph_enabled(self._payload_kb_config(payload)):
            try:
                await self._neo4j_client.delete_by_item_id(str(item_id))
            except Exception:
                logger.exception("【GraphRAG】版本回滚时图数据清理失败 | item_id=%s", item_id)
        logger.info("【版本回滚】已清理旧索引 | task_code=%s | item_id=%s", task_code, item_id)

        # 2. 从 MySQL chunks 重建（复用 _reembed_from_chunks 的完整逻辑）
        result = await self._reembed_from_chunks(task, mysql_client)
        result["fastPath"] = False
        return result

    async def _resolve_embed_batch_size(self) -> int:
        """读取当前 embedding 批大小：页面动态配置 embedding.batch-size（1~256）优先，缺省/异常回退 16。"""
        default = 16
        try:
            default = int(self._settings.model_services.embedding_batch_size or 16)
        except Exception:
            default = 16
        try:
            from app.core.runtime_config import resolve_embedding_batch_size

            return await resolve_embedding_batch_size(default)
        except Exception:
            return max(1, min(default or 16, 256))

    async def _persist_checkpoint(
        self,
        mysql_client: object | None,
        task_code: str,
        target_version: str | None,
        embedding_model: str | None,
        done_chunk_nos: list | None,
    ) -> None:
        """持久化断点续跑 checkpoint；done_chunk_nos 为 None 时清除。

        防御性设计：mysql_client 未实现 update_task_progress（或返回不可等待对象）
        时静默跳过，不影响主流程 — checkpoint 是优化项，不是正确性依赖。
        """
        if mysql_client is None:
            return
        method = getattr(mysql_client, "update_task_progress", None)
        if method is None:
            return
        try:
            if done_chunk_nos is None:
                progress = {}
            else:
                progress = {
                    "targetVersion": target_version or "",
                    "embeddingModel": embedding_model or "",
                    "doneChunkNos": sorted(set(done_chunk_nos)),
                }
            outcome = method(task_code, progress)
            if asyncio.iscoroutine(outcome) or asyncio.isfuture(outcome):
                await outcome
        except Exception:
            logger.debug("【Re-embed】checkpoint 持久化失败（不影响主流程）| task_code=%s", task_code, exc_info=True)

    async def _reembed_from_chunks(self, task: dict, mysql_client: object) -> dict:
        """切片编辑触发的 re-embed：从 MySQL 读取已有 chunk，重新向量化并双写。"""
        task_code = task.get("task_code", "")
        payload = task.get("payload", {})
        item_id = task.get("item_id") or payload.get("itemId")
        kb_id = payload.get("kbId")
        runtime_config = self._resolve_runtime_config(payload)

        logger.info("【Re-embed】从MySQL读取chunks | task_code=%s | item_id=%s", task_code, item_id)

        rows = await mysql_client.get_chunks(str(item_id))
        if not rows:
            logger.warning("【Re-embed】无有效chunks | task_code=%s | item_id=%s", task_code, item_id)
            return {"taskCode": task_code, "taskType": task.get("task_type"), "chunks": 0}

        # 从 kb_item 获取 knowledge_type / source 等元数据
        item_meta = await mysql_client.get_item_metadata(str(item_id)) if mysql_client else None
        knowledge_type = item_meta.get("knowledge_type", "") if item_meta else ""
        source_type = item_meta.get("source_type", "") if item_meta else ""
        source_ref = item_meta.get("source_ref", "") if item_meta else ""
        source_url = item_meta.get("source_url", "") if item_meta else ""
        # 团队归属：优先取条目元数据/knowledge_base，缺失时按知识库回查；不猜测默认团队
        team_id = self._parse_team_id(payload.get("teamId"))
        if team_id is None and item_meta:
            team_id = self._parse_team_id(item_meta.get("team_id"))
        if team_id is None and (kb_id or (item_meta and item_meta.get("kb_id"))):
            team_id = await self._resolve_kb_team_id(mysql_client, kb_id or item_meta.get("kb_id"))

        chunks = []
        for row in rows:
            c = {
                "item_id": item_id,
                "kb_id": kb_id,
                "chunk_no": row["chunk_no"],
                "chunk_type": row.get("chunk_type", "text"),
                "title": row.get("section_title") or "",
                "section_title": row.get("section_title") or "",
                "content": row["chunk_text"] or "",
                "chunk_text": row["chunk_text"] or "",
                "version_no": row.get("version_no", 1),
                "is_effective": row.get("is_effective", 1),
                "embedding_model": runtime_config.embedding_model,
                "embedding_version": runtime_config.effective_config_version,
                "knowledge_type": knowledge_type,
            }
            # 团队归属：优先取分片行自身 team_id，缺失时用解析出的条目/知识库归属
            row_team_id = self._parse_team_id(row.get("team_id")) if row.get("team_id") is not None else team_id
            if row_team_id is not None:
                c["team_id"] = row_team_id
            # 图片块必须带回 object_key，否则 re-embed 后图片无法返回
            if row.get("image_object_key"):
                c["image_object_key"] = row["image_object_key"]
            if row.get("source_page"):
                c["source_page"] = row["source_page"]
            # 稳定 chunk_id：与主入库同一公式（含版本段），保证 reembed 后 ID 不变、幂等覆盖。
            c["chunk_id"] = build_stable_chunk_id(
                item_id, row["chunk_no"], c["section_title"], c["chunk_text"],
                version=c["version_no"],
            )
            if source_type:
                c["source_type"] = source_type
            if source_ref:
                c["source_ref"] = source_ref
            if source_url:
                c["source_url"] = source_url
            chunks.append(c)

        # ── 断点续跑：读取上次失败留下的 checkpoint（§9.5 特点3 / §20.2-2）──
        checkpoint = payload.get("embedCheckpoint") or {}
        resumable = (
            isinstance(checkpoint, dict)
            and checkpoint.get("targetVersion", "") == payload.get("targetVersion", "")
            and checkpoint.get("embeddingModel", "") == runtime_config.embedding_model
        )
        done_nos: set[int] = set(checkpoint.get("doneChunkNos") or []) if resumable else set()
        to_embed = [c for c in chunks if c.get("chunk_no") not in done_nos]
        if done_nos:
            logger.info(
                "【Re-embed】断点续跑 | task_code=%s | 已完成=%d | 待处理=%d | 总块=%d | resume=%s",
                task_code, len(done_nos), len(to_embed), len(chunks), resumable,
            )
        else:
            to_embed = chunks

        # Embedding — 支持多模态：若存在图片分块且多模态 Embedding 可用，统一使用多模态客户端
        has_image_chunks = any(c.get("chunk_type") == "image" for c in to_embed)
        multimodal_embedding_model = runtime_config.multimodal_embedding_model
        use_multimodal = (
            has_image_chunks
            and self._multimodal_embedding_client is not None
            and multimodal_embedding_model
        )

        if use_multimodal:
            logger.info(
                "【Re-embed】使用多模态Embedding | task_code=%s | 图片块=%d | 总块=%d | model=%s",
                task_code, sum(1 for c in to_embed if c.get("chunk_type") == "image"),
                len(to_embed), multimodal_embedding_model,
            )
            multimodal_runtime_config = runtime_config.model_dump()
            multimodal_runtime_config["multimodal_embedding_model"] = multimodal_embedding_model

            # 分离图片块和文本块
            image_chunks = [c for c in to_embed if c.get("chunk_type") == "image"]
            text_chunks = [c for c in to_embed if c.get("chunk_type") != "image"]

            # 图片块：流式下载到临时文件；过大文件不整份读入堆，回退文本向量化
            if image_chunks and item_meta and item_meta.get("object_key"):
                tmp_path = None
                try:
                    tmp_path = await self._object_storage_client.load_file(item_meta["object_key"])
                    file_bytes = tmp_path.read_bytes() if tmp_path.stat().st_size <= 20 * 1024 * 1024 else None
                    if file_bytes is None:
                        logger.info(
                            "【Re-embed】原文件超过 20MB，图片块回退文本向量化 | task_code=%s | object_key=%s",
                            task_code, item_meta["object_key"],
                        )
                except Exception:
                    logger.warning(
                        "【Re-embed】无法获取图片文件字节，图片块回退到文本向量化 | task_code=%s | object_key=%s",
                        task_code, item_meta.get("object_key"),
                    )
                    file_bytes = None
                finally:
                    if tmp_path is not None:
                        tmp_path.unlink(missing_ok=True)

                if file_bytes:
                    image_embeddings = await self._multimodal_embedding_client.embed_images(
                        [file_bytes] * len(image_chunks),
                        knowledge_base_config=multimodal_runtime_config,
                    )
                    for chunk, emb in zip(image_chunks, image_embeddings):
                        chunk["embedding"] = emb
                else:
                    # 回退到纯文本 embedding
                    image_embeddings = await self._multimodal_embedding_client.embed_texts(
                        [c["content"] for c in image_chunks],
                        knowledge_base_config=multimodal_runtime_config,
                    )
                    for chunk, emb in zip(image_chunks, image_embeddings):
                        chunk["embedding"] = emb
            elif image_chunks:
                # 无文件字节时，纯文本 embedding
                image_embeddings = await self._multimodal_embedding_client.embed_texts(
                    [c["content"] for c in image_chunks],
                    knowledge_base_config=multimodal_runtime_config,
                )
                for chunk, emb in zip(image_chunks, image_embeddings):
                    chunk["embedding"] = emb

            # 文本块：用同一多模态客户端的文本接口
            if text_chunks:
                text_embeddings = await self._multimodal_embedding_client.embed_texts(
                    [c["content"] for c in text_chunks],
                    knowledge_base_config=multimodal_runtime_config,
                )
                for chunk, emb in zip(text_chunks, text_embeddings):
                    chunk["embedding"] = emb

            # 计算实际维度
            all_emb_chunks = [c for c in to_embed if "embedding" in c]
            actual_dim = len(all_emb_chunks[0]["embedding"]) if all_emb_chunks else 0
            logger.info(
                "【Re-embed】多模态Embedding完成 | task_code=%s | 图片=%d | 文本=%d | 维度=%d",
                task_code, len(image_chunks), len(text_chunks), actual_dim,
            )
        else:
            # Embedding（拼标题路径，与首次入库保持一致）
            texts = [self._embedding_text(c) for c in to_embed]
            embeddings = await self._embedding_client.embed(
                texts, knowledge_base_config=runtime_config.model_dump(),
            )
            for chunk, emb in zip(to_embed, embeddings):
                chunk["embedding"] = emb
            actual_dim = len(embeddings[0]) if embeddings else 0
        logger.info(
            "【Re-embed】Embedding完成 | task_code=%s | 向量数=%d | 维度=%d",
            task_code, len([c for c in to_embed if "embedding" in c]), actual_dim,
        )

        if actual_dim > 0:
            await self._qdrant_client.ensure_dimension(actual_dim)

        # 先清理旧的 Qdrant/OpenSearch/Neo4j 数据，再双写新数据。
        # 断点续跑（同 targetVersion + 同 embedding 模型）时跳过清理：
        # 已完成的 chunk 向量与本次目标版本一致，保留即可直接续写剩余分块。
        if not resumable:
            await self._qdrant_client.delete_by_item_id(str(item_id))
            await self._opensearch_client.delete_by_item_id(str(item_id))
            if self._graph_enabled(runtime_config.model_dump()):
                graph_delete = await self._delete_graph_with_retry(item_id=str(item_id))
                if graph_delete["success"]:
                    await self._cleanup_orphan_entity_vectors(graph_delete.get("orphan_entities") or [])
                else:
                    await self._write_graph_cleanup_compensation(
                        mysql_client, task_code, payload, item_id,
                        chunk_ids=[f"item:{item_id}"], error=graph_delete.get("error", ""),
                    )
            logger.info("【Re-embed】已清理旧副本 | task_code=%s | item_id=%s", task_code, item_id)
        else:
            logger.info("【Re-embed】断点续跑跳过旧副本清理 | task_code=%s | item_id=%s", task_code, item_id)

        # 支持版本化写入：若 payload 中有 targetVersion，写入带版本后缀的 collection/index
        target_version_reembed: str = payload.get("targetVersion", "")
        version_suffix_reembed = f"-v{target_version_reembed}" if target_version_reembed else ""

        # 双写 Qdrant + OpenSearch — 分批写入，每批成功后持久化 checkpoint，
        # 失败重试时从断点继续，避免大文档全量重嵌入（§20.2-2 断点续跑）。
        batch_size = await self._resolve_embed_batch_size()
        merged_record = _WriteRecord()
        done_chunk_nos = list(done_nos)
        for batch_start in range(0, len(to_embed), batch_size):
            batch = to_embed[batch_start:batch_start + batch_size]
            batch_record = await self._protected_dual_write(
                batch, item_id, kb_id, task_code, mysql_client,
                version_suffix=version_suffix_reembed,
            )
            merged_record.qdrant_chunk_ids.extend(batch_record.qdrant_chunk_ids)
            merged_record.opensearch_chunk_ids.extend(batch_record.opensearch_chunk_ids)
            merged_record.qdrant_degraded = merged_record.qdrant_degraded or batch_record.qdrant_degraded
            merged_record.opensearch_degraded = merged_record.opensearch_degraded or batch_record.opensearch_degraded
            # checkpoint：本批成功后记录，失败重试时跳过这些 chunk
            done_chunk_nos.extend(c["chunk_no"] for c in batch)
            await self._persist_checkpoint(
                mysql_client, task_code, target_version_reembed,
                runtime_config.embedding_model, done_chunk_nos,
            )
        if len(done_chunk_nos) >= len(chunks):
            # 全部批次完成，清除 checkpoint，避免残留影响下次重跑
            await self._persist_checkpoint(mysql_client, task_code, None, None, None)
        write_record = merged_record
        logger.info(
            "【Re-embed】双写完成 | task_code=%s | Qdrant=%d | OpenSearch=%d | 断点续跑=%s",
            task_code, len(write_record.qdrant_chunk_ids), len(write_record.opensearch_chunk_ids), resumable,
        )

        # 更新 MySQL vector_id
        try:
            await mysql_client.save_chunks(chunks)
        except Exception as e:
            logger.exception("【Re-embed】MySQL分块更新失败，写补偿记录 | task_code=%s", task_code)
            try:
                chunk_ids = [chunk.get("chunk_id", "") for chunk in chunks]
                await mysql_client.write_compensation_record(
                    item_id=item_id,
                    kb_id=kb_id,
                    chunk_ids=chunk_ids,
                    replica_type="mysql",
                    reason=f"MySQL chunk update failed: {repr(e)[:200]}",
                    task_code=task_code,
                )
            except Exception:
                logger.exception("【Re-embed】补偿记录写入失败 | task_code=%s", task_code)
            raise

        # 重建图谱：用当前重建后的 chunks 重新抽取实体/关系并写入 Neo4j + 实体向量。
        # 失败仅记录错误并回传，不误报整体成功，也不阻断 Qdrant/OpenSearch/MySQL 主流程。
        graph_stats: dict = {}
        if self._graph_enabled(runtime_config.model_dump()):
            doc_title = (item_meta or {}).get("title") or ""
            graph_config = runtime_config.raw_extra.get("graphConfig")
            graph_stats = await self._write_graph(
                chunks,
                kb_id,
                item_id,
                task_code,
                doc_title,
                graph_config=graph_config,
                knowledge_base_config=runtime_config.model_dump(),
            )
            if graph_stats.get("error"):
                logger.error(
                    "【Re-embed】图谱重建失败 | task_code=%s | item_id=%s | error=%s",
                    task_code, item_id, graph_stats.get("error"),
                )

        return {
            "taskCode": task_code,
            "taskType": task.get("task_type"),
            "itemId": item_id,
            "chunks": len(chunks),
            "vectorCount": len(write_record.qdrant_chunk_ids),
            "indexCount": len(write_record.opensearch_chunk_ids),
            **_write_degraded_summary(write_record),
            "graph": graph_stats,
        }

    async def _delete_graph_with_retry(
        self,
        item_id: str | None = None,
        chunk_ids: list[str] | None = None,
    ) -> dict:
        """删除 Neo4j 图数据（按 item_id 或 chunk_ids），带指数退避局部重试。

        返回 {"success": bool, "orphan_entities": [...], "error": str}。
        失败不抛异常，由调用方决定是否写补偿记录。
        """
        last_error = ""
        for attempt in range(1, 4):
            try:
                if item_id:
                    result = await self._neo4j_client.delete_by_item_id(str(item_id))
                else:
                    result = await self._neo4j_client.delete_by_chunk_ids(chunk_ids or [])
                return {"success": True, "orphan_entities": result.get("orphan_entities", [])}
            except Exception as exc:
                last_error = str(exc)[:200]
                if attempt < 3:
                    delay = 2 ** (attempt - 1)
                    logger.warning(
                        "【GraphRAG】图数据删除失败，准备重试 | attempt=%d/3 | item_id=%s | chunk_ids=%s | error=%s",
                        attempt, item_id, chunk_ids, last_error,
                    )
                    await asyncio.sleep(delay)
        logger.error(
            "【GraphRAG】图数据删除重试耗尽 | item_id=%s | chunk_ids=%s | error=%s",
            item_id, chunk_ids, last_error,
        )
        return {"success": False, "orphan_entities": [], "error": last_error}

    async def _cleanup_orphan_entity_vectors(self, orphan_entities: list[dict]) -> None:
        """同步删除孤儿实体在 Qdrant 中的向量点。失败不阻断主流程。"""
        if not orphan_entities:
            return
        try:
            await self._qdrant_client.delete_entities_by_ids(orphan_entities)
        except Exception:
            logger.exception("【GraphRAG】孤儿实体向量清理失败 | 实体数=%d", len(orphan_entities))

    async def _write_graph_cleanup_compensation(
        self,
        mysql_client: object | None,
        task_code: str,
        payload: dict,
        item_id: str,
        chunk_ids: list[str],
        error: str,
    ) -> None:
        """Neo4j 图清理失败写补偿记录（replica_type=neo4j），供 Java 对账兜底。"""
        if not mysql_client:
            return
        try:
            await mysql_client.write_compensation_record(
                item_id=item_id,
                kb_id=payload.get("kbId"),
                chunk_ids=chunk_ids,
                replica_type="neo4j",
                reason=f"Neo4j graph cleanup failed: {error}",
                task_code=task_code,
            )
        except Exception:
            logger.exception("【GraphRAG】Neo4j补偿记录写入失败 | task_code=%s", task_code)

    async def handle_delete_index(self, task: dict, mysql_client: object | None = None) -> dict:
        task_code = task.get("task_code", "")
        payload = task.get("payload", {})
        item_id = task.get("item_id") or payload.get("itemId", "")
        old_version = payload.get("oldVersion", "")
        vector_ids: list[str] | None = payload.get("vectorIds")
        graph_chunk_ids: list[str] | None = payload.get("chunkIds")
        task_type = task.get("task_type", "delete_index")

        if not item_id and not vector_ids:
            raise ValueError("DELETE_INDEX requires item_id or vectorIds")

        # 按 item_id 批量删除（reindex 旧版本清理 / 文档删除清理）
        if item_id and not vector_ids:
            logger.info(
                "【索引删除】按item_id删除 | task_code=%s | task_type=%s | item_id=%s | old_version=%s",
                task_code, task_type, item_id, old_version or "（当前版本）",
            )
            version_suffix = ""
            qdrant_deleted = await self._qdrant_client.delete_by_item_id(item_id, version_suffix=version_suffix)
            opensearch_deleted = await self._opensearch_client.delete_by_item_id(item_id, version_suffix=version_suffix)
            # 清理图数据 + 孤儿实体向量（局部重试 + 补偿兜底）
            if self._graph_enabled(self._payload_kb_config(payload)):
                graph_result = await self._delete_graph_with_retry(item_id=str(item_id))
                if graph_result["success"]:
                    await self._cleanup_orphan_entity_vectors(graph_result.get("orphan_entities") or [])
                else:
                    await self._write_graph_cleanup_compensation(
                        mysql_client, task_code, payload, item_id,
                        chunk_ids=[f"item:{item_id}"], error=graph_result.get("error", ""),
                    )
        else:
            # 按 vector_id 精确删除（单条切片删除）
            logger.info(
                "【索引删除】按vector_id删除 | task_code=%s | task_type=%s | item_id=%s | vector_ids=%s | graph_chunk_ids=%s",
                task_code, task_type, item_id or "-", vector_ids, graph_chunk_ids,
            )
            qdrant_deleted = await self._qdrant_client.delete_by_ids(vector_ids)
            opensearch_deleted = await self._opensearch_client.delete_by_ids(vector_ids)
            # 同步清理图数据（单条切片删除也需删除对应 Chunk 节点与孤儿实体）。
            # Neo4j 使用真实 chunk_id（Chunk.chunk_id），与向量索引标识解耦；
            # 旧任务无 chunkIds 字段时回退到 vector_ids 保持兼容。
            neo4j_chunk_ids = graph_chunk_ids or vector_ids
            if self._graph_enabled(self._payload_kb_config(payload)):
                graph_result = await self._delete_graph_with_retry(chunk_ids=neo4j_chunk_ids)
                if graph_result["success"]:
                    await self._cleanup_orphan_entity_vectors(graph_result.get("orphan_entities") or [])
                else:
                    await self._write_graph_cleanup_compensation(
                        mysql_client, task_code, payload, item_id,
                        chunk_ids=neo4j_chunk_ids or [f"item:{item_id}"], error=graph_result.get("error", ""),
                    )

        logger.info(
            "【索引删除】完成 | task_code=%s | Qdrant删除=%d | OpenSearch删除=%d",
            task_code, qdrant_deleted, opensearch_deleted,
        )

        if (qdrant_deleted == 0 and opensearch_deleted > 0) or (opensearch_deleted == 0 and qdrant_deleted > 0):
            replica = "qdrant" if qdrant_deleted == 0 else "opensearch"
            logger.warning(
                "【索引删除】部分失败，写补偿记录 | task_code=%s | 失败侧=%s",
                task_code, replica,
            )
            if mysql_client:
                try:
                    await mysql_client.write_compensation_record(
                        item_id=item_id,
                        kb_id=payload.get("kbId"),
                        chunk_ids=[f"item:{item_id}"],
                        replica_type=replica,
                        reason=f"DELETE_INDEX partial failure: qdrant={qdrant_deleted}, opensearch={opensearch_deleted}",
                        task_code=task_code,
                    )
                except Exception:
                    logger.exception("【索引删除】补偿记录写入失败 | task_code=%s", task_code)

        return {
            "taskCode": task_code,
            "taskType": "delete_index",
            "itemId": item_id,
            "oldVersion": old_version,
            "qdrantDeleted": qdrant_deleted,
            "opensearchDeleted": opensearch_deleted,
        }

    async def dispatch_pending(self) -> list[dict]:
        task = {
            "task_code": "task-demo-1",
            "task_type": "parse",
            "payload": {
                "rawText": "skeleton payload",
                "parseMode": "text",
                "effectiveConfigVersion": "draft",
                "configSnapshot": {
                    "chunkStrategy": "title",
                    "chunkSize": 1000,
                    "overlapSize": 100,
                    "embeddingModel": "placeholder-embedding-model",
                    "embeddingDimension": self._settings.qdrant.vector_size,
                },
            },
        }
        return [await self.handle_task(task)]
