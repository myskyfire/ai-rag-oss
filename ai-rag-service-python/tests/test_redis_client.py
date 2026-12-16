import asyncio

import pytest

from app.infra.redis_client import RedisClient, RedisLockError


class FakeRedis:
    def __init__(self) -> None:
        self.values: dict[str, str] = {}
        self.expiries: dict[str, int] = {}

    async def ping(self) -> bool:
        return True

    async def set(self, key: str, value: str, ex: int, nx: bool) -> bool:
        if nx and key in self.values:
            return False
        self.values[key] = value
        self.expiries[key] = ex
        return True

    async def eval(self, script: str, count: int, key: str, token: str, *args: int) -> int:
        if self.values.get(key) != token:
            return 0
        if "del" in script:
            del self.values[key]
            self.expiries.pop(key, None)
            return 1
        self.expiries[key] = args[0]
        return 1


@pytest.mark.anyio
async def test_release_only_deletes_lock_owned_by_token() -> None:
    client = RedisClient("redis://unused", enabled=True)
    fake = FakeRedis()
    client._client = fake  # type: ignore[assignment]

    owner_token = await client.acquire_lock("task-1", 30)
    assert owner_token
    assert await client.release_lock("task-1", "another-worker") is False
    assert fake.values["kb_task:task-1"] == owner_token
    assert await client.release_lock("task-1", owner_token) is True
    assert "kb_task:task-1" not in fake.values


@pytest.mark.anyio
async def test_renew_only_extends_lock_owned_by_token() -> None:
    client = RedisClient("redis://unused", enabled=True)
    fake = FakeRedis()
    client._client = fake  # type: ignore[assignment]

    token = await client.acquire_lock("task-2", 30)
    assert token
    assert await client.renew_lock("task-2", "another-worker", 60) is False
    assert await client.renew_lock("task-2", token, 60) is True
    assert fake.expiries["kb_task:task-2"] == 60_000


@pytest.mark.anyio
async def test_enabled_redis_error_never_falls_back_to_process_lock(monkeypatch: pytest.MonkeyPatch) -> None:
    client = RedisClient("redis://unused", enabled=True)

    async def unavailable():
        raise RedisLockError("unavailable")

    monkeypatch.setattr(client, "_get_client", unavailable)
    with pytest.raises(RedisLockError):
        await client.acquire_lock("task-3", 30)
    assert client._held_locks == {}


@pytest.mark.anyio
async def test_explicitly_disabled_redis_uses_single_process_lock() -> None:
    client = RedisClient("redis://unused", enabled=False)
    token = await client.acquire_lock("task-4", 30)
    assert token
    assert await client.acquire_lock("task-4", 30) is None
    assert await client.release_lock("task-4", token) is True


@pytest.mark.anyio
async def test_maintainer_notifies_when_lock_ownership_is_lost(monkeypatch: pytest.MonkeyPatch) -> None:
    client = RedisClient("redis://unused", enabled=False)
    notified = asyncio.Event()

    async def ownership_lost() -> None:
        notified.set()

    async def lost(*args, **kwargs) -> bool:
        return False

    monkeypatch.setattr(client, "renew_lock", lost)
    task = asyncio.create_task(client.maintain_lock("task-5", "token", 3, ownership_lost))
    await asyncio.wait_for(notified.wait(), timeout=2)
    await task
