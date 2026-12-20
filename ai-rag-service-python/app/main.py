import asyncio
import logging
import os

# 根据 ENV 环境变量加载对应的 .env.<ENV> 文件
# 必须在所有业务模块 import 之前执行，保证 os.getenv 在各模块中均可读取到正确的值
from dotenv import load_dotenv

_VALID_ENVS = {"dev", "test", "uat", "pro"}
_env = os.getenv("env", "dev").lower()
if _env not in _VALID_ENVS:
    raise ValueError(f"ENV='{_env}' 无效，必须是 {_VALID_ENVS} 之一")

# 分层加载（优先级从低到高）：
#   1. .env          —— 公共配置 / 默认值，所有环境共享
#   2. .env.<ENV>    —— 环境专属配置，覆盖公共默认值
#   3. 真实环境变量   —— K8s / CI 注入，始终最高（load_dotenv 不覆盖真实环境变量）
load_dotenv(".env", override=True, interpolate=False)
load_dotenv(f".env.{_env}", override=True, interpolate=False)

import uvicorn
from fastapi import FastAPI

from app.api import health
from app.api.internal import router as internal_search_router
from app.core.config import load_settings
from app.core.logging import setup_logging
from app.middleware import RequestLoggingMiddleware, TraceIdMiddleware

logger = logging.getLogger(__name__)


async def _check_infra_readiness() -> dict:
    """检查所有基础设施的就绪状态。

    模型（Embedding / Rerank / LLM）统一由 Web「系统管理→模型管理」页面配置
    （kb_model 表），由 Java 在运行时解析并随任务/payload 下发给 Python。
    配置文件不再提供任何模型端点，因此启动期不做模型探活，也不因模型缺失而拒绝启动。
    - 基础设施（MySQL/Redis/Qdrant/ES/对象存储）不就绪 → ERROR + RuntimeError
    """
    settings = load_settings()
    status: dict[str, str] = {}

    # ===== 模型服务 — 不在启动期校验 =====
    # Embedding/Rerank/LLM 均从 kb_model 表运行时获取，启动无从校验、也不应产生噪声日志。
    # 实际可用性由调用时（入库向量化 / 检索重排 / 问答）显式处理与降级。
    logger.info("Models are configured at runtime via Web model registry; skipping startup probes")

    # ===== MySQL — 必须具备（若启用） =====
    mysql_enabled = settings.mysql.enabled
    if mysql_enabled:
        try:
            import aiomysql
            conn = await aiomysql.connect(
                host=settings.mysql.host,
                port=settings.mysql.port,
                user=settings.mysql.username,
                password=settings.mysql.password,
                db=settings.mysql.database,
                connect_timeout=settings.mysql.connect_timeout_seconds,
            )
            conn.close()
            logger.info("MySQL is ready", extra={"host": settings.mysql.host, "port": settings.mysql.port, "database": settings.mysql.database})
            status["mysql"] = "ready"
        except Exception as e:
            logger.error(
                "MySQL is unreachable",
                extra={"host": settings.mysql.host, "port": settings.mysql.port, "database": settings.mysql.database, "error": str(e)},
            )
            raise RuntimeError(f"MySQL unreachable: {settings.mysql.host}:{settings.mysql.port}") from e
    else:
        logger.info("MySQL is disabled, skipping readiness check")
        status["mysql"] = "disabled"

    # ===== Redis — 启用时强制检查，显式关闭则保持与 RedisClient 一致的单实例降级语义 =====
    if settings.redis.enabled:
        try:
            from redis.asyncio import Redis
            r = Redis.from_url(settings.redis.url, decode_responses=True)
            await r.ping()
            await r.aclose()
            logger.info("Redis is ready", extra={"url": settings.redis.url})
            status["redis"] = "ready"
        except Exception as e:
            logger.error("Redis is unreachable", extra={"url": settings.redis.url, "error": str(e)})
            raise RuntimeError(f"Redis unreachable: {settings.redis.url}") from e
    else:
        logger.warning("Redis is disabled; only single-worker development/testing is supported")
        status["redis"] = "disabled"

    # ===== 向量库 — 按 VECTOR_STORE_TYPE 检查实际后端（qdrant / milvus） =====
    store_type = getattr(settings, "vector_store_type", "qdrant") or "qdrant"
    if store_type == "milvus":
        try:
            import httpx
            async with httpx.AsyncClient(timeout=5) as hc:
                headers = {}
                if settings.milvus.api_key:
                    headers["Authorization"] = f"Bearer {settings.milvus.api_key}"
                resp = await hc.post(
                    settings.milvus.url.rstrip("/") + "/v2/vectordb/collections/list",
                    json={}, headers=headers,
                )
                resp.raise_for_status()
            logger.info("Milvus is ready", extra={"url": settings.milvus.url, "collection": settings.milvus.collection})
            status["vector_store"] = "milvus:ready"
        except Exception as e:
            logger.error("Milvus is unreachable", extra={"url": settings.milvus.url, "error": str(e)})
            raise RuntimeError(f"Milvus unreachable: {settings.milvus.url}") from e
    elif settings.qdrant.enabled:
        try:
            from qdrant_client import QdrantClient as RawQdrantClient
            qdrant_kwargs = {"url": settings.qdrant.url, "timeout": 5}
            if settings.qdrant.api_key:
                qdrant_kwargs["api_key"] = settings.qdrant.api_key
            client = RawQdrantClient(**qdrant_kwargs)
            await asyncio.to_thread(client.get_collections)
            logger.info("Qdrant is ready", extra={"url": settings.qdrant.url, "collection": settings.qdrant.chunk_collection})
            status["vector_store"] = "qdrant:ready"
        except Exception as e:
            logger.error("Qdrant is unreachable", extra={"url": settings.qdrant.url, "error": str(e)})
            raise RuntimeError(f"Qdrant unreachable: {settings.qdrant.url}") from e
    else:
        logger.info("Vector store is disabled, skipping readiness check")
        status["vector_store"] = "disabled"

    # ===== Elasticsearch — 必须具备（若启用） =====
    search_enabled = settings.search.enabled
    if search_enabled:
        try:
            from elasticsearch import Elasticsearch
            scheme = "https" if settings.search.use_ssl else "http"
            hosts = [f"{scheme}://{settings.search.host}:{settings.search.port}"]
            basic_auth = (
                (settings.search.username, settings.search.password)
                if settings.search.username and settings.search.password
                else None
            )
            es_client = Elasticsearch(
                hosts=hosts,
                basic_auth=basic_auth,
                verify_certs=False,
                request_timeout=3,
            )
            await asyncio.to_thread(es_client.ping)
            logger.info("Elasticsearch is ready", extra={"host": settings.search.host, "port": settings.search.port})
            status["opensearch"] = "ready"
        except Exception as e:
            logger.error("Elasticsearch is unreachable", extra={"host": settings.search.host, "port": settings.search.port, "error": str(e)})
            raise RuntimeError(f"Elasticsearch unreachable: {settings.search.host}:{settings.search.port}") from e
    else:
        logger.info("OpenSearch is disabled, skipping readiness check")
        status["opensearch"] = "disabled"

    # ===== Object Storage (S3 compatible) — 强制检查，必须可用 =====
    # 统一走 S3 抽象客户端，不再直接依赖 MinIO SDK；后端可为 MinIO/RustFS/SeaweedFS/AWS S3。
    from app.infra.storage import ObjectStorageClient
    object_storage = ObjectStorageClient.from_settings(settings)
    try:
        exists = await object_storage.health_check()
        logger.info(
            "Object Storage is ready",
            extra={**object_storage.describe(), "bucket_exists": exists},
        )
        status["object_storage"] = "ready"
    except Exception as e:
        logger.error(
            "Object Storage is unreachable",
            extra={**object_storage.describe(), "error": str(e)},
        )
        raise RuntimeError(f"Object Storage unreachable: {settings.object_storage.endpoint}") from e

    # ===== Java Gateway — 非阻塞检查 =====
    jg = settings.java_gateway
    logger.info(
        "Java Gateway configured",
        extra={"base_url": jg.base_url, "callback_path": jg.callback_path, "timeout_ms": jg.timeout_ms, "max_retries": jg.max_retries},
    )

    return status


def create_app() -> FastAPI:
    """创建并配置 FastAPI 应用实例。"""
    setup_logging()

    service_code = load_settings().service_code

    # 注意：不设置 root_path。平台网关 / Java 调用时路径携带 /{service_code} 前缀且网关不剥离，
    # 因此必须通过 include_router 显式注册带前缀的路由（与 health 的 /{service_code}/health 一致）。
    # 若同时设置 root_path 与 prefix，TestClient/网关会重复剥离导致路由匹配失败。
    app = FastAPI(
        title="Python Service",
    )

    # 注册 traceId 中间件（最外层，注入 trace_id 到 request.state）
    app.add_middleware(TraceIdMiddleware)

    # 注册请求日志中间件
    app.add_middleware(RequestLoggingMiddleware)

    # 注册健康检查路由（根路径，K8s 探针直接访问 /health）
    app.include_router(health.router)
    # 同时注册带 service_code 前缀的 health/readiness 路由（兼容平台探针 /{service_code}/health）
    app.include_router(health.router, prefix=f"/{service_code}")
    # 业务路由以 /internal 为前缀，同时注册带 service_code 前缀的版本（Java 经网关调用时路径带前缀）。
    app.include_router(internal_search_router)
    app.include_router(internal_search_router, prefix=f"/{service_code}")

    # MQ consumer 强引用（仅 rabbitmq 模式创建），shutdown 时优雅停止
    mq_consumer = None

    # 启动事件：检查所有基础设施和模型就绪状态
    @app.on_event("startup")
    async def startup_check():
        nonlocal mq_consumer
        logger.info(
            "Running infrastructure readiness checks",
            extra={"env": _env, "service_code": service_code},
        )
        status = await _check_infra_readiness()
        ready_count = sum(1 for v in status.values() if v == "ready")
        degraded_count = sum(1 for v in status.values() if v == "degraded")
        disabled_count = sum(1 for v in status.values() if v == "disabled")
        logger.info(
            "Application started successfully",
            extra={
                "env": _env,
                "service_code": service_code,
                "ready_count": ready_count,
                "degraded_count": degraded_count,
                "disabled_count": disabled_count,
                "status": status,
            },
        )

        # 任务驱动通道：仅 rabbitmq 模式启动 MQ consumer；
        # 默认 http 模式不加载、不 import aio-pika，行为与无 MQ 版本完全一致。
        settings = load_settings()
        if settings.mq.driver == "rabbitmq":
            logger.info("Task driver=rabbitmq, starting MQ consumer")
            from app.worker.mq_consumer import MqTaskConsumer
            mq_consumer = MqTaskConsumer()
            await mq_consumer.start()
        else:
            logger.info("Task driver=http, MQ consumer disabled")

    @app.on_event("shutdown")
    async def shutdown_mq():
        if mq_consumer is not None:
            await mq_consumer.stop()

    return app


app = create_app()

if __name__ == "__main__":
    uvicorn.run(
        app,
        host="0.0.0.0",
        port=80,
        log_level="info",
    )
