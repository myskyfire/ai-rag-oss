"""模型调用限流器（跨副本并发上限 + QPS 限速）。

设计目标
--------
1. 防止多个 Python worker 副本同时打同一个模型供应商，把配额打爆或触发 429。
2. 配置来自 Redis 动态配置（Java「系统管理 → 动态配置」页面写入 rag:dynamic-config），
   页面改完下一次调用即生效，无需重启；未配置时不限流、零额外开销。
3. Redis 未启用/异常时降级为进程内限流（单副本有效），fail-open 不阻断主链路。

配置项（与 Java DynamicConfigCatalogService 共用 key）：
- ``model.max-concurrency``：单个模型同时进行的调用数上限（0/未配置 = 不限）
- ``model.qps``：单个模型每秒最大请求数（0/未配置 = 不限）

两种限流独立生效、互不依赖；key 按 (kind, model_code) 维度隔离，
embedding / rerank / llm 各自计数，不同模型互不干扰。
"""

from __future__ import annotations

import asyncio
import logging
import os
import time
from collections import defaultdict, deque
from contextlib import asynccontextmanager
from typing import AsyncIterator

from app.core.config import load_settings

logger = logging.getLogger(__name__)

_DYNAMIC_CONFIG_KEY = "rag:dynamic-config"
_SWITCH_MAX_CONCURRENCY = "model.max-concurrency"
_SWITCH_QPS = "model.qps"

# 并发闸门 Lua：INCR 后若超上限则 DECR 回滚并返回 0；否则刷新 TTL 返回 1。
_ACQUIRE_CONCURRENCY = """
local current = redis.call('INCR', KEYS[1])
if current > tonumber(ARGV[1]) then
    redis.call('DECR', KEYS[1])
    return 0
end
redis.call('EXPIRE', KEYS[1], ARGV[2])
return 1
"""
_RELEASE_CONCURRENCY = """
local current = redis.call('DECR', KEYS[1])
if current <= 0 then
    redis.call('DEL', KEYS[1])
end
return 0
"""
# QPS 滑动窗口 Lua：清理窗口外记录，未超限则写入并允许，超限返回 0。
_QPS_ACQUIRE = """
local now = redis.call('TIME')
local now_ms = tonumber(now[1]) * 1000 + math.floor(tonumber(now[2]) / 1000)
local window_start = now_ms - tonumber(ARGV[1])
redis.call('ZREMRANGEBYSCORE', KEYS[1], 0, window_start)
local count = redis.call('ZCARD', KEYS[1])
if count >= tonumber(ARGV[2]) then
    return 0
end
redis.call('ZADD', KEYS[1], now_ms, ARGV[3])
redis.call('PEXPIRE', KEYS[1], ARGV[1])
return 1
"""


def _env_int(name: str, default: int = 0) -> int:
    try:
        return int(os.getenv(name, str(default)))
    except (ValueError, TypeError):
        return default


class ModelRateLimiter:
    """全局单例；首次使用时懒加载配置与 Redis 连接。"""

    def __init__(self) -> None:
        self._settings = load_settings()
        self._enabled = self._settings.redis.enabled
        self._redis = None  # type: ignore[assignment]
        self._init_attempted = False

        # 进程内兜底状态
        self._local_semaphores: dict[str, asyncio.Semaphore] = {}
        self._local_qps: dict[str, deque[float]] = defaultdict(deque)
        self._local_lock = asyncio.Lock()

        # 配置值缓存（秒级刷新，避免每次调用都读 Redis）
        self._cfg_max_concurrency: int = _env_int("MODEL_MAX_CONCURRENCY", 0)
        self._cfg_qps: int = _env_int("MODEL_QPS", 0)
        self._cfg_loaded_at: float = 0.0
        self._cfg_ttl = 5.0

    async def _get_redis(self):  # type: ignore[no-untyped-def]
        if not self._enabled or self._init_attempted:
            return self._redis
        self._init_attempted = True
        if not self._enabled:
            return None
        try:
            from redis.asyncio import Redis

            self._redis = Redis.from_url(self._settings.redis.url, decode_responses=True)
            await self._redis.ping()
        except Exception as exc:  # noqa: BLE001 - 限流故障不影响主链路
            logger.warning("【模型限流】Redis 连接失败，降级进程内限流 | reason=%s", exc)
            self._redis = None
        return self._redis

    async def _load_config(self) -> None:
        """从 Redis 动态配置刷新限流值；失败时沿用上次/环境变量值。"""
        now = time.monotonic()
        if now - self._cfg_loaded_at < self._cfg_ttl:
            return
        self._cfg_loaded_at = now
        redis = await self._get_redis()
        if redis is None:
            return
        try:
            raw_cc = await redis.hget(_DYNAMIC_CONFIG_KEY, _SWITCH_MAX_CONCURRENCY)
            raw_qps = await redis.hget(_DYNAMIC_CONFIG_KEY, _SWITCH_QPS)
            if raw_cc is not None:
                self._cfg_max_concurrency = self._parse(raw_cc, "并发上限")
            if raw_qps is not None:
                self._cfg_qps = self._parse(raw_qps, "QPS")
        except Exception as exc:  # noqa: BLE001 - fail-open
            logger.warning("【模型限流】读取动态配置失败，沿用当前值 | reason=%s", exc)

    @staticmethod
    def _parse(raw: object, label: str) -> int:
        try:
            value = int(str(raw).strip())
        except (ValueError, TypeError):
            logger.warning("【模型限流】非法%s配置，忽略 | raw=%s", label, raw)
            return 0
        return value if value >= 0 else 0

    @asynccontextmanager
    async def guard(self, kind: str, model_code: str,
                    max_concurrency: int | None = None,
                    qps: int | None = None) -> AsyncIterator[None]:
        """包裹一次模型调用；按 (kind, model_code) 施加并发上限与 QPS 限速。

        限额优先级：调用方传入的每模型限额（来自 kb_model.ext_config）> 全局动态配置。
        未配置任何限流时直接 yield，零额外开销；Redis 故障 fail-open。
        """
        await self._load_config()
        # per-model 覆盖：None 表示调用方未提供，回退全局；0 表示显式"不限"。
        max_cc = self._cfg_max_concurrency if max_concurrency is None else max(0, max_concurrency)
        qps = self._cfg_qps if qps is None else max(0, qps)
        if max_cc <= 0 and qps <= 0:
            yield
            return

        redis = await self._get_redis()
        suffix = f"{kind}:{model_code or 'default'}"
        cc_key = f"rag:model-cc:{suffix}"
        qps_key = f"rag:model-qps:{suffix}"

        acquired_cc = False
        try:
            if max_cc > 0:
                acquired_cc = await self._acquire_concurrency(redis, cc_key, max_cc, suffix)
            if qps > 0:
                await self._acquire_qps(redis, qps_key, qps, suffix)
            yield
        finally:
            if acquired_cc:
                await self._release_concurrency(redis, cc_key, suffix)

    # ── 并发闸门 ────────────────────────────────────────────────────
    async def _acquire_concurrency(self, redis, key: str, limit: int, label: str) -> bool:  # type: ignore[no-untyped-def]
        if redis is None:
            sem = self._local_semaphores.setdefault(key, asyncio.Semaphore(limit))
            await sem.acquire()
            return True
        try:
            # 等待最多 timeout 秒，避免供应商持久 429 时请求无限挂起
            deadline = time.monotonic() + 30.0
            while True:
                ok = await redis.eval(_ACQUIRE_CONCURRENCY, 1, key, limit, 300)
                if ok:
                    return True
                if time.monotonic() >= deadline:
                    logger.warning("【模型限流】并发闸门等待超时，放行 | key=%s | limit=%d", label, limit)
                    return False  # fail-open：超时后不占用槽位，也不阻断
                await asyncio.sleep(0.05)
        except Exception as exc:  # noqa: BLE001 - fail-open
            logger.warning("【模型限流】并发计数异常，放行 | key=%s | reason=%s", label, exc)
            return False

    async def _release_concurrency(self, redis, key: str, label: str) -> None:  # type: ignore[no-untyped-def]
        if redis is None:
            sem = self._local_semaphores.get(key)
            if sem is not None:
                sem.release()
            return
        try:
            await redis.eval(_RELEASE_CONCURRENCY, 1, key)
        except Exception as exc:  # noqa: BLE001 - fail-open
            logger.warning("【模型限流】并发释放异常 | key=%s | reason=%s", label, exc)

    # ── QPS 滑动窗口 ──────────────────────────────────────────────
    async def _acquire_qps(self, redis, key: str, qps: int, label: str) -> None:  # type: ignore[no-untyped-def]
        if redis is None:
            while True:
                async with self._local_lock:
                    bucket = self._local_qps[key]
                    now = time.monotonic()
                    while bucket and bucket[0] <= now - 1.0:
                        bucket.popleft()
                    if len(bucket) < qps:
                        bucket.append(now)
                        return
                    wait = bucket[0] + 1.0 - now
                await asyncio.sleep(max(wait, 0.01))
            return
        try:
            import uuid

            deadline = time.monotonic() + 30.0
            while True:
                ok = await redis.eval(_QPS_ACQUIRE, 1, key, 1000, qps, f"{time.time_ns()}-{uuid.uuid4().hex[:8]}")
                if ok:
                    return
                if time.monotonic() >= deadline:
                    logger.warning("【模型限流】QPS 闸门等待超时，放行 | key=%s | qps=%d", label, qps)
                    return
                await asyncio.sleep(0.05)
        except Exception as exc:  # noqa: BLE001 - fail-open
            logger.warning("【模型限流】QPS 计数异常，放行 | key=%s | reason=%s", label, exc)


_limiter: ModelRateLimiter | None = None


def get_model_rate_limiter() -> ModelRateLimiter:
    global _limiter
    if _limiter is None:
        _limiter = ModelRateLimiter()
    return _limiter


def reset_model_rate_limiter() -> None:
    """仅用于测试：重置单例。"""
    global _limiter
    _limiter = None
