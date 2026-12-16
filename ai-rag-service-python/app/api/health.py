import logging

from fastapi import APIRouter, Response

from app.core.config import load_settings

logger = logging.getLogger(__name__)

router = APIRouter(tags=["health"])


@router.get("/health")
async def health_check():
    """健康检查端点。

    - Kubernetes livenessProbe / readinessProbe 均指向此端点。
    - 必须返回 HTTP 200 + 纯文本 "OK"。
    - 不能被任何认证/鉴权中间件拦截。
    """
    return Response(content="OK", status_code=200, media_type="text/plain")


@router.get("/readyz")
async def readiness_check() -> dict[str, object]:
    """报告已配置的 MySQL/Redis 状态，不暴露连接细节。"""
    settings = load_settings()
    components: dict[str, str] = {}

    if settings.mysql.enabled:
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
            components["mysql"] = "ready"
        except Exception:
            logger.warning("MySQL readiness probe failed", exc_info=True)
            components["mysql"] = "unready"
    else:
        components["mysql"] = "disabled"

    if settings.redis.enabled:
        try:
            from redis.asyncio import Redis

            client = Redis.from_url(settings.redis.url, decode_responses=True)
            await client.ping()
            await client.aclose()
            components["redis"] = "ready"
        except Exception:
            logger.warning("Redis readiness probe failed", exc_info=True)
            components["redis"] = "unready"
    else:
        components["redis"] = "disabled"

    required = [status for name, status in components.items() if status != "disabled"]
    ready = all(status == "ready" for status in required)
    return {"status": "ready" if ready else "unready", "components": components}


@router.get("/startupz")
async def startup_check():
    """启动完成探针。

    - 进程已启动即返回 200，标记容器可开始接收流量。
    - 与 /health（存活）和 /readyz（就绪，检查外部依赖）区分：
      本端点不检查外部依赖，仅表示应用已完成初始化、处于可调度状态。
    - 不能被任何认证/鉴权中间件拦截。
    """
    return Response(content="OK", status_code=200, media_type="text/plain")



async def recall_health_check():
    """召回路径健康检查端点。

    返回各路召回（vector/bm25/title/embedding）运行时健康状态，
    供监控系统采集。连续失败 >= 3 次的路径 degraded=true。
    """
    try:
        from app.worker.search_enhance.multi_recall_worker import get_recall_health

        health = get_recall_health()
        degraded_paths = [p for p, h in health.items() if h["degraded"]]
        return {
            "status": "DEGRADED" if degraded_paths else "UP",
            "degraded_paths": degraded_paths,
            "paths": health,
        }
    except ImportError:
        logger.warning("multi_recall_worker 模块未加载，召回健康检查跳过")
        return {"status": "UNKNOWN", "reason": "multi_recall_worker not loaded"}

