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

import httpx
import uvicorn
from fastapi import FastAPI

from app.api import health
from app.api.internal import router as internal_search_router
from app.core.config import load_settings
from app.core.logging import setup_logging
from app.middleware import RequestLoggingMiddleware, TraceIdMiddleware

logger = logging.getLogger(__name__)


def _is_model_configured(api_url: str, model: str) -> bool:
    """判断模型是否已配置真实地址而非占位符。"""
    return bool(api_url and not model.startswith("placeholder-"))


async def _check_model_readiness(name: str, api_url: str, model: str, api_key: str | None = None, probe_payload: dict | None = None, timeout: float = 10) -> bool:
    """检查模型服务是否可达且能正常处理请求。

    通过 POST 请求探测模型 API 连通性。4xx/5xx 或超时返回 False。
    """
    try:
        async with httpx.AsyncClient(timeout=timeout) as client:
            headers = {"Content-Type": "application/json"}
            if api_key:
                headers["Authorization"] = f"Bearer {api_key}"
            # 用最小合法的请求探测；不同模型类型用不同 payload
            if probe_payload is None:
                probe_payload = {"model": model, "input": ["test"]}
            resp = await client.post(
                api_url,
                json=probe_payload,
                headers=headers,
            )
            if 200 <= resp.status_code < 300:
                logger.debug(
                    "%s model probe succeeded", name,
                    extra={"api_url": api_url, "status_code": resp.status_code},
                )
                return True
            logger.warning(
                "%s model probe failed with status %d", name, resp.status_code,
                extra={"api_url": api_url},
            )
            return False
    except Exception:
        return False


async def _check_infra_readiness() -> dict:
    """检查所有基础设施和模型的就绪状态。

    返回状态摘要，其中：
    - rerank / llm 不就绪 → 仅 WARNING 日志，后续降级处理
    - 其他组件不就绪 → ERROR 日志 + 抛出 RuntimeError
    """
    settings = load_settings()
    ms = settings.model_services
    probe_timeout = float(ms.model_probe_timeout_seconds)
    status: dict[str, str] = {}

    # ===== Embedding 模型 — 必须具备 =====
    embedding_configured = _is_model_configured(ms.embedding_api_url, ms.embedding_model)
    if not embedding_configured:
        logger.error(
            "Embedding model is NOT configured",
            extra={"api_url": ms.embedding_api_url, "model": ms.embedding_model},
        )
        raise RuntimeError("Embedding model is not configured, cannot start")
    embedding_ok = await _check_model_readiness("Embedding", ms.embedding_api_url, ms.embedding_model, ms.embedding_api_key, timeout=probe_timeout)
    if embedding_ok:
        logger.info("Embedding model is ready", extra={"api_url": ms.embedding_api_url, "model": ms.embedding_model})
        status["embedding"] = "ready"
    else:
        logger.error(
            "Embedding model is unreachable",
            extra={"api_url": ms.embedding_api_url, "model": ms.embedding_model},
        )
        raise RuntimeError(f"Embedding model unreachable: {ms.embedding_api_url}")

    # ===== Rerank 模型 — 不就绪降级 =====
    rerank_configured = _is_model_configured(ms.rerank_api_url, ms.rerank_model)
    if rerank_configured:
        rerank_ok = await _check_model_readiness("Rerank", ms.rerank_api_url, ms.rerank_model, ms.rerank_api_key,
                                                       probe_payload={"model": ms.rerank_model, "query": "test", "documents": ["test"]}, timeout=probe_timeout)
        if rerank_ok:
            logger.info("Rerank model is ready", extra={"api_url": ms.rerank_api_url, "model": ms.rerank_model})
            status["rerank"] = "ready"
        else:
            logger.warning(
                "Rerank model is unreachable, will degrade to score-based fallback",
                extra={"api_url": ms.rerank_api_url, "model": ms.rerank_model},
            )
            status["rerank"] = "degraded"
    else:
        logger.warning(
            "Rerank model is not configured, will degrade to score-based fallback",
            extra={"api_url": ms.rerank_api_url, "model": ms.rerank_model},
        )
        status["rerank"] = "degraded"

    # ===== LLM 模型 — 不就绪降级 =====
    llm_configured = _is_model_configured(ms.llm_api_url, ms.llm_model)
    if llm_configured:
        llm_ok = await _check_model_readiness(
            "LLM", ms.llm_api_url, ms.llm_model, ms.llm_api_key,
            probe_payload={"model": ms.llm_model, "messages": [{"role": "user", "content": "hi"}], "max_tokens": 10},
            timeout=probe_timeout,
        )
        if llm_ok:
            logger.info("LLM model is ready", extra={"api_url": ms.llm_api_url, "model": ms.llm_model})
            status["llm"] = "ready"
        else:
            logger.warning(
                "LLM model is unreachable, will degrade to placeholder response",
                extra={"api_url": ms.llm_api_url, "model": ms.llm_model},
            )
            status["llm"] = "degraded"
    else:
        logger.warning(
            "LLM model is not configured, will degrade to placeholder response",
            extra={"api_url": ms.llm_api_url, "model": ms.llm_model},
        )
        status["llm"] = "degraded"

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

    # ===== Qdrant — 必须具备（若启用） =====
    qdrant_enabled = settings.qdrant.enabled
    if qdrant_enabled:
        try:
            from qdrant_client import QdrantClient as RawQdrantClient
            qdrant_kwargs = {"url": settings.qdrant.url, "timeout": 5}
            if settings.qdrant.api_key:
                qdrant_kwargs["api_key"] = settings.qdrant.api_key
            client = RawQdrantClient(**qdrant_kwargs)
            await asyncio.to_thread(client.get_collections)
            logger.info("Qdrant is ready", extra={"url": settings.qdrant.url, "collection": settings.qdrant.chunk_collection})
            status["qdrant"] = "ready"
        except Exception as e:
            logger.error("Qdrant is unreachable", extra={"url": settings.qdrant.url, "error": str(e)})
            raise RuntimeError(f"Qdrant unreachable: {settings.qdrant.url}") from e
    else:
        logger.info("Qdrant is disabled, skipping readiness check")
        status["qdrant"] = "disabled"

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

    # 启动事件：检查所有基础设施和模型就绪状态
    @app.on_event("startup")
    async def startup_check():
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

    return app


app = create_app()

if __name__ == "__main__":
    uvicorn.run(
        app,
        host="0.0.0.0",
        port=80,
        log_level="info",
    )
