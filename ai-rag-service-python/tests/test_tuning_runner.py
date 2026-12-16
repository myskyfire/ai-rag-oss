"""参数微调实验执行器测试。

覆盖：搜索空间解析、目标函数、采样边界、完整 run 流程（mock 检索与回调）、
最优参数选择、异常回调。
"""

import json
from typing import Any
from unittest.mock import AsyncMock, MagicMock, patch

import pytest

from app.worker.tuning.tuning_runner import TuningRunner


def _make_runner() -> TuningRunner:
    with patch("app.worker.tuning.tuning_runner.load_settings") as mock_settings:
        settings = MagicMock()
        gw = settings.java_gateway
        gw.base_url = "http://java"
        gw.timeout_ms = 5000
        gw.max_retries = 1
        gw.gw_sys_id = "sys"
        gw.gw_access_key_secret = "secret"
        mock_settings.return_value = settings
        with patch("app.worker.tuning.tuning_runner.httpx.AsyncClient"):
            runner = TuningRunner()
    runner._max_retries = 1
    return runner


def _payload(**overrides: Any) -> dict:
    payload = {
        "task_code": "TUNE-TEST001",
        "dataset_id": 1,
        "kb_id": 10,
        "search_space": json.dumps({
            "top_k": {"type": "int", "low": 5, "high": 10},
            "search_mode": {"type": "categorical", "choices": ["hybrid", "vector"]},
        }),
        "n_trials": 3,
        "cases": [
            {"case_id": 1, "question": "q1",
             "expected_chunk_ids": json.dumps(["c1", "c2"]), "expected_doc_ids": None},
            {"case_id": 2, "question": "q2",
             "expected_chunk_ids": json.dumps(["c3"]), "expected_doc_ids": None},
        ],
    }
    payload.update(overrides)
    return payload


class TestSearchSpaceParsing:
    def test_解析合法搜索空间(self):
        space = TuningRunner._parse_search_space(json.dumps({
            "top_k": {"type": "int", "low": 5, "high": 30},
            "ratio": {"type": "float", "low": 0.1, "high": 0.9},
            "search_mode": {"type": "categorical", "choices": ["hybrid", "vector"]},
        }))
        assert set(space) == {"top_k", "ratio", "search_mode"}
        assert space["top_k"] == {"type": "int", "low": 5, "high": 30}

    def test_非法json返回空(self):
        assert TuningRunner._parse_search_space("not-json") == {}

    def test_缺失边界或choices的定义被丢弃(self):
        space = TuningRunner._parse_search_space({
            "top_k": {"type": "int", "low": 5},          # 缺 high
            "search_mode": {"type": "categorical"},       # 缺 choices
            "ratio": {"type": "unknown", "low": 1, "high": 2},  # 未知类型
        })
        assert space == {}

    def test_非dict输入返回空(self):
        assert TuningRunner._parse_search_space(42) == {}


class TestObjective:
    def test_满分无延迟(self):
        score = TuningRunner._objective({"recall@5": 1.0, "ndcg@5": 1.0, "mrr": 1.0, "avgLatencyMs": 0})
        assert score == pytest.approx(1.0)

    def test_延迟受惩罚(self):
        score = TuningRunner._objective({"recall@5": 1.0, "ndcg@5": 1.0, "mrr": 1.0, "avgLatencyMs": 2000})
        assert score == pytest.approx(1.0 - 0.05 * 2)

    def test_零效果零分为负(self):
        score = TuningRunner._objective({"recall@5": 0.0, "ndcg@5": 0.0, "mrr": 0.0, "avgLatencyMs": 1000})
        assert score == pytest.approx(-0.05)


class TestSampler:
    def test_采样值都在边界内(self):
        runner = _make_runner()
        space = {"top_k": {"type": "int", "low": 5, "high": 10},
                 "search_mode": {"type": "categorical", "choices": ["hybrid", "vector"]}}
        sampler = runner._make_sampler(space, 10)
        for _ in range(20):
            params = next(sampler)
            assert 5 <= params["top_k"] <= 10
            assert params["search_mode"] in ("hybrid", "vector")

    def test_固定种子可复现(self):
        runner = _make_runner()
        space = {"top_k": {"type": "int", "low": 1, "high": 1000}}
        s1 = [next(runner._make_sampler(space, 5))["top_k"] for _ in range(5)]
        s2 = [next(runner._make_sampler(space, 5))["top_k"] for _ in range(5)]
        assert s1 == s2

    def test_白名单外参数被过滤(self):
        runner = _make_runner()
        space = {"top_k": {"type": "int", "low": 1, "high": 10},
                 "chunk_strategy": {"type": "categorical", "choices": ["a"]}}  # 不支持
        sampler = runner._make_sampler(space, 3)
        params = next(sampler)
        assert "chunk_strategy" not in params


@pytest.mark.anyio
class TestRunFlow:
    @pytest.fixture
    def anyio_backend(self):
        return "asyncio"

    async def test_完整流程选择最优并回调(self):
        runner = _make_runner()

        async def fake_recall(query, kb_ids=None, search_mode="hybrid", top_k=20, trace_id=None, filters=None):
            # 大 top_k 召回更全（模拟真实差异）
            if top_k >= 8:
                return [
                    {"chunk_id": "c1", "item_id": "i1", "score": 0.9},
                    {"chunk_id": "c2", "item_id": "i1", "score": 0.8},
                    {"chunk_id": "c3", "item_id": "i2", "score": 0.7},
                ]
            return [{"chunk_id": "c1", "item_id": "i1", "score": 0.9}]

        worker = MagicMock()
        worker.recall = AsyncMock(side_effect=fake_recall)

        callback_bodies = []

        async def fake_post(body, task_code):
            callback_bodies.append(body)
            return {"success": True}

        with patch("app.worker.tuning.tuning_runner.MultiRecallWorker", return_value=worker), \
             patch.object(TuningRunner, "_post_callback", side_effect=fake_post):
            result = await runner.run(_payload())

        assert result["success"] is True
        assert len(callback_bodies) == 1
        body = callback_bodies[0]
        assert body["taskStatus"] == "completed"
        assert body["completedTrials"] == 3
        assert len(body["trialResults"]) == 3
        assert body["bestParams"]["top_k"] >= 8
        assert body["bestScore"] > 0
        # 每个用例被检索了 2 次/试验 × 3 试验 = 6 次
        assert worker.recall.call_count == 6

    async def test_无用例回调失败(self):
        runner = _make_runner()
        callback_bodies = []

        async def fake_post(body, task_code):
            callback_bodies.append(body)
            return {"success": True}

        with patch.object(TuningRunner, "_post_callback", side_effect=fake_post):
            result = await runner.run(_payload(cases=[]))

        assert result["success"] is True
        assert callback_bodies[0]["taskStatus"] == "failed"
        assert "无评测用例" in callback_bodies[0]["errorMessage"]

    async def test_空搜索空间回调失败(self):
        runner = _make_runner()
        callback_bodies = []

        async def fake_post(body, task_code):
            callback_bodies.append(body)
            return {"success": True}

        with patch.object(TuningRunner, "_post_callback", side_effect=fake_post):
            await runner.run(_payload(search_space="{}"))

        assert callback_bodies[0]["taskStatus"] == "failed"

    async def test_执行异常回调失败(self):
        runner = _make_runner()
        callback_bodies = []

        async def fake_post(body, task_code):
            callback_bodies.append(body)
            return {"success": True}

        worker = MagicMock()
        worker.recall = AsyncMock(side_effect=RuntimeError("qdrant down"))

        with patch("app.worker.tuning.tuning_runner.MultiRecallWorker", return_value=worker), \
             patch.object(TuningRunner, "_post_callback", side_effect=fake_post):
            await runner.run(_payload())

        assert callback_bodies[0]["taskStatus"] == "failed"
        assert "qdrant down" in callback_bodies[0]["errorMessage"]
