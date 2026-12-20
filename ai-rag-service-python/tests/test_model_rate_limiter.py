"""模型限流器测试：未配置直通、进程内并发上限、进程内 QPS 限速。

全部走进程内兜底路径（redis=None），不依赖真实 Redis。
"""

import asyncio

import pytest

from app.infra import model_rate_limiter as mrl
from app.infra.model_rate_limiter import ModelRateLimiter
from app.infra.model_clients import _limit_from_config


def _limiter(max_cc: int = 0, qps: int = 0) -> ModelRateLimiter:
    limiter = ModelRateLimiter()
    limiter._enabled = False
    limiter._cfg_max_concurrency = max_cc
    limiter._cfg_qps = qps
    limiter._cfg_loaded_at = 1e9  # 阻止 _load_config 重置（未启用 Redis 时其实也不改）
    return limiter


@pytest.mark.anyio
async def test_no_limit_passes_through() -> None:
    limiter = _limiter(0, 0)
    async with limiter.guard("llm", "gpt-x"):
        pass  # 未配置时直接 yield


@pytest.mark.anyio
async def test_concurrency_limit_caps_inflight() -> None:
    limiter = _limiter(max_cc=2, qps=0)
    inflight = 0
    peak = 0

    async def work() -> None:
        nonlocal inflight, peak
        async with limiter.guard("llm", "m1"):
            inflight += 1
            peak = max(peak, inflight)
            await asyncio.sleep(0.05)
            inflight -= 1

    await asyncio.gather(*(work() for _ in range(6)))
    assert peak == 2


@pytest.mark.anyio
async def test_concurrency_is_per_model() -> None:
    limiter = _limiter(max_cc=1, qps=0)
    inflight_a = 0
    inflight_b = 0
    peak_overlap = 0

    async def work(model: str, counter: str) -> None:
        nonlocal peak_overlap
        async with limiter.guard("llm", model):
            if counter == "a":
                nonlocal inflight_a
                inflight_a += 1
            else:
                nonlocal inflight_b
                inflight_b += 1
            await asyncio.sleep(0.05)
            peak_overlap = max(peak_overlap, 1 if inflight_a and inflight_b else 0)
            if counter == "a":
                inflight_a -= 1
            else:
                inflight_b -= 1

    await asyncio.gather(work("m1", "a"), work("m2", "b"))
    # 不同模型各自有 1 个槽，应可并行
    assert peak_overlap == 1


@pytest.mark.anyio
async def test_qps_limit_spaces_calls() -> None:
    limiter = _limiter(0, qps=2)
    stamps: list[float] = []

    async def work() -> None:
        async with limiter.guard("rerank", "r1"):
            stamps.append(asyncio.get_running_loop().time())

    # 4 次调用、QPS=2 → 至少分两批，第二批比第一批晚约 1s
    await asyncio.gather(*(work() for _ in range(4)))
    assert len(stamps) == 4
    assert sorted(stamps)[2] - sorted(stamps)[0] >= 0.8


def test_parse_invalid_config_is_zero() -> None:
    assert ModelRateLimiter._parse("abc", "QPS") == 0
    assert ModelRateLimiter._parse("-5", "QPS") == 0
    assert ModelRateLimiter._parse(" 8 ", "QPS") == 8


def test_limit_from_config_prefix_isolation() -> None:
    cfg = {
        "embedding_max_concurrency": 4,
        "embedding_qps": 10,
        "reranker_max_concurrency": 2,
        "llm_qps": 5,
    }
    assert _limit_from_config(cfg, "embedding_") == (4, 10)
    assert _limit_from_config(cfg, "reranker_") == (2, None)
    assert _limit_from_config(cfg, "llm_") == (None, 5)
    assert _limit_from_config({}, "embedding_") == (None, None)
    assert _limit_from_config({"embedding_max_concurrency": "bad"}, "embedding_") == (None, None)


@pytest.mark.anyio
async def test_guard_per_model_override_beats_global() -> None:
    # 全局给的是不限（0），per-model 传入并发=1，应生效
    limiter = _limiter(0, 0)
    inflight = 0
    peak = 0

    async def work() -> None:
        nonlocal inflight, peak
        async with limiter.guard("llm", "m", max_concurrency=1, qps=None):
            inflight += 1
            peak = max(peak, inflight)
            await asyncio.sleep(0.03)
            inflight -= 1

    await asyncio.gather(*(work() for _ in range(5)))
    assert peak == 1


@pytest.mark.anyio
async def test_guard_explicit_zero_means_unlimited() -> None:
    # 全局给并发=1，per-model 显式传 0（不限），应放行全部并发
    limiter = _limiter(1, 0)
    limiter._cfg_loaded_at = 1e9
    inflight = 0
    peak = 0

    async def work() -> None:
        nonlocal inflight, peak
        async with limiter.guard("llm", "m", max_concurrency=0, qps=None):
            inflight += 1
            peak = max(peak, inflight)
            await asyncio.sleep(0.03)
            inflight -= 1

    await asyncio.gather(*(work() for _ in range(5)))
    assert peak == 5
