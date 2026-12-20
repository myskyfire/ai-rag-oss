"""
Redis 客户端（分布式锁、任务抢占）。

启用 Redis 时，任务锁必须由 Redis 提供；连接或命令失败不会降级为进程内锁，
以免多 Worker 在 Redis 故障期间并发执行同一任务。显式关闭 Redis 时仅允许
单 Worker 开发/测试使用进程内锁。
"""

import logging
import secrets
from collections.abc import Awaitable, Callable

from redis.asyncio import Redis
from redis.exceptions import RedisError


logger = logging.getLogger(__name__)

_COMPARE_AND_DELETE = """
if redis.call('get', KEYS[1]) == ARGV[1] then
    return redis.call('del', KEYS[1])
end
return 0
"""
_COMPARE_AND_RENEW = """
if redis.call('get', KEYS[1]) == ARGV[1] then
    return redis.call('pexpire', KEYS[1], ARGV[2])
end
return 0
"""


class RedisLockError(RuntimeError):
    """Redis 分布式锁不可用或调用失败。"""


class RedisClient:
    _shared_held_locks: dict[str, str] = {}

    def __init__(self, url: str, lock_prefix: str = "kb_task:", enabled: bool = False) -> None:
        self.url = url
        self.lock_prefix = lock_prefix
        self.enabled = enabled
        self._client: Redis | None = None
        # Redis 显式关闭仅用于单进程开发/测试；锁表必须跨 RedisClient 实例共享。
        self._held_locks = self._shared_held_locks

    async def _get_client(self) -> Redis | None:
        if not self.enabled:
            return None
        if self._client is None:
            try:
                client = Redis.from_url(self.url, decode_responses=True)
                await client.ping()
                self._client = client
                logger.info("【Redis】客户端初始化成功 | url=%s", self.url)
            except RedisError as exc:
                logger.exception("【Redis】连接失败，已拒绝分布式锁操作 | url=%s", self.url)
                raise RedisLockError("Redis is required for distributed task locking") from exc
        return self._client

    async def ping(self) -> None:
        """在启用 Redis 的环境验证连接；禁用时不建立连接。"""
        client = await self._get_client()
        if client is not None:
            try:
                await client.ping()
            except RedisError as exc:
                raise RedisLockError("Redis ping failed") from exc

    def _normalize_key(self, key: str) -> str:
        if key.startswith(self.lock_prefix):
            return key
        return f"{self.lock_prefix}{key}"

    async def acquire_lock(self, key: str, ttl_seconds: int) -> str | None:
        """以随机 token 获取锁，成功时返回该 token。"""
        if ttl_seconds <= 0:
            raise ValueError("ttl_seconds must be positive")
        normalized_key = self._normalize_key(key)
        token = secrets.token_urlsafe(32)
        client = await self._get_client()
        if client is None:
            logger.info("【Redis】获取锁（显式禁用的单实例模式）| key=%s | ttl=%ds", normalized_key, ttl_seconds)
            if normalized_key in self._held_locks:
                return None
            self._held_locks[normalized_key] = token
            return token
        try:
            acquired = await client.set(normalized_key, token, ex=ttl_seconds, nx=True)
            return token if acquired else None
        except RedisError as exc:
            raise RedisLockError("Redis acquire lock failed") from exc

    async def renew_lock(self, key: str, token: str, ttl_seconds: int) -> bool:
        """仅当 token 仍是锁所有者时续租。"""
        if ttl_seconds <= 0:
            raise ValueError("ttl_seconds must be positive")
        normalized_key = self._normalize_key(key)
        client = await self._get_client()
        if client is None:
            return self._held_locks.get(normalized_key) == token
        try:
            result = await client.eval(_COMPARE_AND_RENEW, 1, normalized_key, token, ttl_seconds * 1000)
            return bool(result)
        except RedisError as exc:
            raise RedisLockError("Redis renew lock failed") from exc

    async def release_lock(self, key: str, token: str) -> bool:
        """仅删除自己持有的锁，绝不删除已被其他 Worker 接管的锁。"""
        normalized_key = self._normalize_key(key)
        client = await self._get_client()
        if client is None:
            if self._held_locks.get(normalized_key) != token:
                return False
            del self._held_locks[normalized_key]
            return True
        try:
            result = await client.eval(_COMPARE_AND_DELETE, 1, normalized_key, token)
            return bool(result)
        except RedisError as exc:
            raise RedisLockError("Redis release lock failed") from exc

    async def has_valid_lock(self, key: str) -> bool:
        """检查任务锁是否仍有效；Redis 异常向上抛出以便恢复器 fail-closed。"""
        normalized_key = self._normalize_key(key)
        client = await self._get_client()
        if client is None:
            return normalized_key in self._held_locks
        try:
            return bool(await client.exists(normalized_key))
        except RedisError as exc:
            raise RedisLockError("Redis check lock failed") from exc

    async def maintain_lock(
        self,
        key: str,
        token: str,
        ttl_seconds: int,
        ownership_lost: Callable[[], Awaitable[None]],
    ) -> None:
        """按 TTL 的三分之一续租；失去所有权或 Redis 故障时通知调用方。"""
        import asyncio

        interval = max(1.0, ttl_seconds / 3)
        while True:
            await asyncio.sleep(interval)
            try:
                renewed = await self.renew_lock(key, token, ttl_seconds)
            except RedisLockError:
                logger.exception("【Redis】任务锁续租失败 | key=%s", self._normalize_key(key))
                await ownership_lost()
                return
            if not renewed:
                logger.error("【Redis】任务锁已不属于当前 Worker | key=%s", self._normalize_key(key))
                await ownership_lost()
                return

    async def hget(self, key: str, field: str) -> str | None:
        """读取 hash 字段（不套锁前缀），用于读 Java 下发的动态配置。

        Java 侧 DynamicConfigService 把页面可配项写在 ``rag:dynamic-config`` hash。
        Redis 不可用或未启用时返回 None，由调用方回退到 .env 默认值，不阻断任务。
        """
        if not self.enabled:
            return None
        try:
            client = await self._get_client()
            if client is None:
                return None
            return await client.hget(key, field)
        except RedisError as exc:
            logger.warning("【Redis】读取 hash 失败，回退默认值 | key=%s | field=%s | reason=%s",
                           key, field, exc)
            return None

    async def close(self) -> None:
        if self._client is not None:
            await self._client.aclose()
            self._client = None
