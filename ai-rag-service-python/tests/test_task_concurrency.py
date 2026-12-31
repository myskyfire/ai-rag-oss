"""任务并发度热更新与分池逻辑测试。

聚焦 TaskConsumer 新增的两个纯逻辑方法，用 __new__ 绕过重量级构造，
只注入其依赖的 RedisClient / 默认并发度，不触碰真实 MySQL/Redis/模型。
"""

import pytest

from app.worker.consumer.task_consumer import TaskConsumer
from app.worker.consumer.task_models import TaskRecord, TaskType


class FakeHashRedis:
    def __init__(self, values: dict[str, str] | None = None) -> None:
        self.values = values or {}

    async def hget(self, key: str, field: str) -> str | None:
        return self.values.get(field)


def _consumer_with(max_concurrent: int, redis_values: dict[str, str] | None) -> TaskConsumer:
    c = TaskConsumer.__new__(TaskConsumer)
    c._max_concurrent_tasks = max_concurrent
    c._redis_client = FakeHashRedis(redis_values)  # type: ignore[assignment]
    return c


@pytest.mark.anyio
async def test_dynamic_concurrency_overrides_default() -> None:
    c = _consumer_with(2, {"task.max-concurrent": "8"})
    assert await c._resolve_max_concurrent() == 8


@pytest.mark.anyio
async def test_dynamic_concurrency_falls_back_when_missing() -> None:
    c = _consumer_with(3, {})
    assert await c._resolve_max_concurrent() == 3


@pytest.mark.parametrize("raw", ["abc", "0", "17", "-1", " 9 "])
@pytest.mark.anyio
async def test_dynamic_concurrency_falls_back_on_invalid(raw: str) -> None:
    c = _consumer_with(4, {"task.max-concurrent": raw})
    expected = 9 if raw == " 9 " else 4  # 合法整数且带空白的应被 strip 后接受
    assert await c._resolve_max_concurrent() == expected


@pytest.mark.anyio
async def test_pool_concurrency_light_auto_half_and_explicit_override() -> None:
    # 未配置轻量池：自动取总并发度一半（至少 1）
    c = _consumer_with(2, {"task.max-concurrent": "8"})
    assert await c._resolve_pool_concurrency() == (8, 4)

    # 显式配置轻量池并发度：按配置生效，且不超过总并发度
    c2 = _consumer_with(2, {"task.max-concurrent": "8", "task.light-max-concurrent": "6"})
    assert await c2._resolve_pool_concurrency() == (8, 6)

    c3 = _consumer_with(2, {"task.max-concurrent": "8", "task.light-max-concurrent": "12"})
    assert await c3._resolve_pool_concurrency() == (8, 8)

    # 越界/非法值回退自动（0 表示自动）
    c4 = _consumer_with(2, {"task.max-concurrent": "8", "task.light-max-concurrent": "99"})
    assert await c4._resolve_pool_concurrency() == (8, 4)


def test_task_pool_partition() -> None:
    def rec(task_type: TaskType) -> TaskRecord:
        return TaskRecord(task_code="t", task_type=task_type)

    assert TaskConsumer._task_pool(rec(TaskType.PARSE)) == "ingest"
    assert TaskConsumer._task_pool(rec(TaskType.INDEX)) == "ingest"
    assert TaskConsumer._task_pool(rec(TaskType.SUMMARY)) == "enrich"
    assert TaskConsumer._task_pool(rec(TaskType.CHUNK_QUESTION)) == "enrich"
    assert TaskConsumer._task_pool(rec(TaskType.SYNC)) == "sync"
    assert TaskConsumer._task_pool(rec(TaskType.REINDEX)) == "sync"
