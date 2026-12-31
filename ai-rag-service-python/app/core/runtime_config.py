"""运行期动态配置读取器（与 Java DynamicConfigCatalogService 共用 Redis hash）。

Java 侧把平台管理员在「参数中心」页面可改的运行参数写入 Redis hash
``rag:dynamic-config``，Python worker 每次使用时读取即可热生效，无需重启。

约定：
- 只读整型配置项，带默认值与合法范围校验；
- Redis 未启用 / 读取失败 / 值非法或越界 → 记录告警并回退默认值，不阻断任务；
- 共享读取器带 2 秒级短缓存，避免高频循环内反复打 Redis；调用方也可传入
  自己的 RedisClient（如 TaskConsumer）直接读取。
"""

from __future__ import annotations

import logging
import time

from app.infra.redis_client import RedisClient

logger = logging.getLogger(__name__)

DYNAMIC_CONFIG_KEY = "rag:dynamic-config"

SWITCH_TASK_MAX_CONCURRENT = "task.max-concurrent"
TASK_MAX_CONCURRENT_DEFAULT = 2
TASK_MAX_CONCURRENT_MIN = 1
TASK_MAX_CONCURRENT_MAX = 16

SWITCH_TASK_LIGHT_MAX_CONCURRENT = "task.light-max-concurrent"
TASK_LIGHT_MAX_CONCURRENT_DEFAULT = 0
TASK_LIGHT_MAX_CONCURRENT_MIN = 0
TASK_LIGHT_MAX_CONCURRENT_MAX = 16

SWITCH_EMBEDDING_BATCH_SIZE = "embedding.batch-size"
EMBEDDING_BATCH_SIZE_DEFAULT = 16
EMBEDDING_BATCH_SIZE_MIN = 1
EMBEDDING_BATCH_SIZE_MAX = 256

_CACHE_TTL_SECONDS = 2.0
_shared_client: RedisClient | None = None
_cache: dict[str, tuple[float, int]] = {}


def _get_shared_client() -> RedisClient:
    global _shared_client
    if _shared_client is None:
        from app.core.config import load_settings

        settings = load_settings()
        _shared_client = RedisClient(
            url=settings.redis.url,
            lock_prefix=settings.redis.lock_prefix,
            enabled=settings.redis.enabled,
        )
    return _shared_client


async def _read_raw(key: str, redis_client: RedisClient | None = None) -> str | None:
    client = redis_client if redis_client is not None else _get_shared_client()
    try:
        return await client.hget(DYNAMIC_CONFIG_KEY, key)
    except Exception as exc:  # noqa: BLE001 - RedisLockError 等均降级为默认值
        logger.warning("【动态配置】读取失败，回退默认值 | key=%s | reason=%s", key, exc)
        return None


async def get_dynamic_int(
    key: str,
    default: int,
    min_value: int,
    max_value: int,
    *,
    redis_client: RedisClient | None = None,
    use_cache: bool = True,
) -> int:
    """读取整型动态配置；非法/越界/读取失败一律回退 default。"""
    now = time.monotonic()
    if use_cache and redis_client is None:
        cached = _cache.get(key)
        if cached is not None and now - cached[0] < _CACHE_TTL_SECONDS:
            return cached[1]

    raw = await _read_raw(key, redis_client)
    if raw is None:
        return default
    try:
        value = int(str(raw).strip())
    except (ValueError, TypeError):
        logger.warning("【动态配置】配置值非法，回退默认 | key=%s | raw=%s | default=%s", key, raw, default)
        return default
    if value < min_value or value > max_value:
        logger.warning(
            "【动态配置】配置值越界(%s~%s)，回退默认 | key=%s | raw=%s | default=%s",
            min_value, max_value, key, raw, default,
        )
        return default
    if use_cache and redis_client is None:
        _cache[key] = (now, value)
    return value


async def resolve_embedding_batch_size(default: int = EMBEDDING_BATCH_SIZE_DEFAULT) -> int:
    """当前生效的 Embedding 批量大小（页面动态配置 embedding.batch-size，1~256）。"""
    fallback = default if isinstance(default, int) and EMBEDDING_BATCH_SIZE_MIN <= default <= EMBEDDING_BATCH_SIZE_MAX else EMBEDDING_BATCH_SIZE_DEFAULT
    return await get_dynamic_int(
        SWITCH_EMBEDDING_BATCH_SIZE,
        fallback,
        EMBEDDING_BATCH_SIZE_MIN,
        EMBEDDING_BATCH_SIZE_MAX,
    )


async def resolve_task_concurrency(
    default_total: int,
    redis_client: RedisClient | None = None,
) -> tuple[int, int]:
    """当前生效的任务并发度（总并发, 轻量池并发）。

    - task.max-concurrent：总并发（1~16），缺省回退 default_total；
    - task.light-max-concurrent：轻量池并发（0~16），0 表示自动取总并发一半（至少 1）。
    """
    total_default = max(TASK_MAX_CONCURRENT_MIN, min(TASK_MAX_CONCURRENT_MAX, int(default_total or TASK_MAX_CONCURRENT_DEFAULT)))
    total = await get_dynamic_int(
        SWITCH_TASK_MAX_CONCURRENT,
        total_default,
        TASK_MAX_CONCURRENT_MIN,
        TASK_MAX_CONCURRENT_MAX,
        redis_client=redis_client,
        use_cache=False,
    )
    light = await get_dynamic_int(
        SWITCH_TASK_LIGHT_MAX_CONCURRENT,
        TASK_LIGHT_MAX_CONCURRENT_DEFAULT,
        TASK_LIGHT_MAX_CONCURRENT_MIN,
        TASK_LIGHT_MAX_CONCURRENT_MAX,
        redis_client=redis_client,
        use_cache=False,
    )
    light_limit = light if light > 0 else max(1, total // 2)
    return total, max(1, min(light_limit, total))
