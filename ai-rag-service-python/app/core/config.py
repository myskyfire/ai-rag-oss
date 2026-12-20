import os

from pydantic import BaseModel, Field


class MySQLSettings(BaseModel):
    host: str = Field(default="localhost")
    port: int = Field(default=3306)
    database: str = Field(default="rag_knowledge_base")
    username: str = Field(default="root")
    password: str = Field(default="123456")
    connect_timeout_seconds: int = Field(default=3)
    enabled: bool = Field(default=True)


class RedisSettings(BaseModel):
    url: str = Field(default="redis://localhost:6379/0")
    lock_prefix: str = Field(default="kb_task:")
    lock_ttl_seconds: int = Field(default=30, ge=3)
    task_stale_timeout_seconds: int = Field(default=120, ge=9)
    task_heartbeat_interval_seconds: int = Field(default=20, ge=1)
    enabled: bool = Field(default=False)


class MqSettings(BaseModel):
    """任务驱动 MQ 通道配置。

    driver=http（默认）时整个 MQ consumer 不启动，与无 MQ 版本行为完全一致；
    driver=rabbitmq 时按下列参数连接并订阅 rag.task.ingest 队列。
    由 RAG_TASK_DRIVER 一处开关与 Java 侧共用，切换无需改代码。
    """
    driver: str = Field(default="http")
    url: str = Field(default="amqp://guest:guest@localhost:5672/")
    exchange: str = Field(default="rag.task.exchange")
    queue: str = Field(default="rag.task.ingest")
    routing_key: str = Field(default="rag.task.ingest")
    dlq: str = Field(default="rag.task.dlq")
    prefetch_count: int = Field(default=4, ge=1, le=64)
    consumer_tag: str = Field(default="airag-worker")


class RetrySettings(BaseModel):
    """任务重试退避配置（指数退避，借鉴 WeKnora Asynq）。

    delay = base * multiplier^(retry_count-1)，封顶 max_delay_seconds。
    默认 30s 起、2 倍递增、封顶 5min；生产可用环境变量覆盖。
    """
    base_delay_seconds: int = Field(default=30, ge=1)
    max_delay_seconds: int = Field(default=300, ge=1)
    backoff_multiplier: float = Field(default=2.0, ge=1.0)
    # poll_once 并发消费者数：任务级并行，默认 2（保守起步，靠 Redis 锁互斥）
    max_concurrent_tasks: int = Field(default=2, ge=1, le=16)


class ObjectStorageSettings(BaseModel):
    storage_type: str = Field(default="minio")
    endpoint: str = Field(default="http://localhost:9000")
    bucket: str = Field(default="ai-rag")
    access_key: str = Field(default="minioadmin")
    secret_key: str = Field(default="minioadmin")
    root_prefix: str = Field(default="raw/")
    secure: bool = Field(default=False)
    enabled: bool = Field(default=True)


class SearchSettings(BaseModel):
    engine_type: str = Field(default="opensearch")
    host: str = Field(default="localhost")
    port: int = Field(default=9200)
    username: str | None = Field(default=None)
    password: str | None = Field(default=None)
    item_index: str = Field(default="rag-item")
    chunk_index: str = Field(default="rag-chunk")
    timeout_ms: int = Field(default=3000)
    use_ssl: bool = Field(default=False)
    enabled: bool = Field(default=True)


class QdrantSettings(BaseModel):
    url: str = Field(default="http://localhost:6333")
    api_key: str | None = Field(default=None)
    chunk_collection: str = Field(default="rag-chunk")
    entity_collection: str = Field(default="rag-entity")
    timeout_ms: int = Field(default=3000)
    vector_size: int = Field(default=3072)
    distance: str = Field(default="COSINE")
    enabled: bool = Field(default=True)


class MilvusSettings(BaseModel):
    """Milvus 向量库配置（第二后端，基于 REST API v2）。"""
    url: str = Field(default="http://localhost:19530")
    api_key: str | None = Field(default=None)
    collection: str = Field(default="rag-chunk")
    entity_collection: str = Field(default="rag-entity")
    timeout_ms: int = Field(default=3000)
    vector_size: int = Field(default=3072)
    metric_type: str = Field(default="COSINE")  # COSINE / L2 / IP
    enabled: bool = Field(default=True)


class ModelServiceSettings(BaseModel):
    # 模型端点/密钥/名称统一由 Web「系统管理→模型管理」(kb_model 表)配置，
    # Java 运行时解析后随任务 payload / model_params 下发；以下字段仅保留类型契约占位，
    # 不从配置文件读取。batch_size/timeout/top_n 等运行参数仍可配。
    embedding_api_url: str = Field(default="")
    embedding_api_key: str | None = Field(default=None)
    embedding_model: str = Field(default="placeholder-embedding-model")
    embedding_batch_size: int = Field(default=16)
    embedding_timeout_ms: int = Field(default=60000)
    embedding_model_registry: str | None = Field(default=None)
    rerank_api_url: str = Field(default="")
    rerank_api_key: str | None = Field(default=None)
    rerank_model: str = Field(default="placeholder-rerank-model")
    rerank_top_n: int = Field(default=10)
    rerank_timeout_ms: int = Field(default=3000)
    # LLM 运行期保留位：模型经 Web「系统管理→模型管理」(kb_model 表)配置，
    # Java 解析后用于问答；route/hyde/multihop/GraphRAG 等经 model_params 注入。
    # 此处仅保留字段以维持类型契约，默认空/placeholder 触发既有保守降级，不从配置文件读取。
    llm_api_url: str = Field(default="")
    llm_api_key: str | None = Field(default=None)
    llm_model: str = Field(default="placeholder-llm-model")
    llm_timeout_ms: int = Field(default=30000)
    llm_max_tokens: int = Field(default=2048)
    # 评测判官 LLM：独立于生成模型，避免"自己评自己"的自偏好偏差。
    # 未单独配置时回退到 Java 传入的 generation_model（此时会有自评偏差，评测报告会标注）。
    eval_judge_api_url: str | None = Field(default=None)
    eval_judge_api_key: str | None = Field(default=None)
    eval_judge_model: str | None = Field(default=None)
    eval_judge_timeout_ms: int = Field(default=60000)
    eval_judge_max_tokens: int = Field(default=2048)
    # 启动就绪探针超时（秒），用于 _check_model_readiness 的 httpx 请求超时
    model_probe_timeout_seconds: int = Field(default=10)


class JavaGatewaySettings(BaseModel):
    base_url: str = Field(default="http://localhost:8080")
    callback_path: str = Field(default="/internal/rag/tasks/callback")
    # 文档解析阶段时间线上报端点（独立于终态回调，避免污染任务状态机）
    stage_path: str = Field(default="/internal/rag/tasks/stages")
    timeout_ms: int = Field(default=3000)
    max_retries: int = Field(default=3)
    # 服务间网关鉴权
    gw_sys_id: str = Field(default="")
    gw_access_key_secret: str = Field(default="")


class PipelineSettings(BaseModel):
    parse_max_file_size_mb: int = Field(default=50)
    parse_allowed_extensions: list[str] = Field(default_factory=lambda: ["txt", "md", "markdown", "pdf", "docx", "doc", "xlsx", "xls", "html", "htm", "png", "jpg", "jpeg", "tiff", "bmp", "mp3", "wav", "m4a", "flac", "ogg", "aac"])
    chunk_max_chars: int = Field(default=1000)
    chunk_min_chars: int = Field(default=100)
    chunk_overlap_ratio: float = Field(default=0.1)
    chunk_default_strategy: str = Field(default="general")  # 支持：general / faq / table_first / whole_document 等
    chunk_default_separator: str = Field(default="\n\n")
    # whole_document 策略的硬上限（字符数），防止超长文档直接塞入 embedding
    # 默认 128KB，与主流 embedding 模型 token 上限（如 text-embedding-3-large 8191 tokens ≈ 32KB 中英文）联动
    # chunk_size 参数传入的值不超过此上限
    chunk_whole_document_max_chars: int = Field(default=128 * 1024)
    enable_ocr: bool = Field(default=False)
    ocr_provider: str | None = Field(default=None)
    # MinerU 外部解析引擎（版式/表格/公式强）。默认关闭；需配置 MINERU_API_URL 才生效。
    # 以独立 HTTP 服务提供，Python 侧仅做客户端；失败自动降级回内置 PdfParser。
    enable_mineru: bool = Field(default=False)
    mineru_api_url: str | None = Field(default=None)
    mineru_api_key: str | None = Field(default=None)
    mineru_timeout: float = Field(default=120.0)
    # PDF 表格结构化（P2-11）：默认关闭；开启后用 pdfplumber extract_tables 抽取表格，
    # 转为 Markdown 表格追加正文进入 BM25/向量索引，并把结构化单元格写入 tables 字段。
    # 抽取失败自动降级为纯文本，不阻断解析链路。
    enable_pdf_table: bool = Field(default=False)
    # 音视频 ASR（P2-13）：默认关闭；需配置 ASR_API_URL（OpenAI whisper 兼容）才生效。
    # 未配置/调用失败时给明确提示，不把音频误当文本入库。
    enable_asr: bool = Field(default=False)
    asr_api_url: str | None = Field(default=None)
    asr_api_key: str | None = Field(default=None)
    asr_model: str | None = Field(default="whisper-1")
    asr_timeout: float = Field(default=120.0)
    # 多模态 LLM（可选，用于生成图片语义描述）
    enable_multimodal: bool = Field(default=False)
    multimodal_model: str | None = Field(default=None)
    multimodal_api_url: str | None = Field(default=None)
    multimodal_api_key: str | None = Field(default=None)
    multimodal_timeout: float = Field(default=30.0)
    # 多模态 Embedding（图片向量化，与文本 Embedding 共享向量空间）
    multimodal_embedding_model: str | None = Field(default=None)
    multimodal_embedding_api_url: str | None = Field(default=None)
    multimodal_embedding_api_key: str | None = Field(default=None)
    # GraphRAG：知识图谱抽取与写入
    enable_graph_rag: bool = Field(default=False)
    # 显式演示/无中间件降级开关：为 True 时 Qdrant/OpenSearch 不可用不再抛异常，
    # 而是跳过写入并在回调详情中标识 degraded；默认关闭，避免把“未写入”伪装成成功。
    allow_in_memory_index_fallback: bool = Field(default=False)
    # GraphRAG：实体归一化合并（同类型近义实体名合并，减少图谱重复节点）。默认关闭。
    enable_entity_normalization: bool = Field(default=False)
    # 声明式关系同步与关系增强检索。默认关闭，必须同时启用 GraphRAG 与 Neo4j。
    enable_relationship_expansion: bool = Field(default=False)
    relationship_expansion_timeout_ms: int = Field(default=3000, ge=100, le=30000)
    relationship_sync_batch_size: int = Field(default=200, ge=1, le=1000)
    relationship_max_hops: int = Field(default=2, ge=1, le=2)
    relationship_neighbor_limit: int = Field(default=50, ge=1, le=200)
    relationship_chunk_limit: int = Field(default=50, ge=1, le=200)
    # 内容安全扫描（PII / 凭据）。默认关闭；默认动作 warn 只标记不改正文，
    # 避免历史文档批量重扫时把入库卡死。
    enable_content_security: bool = Field(default=False)
    content_security_mode: str = Field(default="warn")  # off / warn / mask / block
    content_security_max_findings: int = Field(default=500, ge=1, le=10000)


class Neo4jSettings(BaseModel):
    """Neo4j 图数据库连接配置（GraphRAG 知识图谱存储）。"""
    url: str = Field(default="bolt://127.0.0.1:7687")
    username: str = Field(default="neo4j")
    password: str = Field(default="neo123456")
    database: str = Field(default="neo4j")
    enabled: bool = Field(default=False)


class KnowledgeBaseRuntimeConfig(BaseModel):
    effective_config_version: str = Field(default="draft")
    embedding_model: str = Field(default="placeholder-embedding-model")
    # 文本 Embedding 端点/密钥：由 Java 从 kb_model 解析后随任务 payload 下发，不读配置文件。
    embedding_api_url: str | None = Field(default=None)
    embedding_api_key: str | None = Field(default=None)
    embedding_dimension: int = Field(default=1024)
    # 每模型限流（从 kb_model.ext_config 下发，0/None=不限）；guard 时作为 per-model 覆盖。
    embedding_max_concurrency: int = Field(default=0, ge=0)
    embedding_qps: int = Field(default=0, ge=0)
    reranker_max_concurrency: int = Field(default=0, ge=0)
    reranker_qps: int = Field(default=0, ge=0)
    llm_max_concurrency: int = Field(default=0, ge=0)
    llm_qps: int = Field(default=0, ge=0)
    reranker_model: str = Field(default="placeholder-rerank-model")
    # P2 预留：文件处理模型（AI 分块/QA 生成/文档摘要）
    file_processing_model: str | None = Field(default=None)
    # 主分片策略：general / faq / table_first
    chunk_strategy: str = Field(default="general")
    chunk_size: int = Field(default=1000)
    overlap_size: int = Field(default=100)
    # 自定义分隔符，支持管道分隔的多个分隔符，如 "。|,|？|\\n\\n"
    chunk_separator: str = Field(default="\n\n")
    # 按文档类型覆盖的分片策略
    table_chunk_strategy: str = Field(default="")
    faq_chunk_strategy: str = Field(default="")
    title_priority_enabled: bool = Field(default=True)
    # A2 原文位置定位：解析阶段已产出 page_ranges（页码→字符区间），
    # 开启后按 chunk 正文在原文中的位置回填 source_page，供引用跳转原文页码。
    # 默认关闭（灰度开关），仅影响新入库文档，不改变既有分块/检索行为。
    source_page_backfill_enabled: bool = Field(default=False)
    # 清洗开关：默认全开，与历史无条件全量清洗的行为一致。
    # Java 预设模板（PresetRegistry）下发 false 时跳过对应步骤，实现 light/standard/strict 分级。
    clean_level: str = Field(default="standard")
    remove_headers_footers: bool = Field(default=True)
    remove_toc_noise: bool = Field(default=True)
    fix_broken_lines: bool = Field(default=True)
    unify_fullwidth_chars: bool = Field(default=True)
    remove_special_symbols: bool = Field(default=True)
    normalize_list_markers: bool = Field(default=True)
    remove_duplicate_paragraphs: bool = Field(default=True)
    # 多模态模型（用于图片 OCR 后的语义描述增强，从 kb_model 表解析）
    multimodal_model: str | None = Field(default=None)
    # 多模态 Embedding 模型（图片向量化，与文本共享向量空间，从 kb_model 表解析）
    multimodal_embedding_model: str | None = Field(default=None)
    multimodal_embedding_api_url: str | None = Field(default=None)
    multimodal_embedding_api_key: str | None = Field(default=None)
    # KB 级知识图谱开关：关闭时不抽取实体、不写 Neo4j、查询不做图谱召回，
    # 但历史图谱数据保留；与部署级 NEO4J_ENABLED 总闸取 AND。默认关闭。
    enable_graph: bool = Field(default=False)
    # 扩展参数：存储 presetOverrides 中不属于以上字段的额外配置
    # 如 code_entity_extraction, cleaning_rules, metadata_extraction, retrieval_field_mapping 等
    raw_extra: dict = Field(default_factory=dict)


class AppSettings(BaseModel):
    service_code: str = Field(default="ai-rag-service-python")
    env: str = Field(default="dev")
    # 向量库后端：qdrant（默认）/ milvus。写入侧由工厂按此创建，检索侧 Java 同步切换。
    vector_store_type: str = Field(default="qdrant")
    java_gateway: JavaGatewaySettings = Field(default_factory=JavaGatewaySettings)
    mysql: MySQLSettings = Field(default_factory=MySQLSettings)
    redis: RedisSettings = Field(default_factory=RedisSettings)
    retry: RetrySettings = Field(default_factory=RetrySettings)
    object_storage: ObjectStorageSettings = Field(default_factory=ObjectStorageSettings)
    search: SearchSettings = Field(default_factory=SearchSettings)
    qdrant: QdrantSettings = Field(default_factory=QdrantSettings)
    milvus: MilvusSettings = Field(default_factory=MilvusSettings)
    model_services: ModelServiceSettings = Field(default_factory=ModelServiceSettings)
    pipeline: PipelineSettings = Field(default_factory=PipelineSettings)
    neo4j: Neo4jSettings = Field(default_factory=Neo4jSettings)
    mq: MqSettings = Field(default_factory=MqSettings)


def load_settings() -> AppSettings:
    return AppSettings(
        service_code=os.getenv("SERVICE_CODE", "ai-rag-service-python"),
        env=os.getenv("ENV", os.getenv("env", "dev")),
        vector_store_type=os.getenv("VECTOR_STORE_TYPE", "qdrant").strip().lower(),
        java_gateway=JavaGatewaySettings(
            base_url=os.getenv("JAVA_INTERNAL_BASE_URL", "http://localhost:8080/ai-rag-service-java"),
            callback_path=os.getenv("JAVA_TASK_CALLBACK_PATH", "/internal/rag/tasks/callback"),
            stage_path=os.getenv("JAVA_TASK_STAGE_PATH", "/internal/rag/tasks/stages"),
            timeout_ms=int(os.getenv("JAVA_TASK_CALLBACK_TIMEOUT_MS", "3000")),
            max_retries=int(os.getenv("JAVA_TASK_CALLBACK_MAX_RETRIES", "3")),
            gw_sys_id=os.getenv("GW_SYS_ID", ""),
            gw_access_key_secret=os.getenv("GW_ACCESS_KEY_SECRET", ""),
        ),
        mysql=MySQLSettings(
            host=os.getenv("MYSQL_HOST", "localhost"),
            port=int(os.getenv("MYSQL_PORT", "3306")),
            database=os.getenv("MYSQL_DB", "rag_knowledge_base"),
            username=os.getenv("MYSQL_USER", "root"),
            password=os.getenv("MYSQL_PASSWORD", "123456"),
            connect_timeout_seconds=int(os.getenv("MYSQL_CONNECT_TIMEOUT_SECONDS", "3")),
            enabled=os.getenv("MYSQL_ENABLED", "true").lower() == "true",
        ),
        redis=RedisSettings(
            url=os.getenv("REDIS_URL", "redis://127.0.0.1:6379/0"),
            lock_prefix=os.getenv("REDIS_LOCK_PREFIX", "kb_task:"),
            lock_ttl_seconds=int(os.getenv("REDIS_LOCK_TTL_SECONDS", "30")),
            task_stale_timeout_seconds=int(os.getenv("TASK_STALE_TIMEOUT_SECONDS", "120")),
            task_heartbeat_interval_seconds=int(os.getenv("TASK_HEARTBEAT_INTERVAL_SECONDS", "20")),
            enabled=os.getenv("REDIS_ENABLED", "false").lower() == "true",
        ),
        mq=MqSettings(
            driver=os.getenv("RAG_TASK_DRIVER", "http").strip().lower(),
            url=os.getenv("RABBITMQ_URL", "amqp://guest:guest@localhost:5672/"),
            exchange=os.getenv("RAG_MQ_EXCHANGE", "rag.task.exchange"),
            queue=os.getenv("RAG_MQ_QUEUE", "rag.task.ingest"),
            routing_key=os.getenv("RAG_MQ_ROUTING_KEY", "rag.task.ingest"),
            dlq=os.getenv("RAG_MQ_DLQ", "rag.task.dlq"),
            prefetch_count=int(os.getenv("RAG_MQ_PREFETCH", "4")),
            consumer_tag=os.getenv("RAG_MQ_CONSUMER_TAG", "airag-worker"),
        ),
        retry=RetrySettings(
            base_delay_seconds=int(os.getenv("RETRY_BASE_DELAY_SECONDS", "30")),
            max_delay_seconds=int(os.getenv("RETRY_MAX_DELAY_SECONDS", "300")),
            backoff_multiplier=float(os.getenv("RETRY_BACKOFF_MULTIPLIER", "2.0")),
            max_concurrent_tasks=int(os.getenv("TASK_MAX_CONCURRENT", "2")),
        ),
        object_storage=ObjectStorageSettings(
            storage_type=os.getenv("OBJECT_STORAGE_TYPE", "minio"),
            endpoint=os.getenv("OBJECT_STORAGE_ENDPOINT", "http://localhost:9000"),
            bucket=os.getenv("OBJECT_STORAGE_BUCKET", "ai-rag"),
            access_key=os.getenv("OBJECT_STORAGE_ACCESS_KEY", "minioadmin"),
            secret_key=os.getenv("OBJECT_STORAGE_SECRET_KEY", "minioadmin"),
            root_prefix=os.getenv("OBJECT_STORAGE_ROOT_PREFIX", "raw/"),
            secure=os.getenv("OBJECT_STORAGE_SECURE", "false").lower() == "true",
            enabled=os.getenv("OBJECT_STORAGE_ENABLED", "false").lower() == "true",
        ),
        search=SearchSettings(
            engine_type=os.getenv("SEARCH_ENGINE_TYPE", "opensearch"),
            host=os.getenv("SEARCH_HOST", "localhost"),
            port=int(os.getenv("SEARCH_PORT", "9200")),
            username=os.getenv("SEARCH_USERNAME"),
            password=os.getenv("SEARCH_PASSWORD"),
            item_index=os.getenv("SEARCH_INDEX_ITEM", "rag-item"),
            chunk_index=os.getenv("SEARCH_INDEX_CHUNK", "rag-chunk"),
            timeout_ms=int(os.getenv("SEARCH_TIMEOUT_MS", "10000")),
            use_ssl=os.getenv("SEARCH_USE_SSL", "false").lower() == "true",
            enabled=os.getenv("SEARCH_ENABLED", "true").lower() == "true",
        ),
        qdrant=QdrantSettings(
            url=os.getenv("QDRANT_URL", "http://localhost:6333"),
            api_key=os.getenv("QDRANT_API_KEY"),
            chunk_collection=os.getenv("QDRANT_COLLECTION_CHUNK", "rag-chunk"),
            entity_collection=os.getenv("QDRANT_COLLECTION_ENTITY", "rag-entity"),
            timeout_ms=int(os.getenv("QDRANT_TIMEOUT_MS", "10000")),
            vector_size=int(os.getenv("QDRANT_VECTOR_SIZE", "3072")),
            distance=os.getenv("QDRANT_DISTANCE", "COSINE"),
            enabled=os.getenv("QDRANT_ENABLED", "true").lower() == "true",
        ),
        milvus=MilvusSettings(
            url=os.getenv("MILVUS_URL", "http://localhost:19530"),
            api_key=os.getenv("MILVUS_API_KEY") or None,
            collection=os.getenv("MILVUS_COLLECTION", "rag-chunk"),
            entity_collection=os.getenv("MILVUS_COLLECTION_ENTITY", "rag-entity"),
            timeout_ms=int(os.getenv("MILVUS_TIMEOUT_MS", "10000")),
            vector_size=int(os.getenv("MILVUS_VECTOR_SIZE", "3072")),
            metric_type=os.getenv("MILVUS_METRIC_TYPE", "COSINE"),
            enabled=os.getenv("MILVUS_ENABLED", "true").lower() == "true",
        ),
        model_services=ModelServiceSettings(
            # Embedding/Rerank 端点与模型统一由 Web 模型管理页(kb_model)配置，随任务 payload /
            # model_params 运行时下发；此处仅保留占位默认值以维持类型契约，不从配置文件读取。
            embedding_api_url="",
            embedding_api_key=None,
            embedding_model="placeholder-embedding-model",
            embedding_batch_size=int(os.getenv("EMBEDDING_BATCH_SIZE", "16")),
            embedding_timeout_ms=int(os.getenv("EMBEDDING_TIMEOUT_MS", "60000")),
            embedding_model_registry=None,
            rerank_api_url="",
            rerank_api_key=None,
            rerank_model="placeholder-rerank-model",
            rerank_top_n=int(os.getenv("RERANK_TOP_N", "10")),
            rerank_timeout_ms=int(os.getenv("RERANK_TIMEOUT_MS", "3000")),
            # LLM 由 Web 模型管理页配置（kb_model 表），不再从配置文件读取。
            # 字段保留空/placeholder 默认值，仅为兼容运行时通过 model_params 注入前的类型契约；
            # 所有下游（route/hyde/multihop/ask）在 placeholder 下走既有保守降级。
            llm_api_url="",
            llm_api_key=None,
            llm_model="placeholder-llm-model",
            llm_timeout_ms=5000,
            llm_max_tokens=2048,
            eval_judge_api_url=os.getenv("EVAL_JUDGE_API_URL") or None,
            eval_judge_api_key=os.getenv("EVAL_JUDGE_API_KEY") or None,
            eval_judge_model=os.getenv("EVAL_JUDGE_MODEL") or None,
            eval_judge_timeout_ms=int(os.getenv("EVAL_JUDGE_TIMEOUT_MS", "60000")),
            eval_judge_max_tokens=int(os.getenv("EVAL_JUDGE_MAX_TOKENS", "2048")),
            model_probe_timeout_seconds=int(os.getenv("MODEL_PROBE_TIMEOUT_SECONDS", "10")),
        ),
        pipeline=PipelineSettings(
            parse_max_file_size_mb=int(os.getenv("PARSE_MAX_FILE_SIZE_MB", "50")),
            parse_allowed_extensions=[item.strip() for item in os.getenv("PARSE_ALLOWED_EXTENSIONS", "txt,md,markdown,pdf,docx,doc,xlsx,xls,html,htm,png,jpg,jpeg,tiff,bmp,mp3,wav,m4a,flac,ogg,aac").split(",") if item.strip()],
            chunk_max_chars=int(os.getenv("CHUNK_MAX_CHARS", "1000")),
            chunk_min_chars=int(os.getenv("CHUNK_MIN_CHARS", "100")),
            chunk_overlap_ratio=float(os.getenv("CHUNK_OVERLAP_RATIO", "0.1")),
            chunk_default_strategy=os.getenv("CHUNK_DEFAULT_STRATEGY", "title"),
            chunk_whole_document_max_chars=int(os.getenv("CHUNK_WHOLE_DOCUMENT_MAX_CHARS", str(128 * 1024))),
            enable_ocr=os.getenv("ENABLE_OCR", "false").lower() == "true",
            ocr_provider=os.getenv("OCR_PROVIDER"),
            enable_mineru=os.getenv("ENABLE_MINERU", "false").lower() == "true",
            mineru_api_url=os.getenv("MINERU_API_URL"),
            mineru_api_key=os.getenv("MINERU_API_KEY"),
            mineru_timeout=float(os.getenv("MINERU_TIMEOUT", "120")),
            enable_pdf_table=os.getenv("ENABLE_PDF_TABLE", "false").lower() == "true",
            enable_asr=os.getenv("ENABLE_ASR", "false").lower() == "true",
            asr_api_url=os.getenv("ASR_API_URL"),
            asr_api_key=os.getenv("ASR_API_KEY"),
            asr_model=os.getenv("ASR_MODEL", "whisper-1"),
            asr_timeout=float(os.getenv("ASR_TIMEOUT", "120")),
            enable_multimodal=os.getenv("ENABLE_MULTIMODAL", "false").lower() == "true",
            multimodal_model=os.getenv("MULTIMODAL_MODEL"),
            multimodal_api_url=os.getenv("MULTIMODAL_API_URL"),
            multimodal_api_key=os.getenv("MULTIMODAL_API_KEY"),
            multimodal_timeout=float(os.getenv("MULTIMODAL_TIMEOUT", "30.0")),
            multimodal_embedding_model=os.getenv("MULTIMODAL_EMBEDDING_MODEL"),
            multimodal_embedding_api_url=os.getenv("MULTIMODAL_EMBEDDING_API_URL"),
            multimodal_embedding_api_key=os.getenv("MULTIMODAL_EMBEDDING_API_KEY"),
            enable_graph_rag=os.getenv("ENABLE_GRAPH_RAG", "false").lower() == "true",
            allow_in_memory_index_fallback=os.getenv(
                "ALLOW_IN_MEMORY_INDEX_FALLBACK", "false"
            ).lower() == "true",
            enable_entity_normalization=os.getenv(
                "ENABLE_ENTITY_NORMALIZATION", "false"
            ).lower() == "true",
            enable_relationship_expansion=os.getenv(
                "ENABLE_RELATIONSHIP_EXPANSION", "false"
            ).lower() == "true",
            relationship_expansion_timeout_ms=int(
                os.getenv("RELATIONSHIP_EXPANSION_TIMEOUT_MS", "3000")
            ),
            relationship_sync_batch_size=int(
                os.getenv("RELATIONSHIP_SYNC_BATCH_SIZE", "200")
            ),
            relationship_max_hops=int(os.getenv("RELATIONSHIP_MAX_HOPS", "2")),
            relationship_neighbor_limit=int(
                os.getenv("RELATIONSHIP_NEIGHBOR_LIMIT", "50")
            ),
            relationship_chunk_limit=int(
                os.getenv("RELATIONSHIP_CHUNK_LIMIT", "50")
            ),
            enable_content_security=os.getenv(
                "ENABLE_CONTENT_SECURITY", "false"
            ).lower() == "true",
            content_security_mode=os.getenv("CONTENT_SECURITY_MODE", "warn"),
            content_security_max_findings=int(
                os.getenv("CONTENT_SECURITY_MAX_FINDINGS", "500")
            ),
        ),
        neo4j=Neo4jSettings(
            url=os.getenv("NEO4J_URL", "bolt://127.0.0.1:7687"),
            username=os.getenv("NEO4J_USERNAME", "neo4j"),
            password=os.getenv("NEO4J_PASSWORD", "neo123456"),
            database=os.getenv("NEO4J_DATABASE", "neo4j"),
            enabled=os.getenv("NEO4J_ENABLED", "false").lower() == "true",
        ),
    )
