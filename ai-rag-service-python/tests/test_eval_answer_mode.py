"""answer 评测模式集成测试：检索→生成→判官→组包→回调 全链路（mock 外部依赖）。"""
from __future__ import annotations

import json
from types import SimpleNamespace
from unittest.mock import AsyncMock, patch

import pytest

from app.worker.eval.eval_runner import EvalRunner


def make_runner() -> EvalRunner:
    r = EvalRunner.__new__(EvalRunner)
    r._base_url = "https://java.invalid"
    r._timeout_ms = 1000
    r._max_retries = 1
    r._gw_sys_id = ""
    r._gw_access_key_secret = ""
    r._client = AsyncMock()
    r._client.post = AsyncMock(
        return_value=SimpleNamespace(status_code=200, raise_for_status=lambda: None, json=lambda: {}, content=b"{}")
    )
    # 判官模型配置由 Java 经 eval_config.judge_model_params 下发（不再读取 EVAL_JUDGE_* 环境变量）
    r._settings = SimpleNamespace(
        model_services=SimpleNamespace(llm_model="gen-model")
    )
    return r


@pytest.mark.anyio
async def test_run_answer_end_to_end_packages_answer_metrics() -> None:
    runner = make_runner()

    recall_worker = AsyncMock()
    recall_worker.recall.return_value = [
        {"chunk_id": "c1", "item_id": "d1", "score": 0.9, "chunk_text": "事实A内容", "title": "文档1"},
        {"chunk_id": "c2", "item_id": "d2", "score": 0.7, "chunk_text": "事实B内容", "title": "文档2"},
    ]

    qa_worker = AsyncMock()
    qa_worker.ask.return_value = {"answer": "答案包含事实A与事实B"}
    qa_worker.generate_raw.return_value = {"answer": "{}"}

    async def fake_faith(q, a, ctx, gen_fn, cfg):
        return {
            "faithfulness": 1.0, "hallucination_rate": 0.0,
            "claims": [{"claim": "事实A", "supported": True, "reason": "ctx[1]"}],
            "found": True,
        }

    async def fake_rel(q, a, gen_fn, cfg):
        return {"answer_relevancy": 1.0, "found": True, "reason": "切题"}

    with patch("app.worker.eval.eval_runner.MultiRecallWorker", return_value=recall_worker), \
         patch("app.worker.eval.eval_runner.LlmWorker", return_value=qa_worker), \
         patch("app.worker.eval.eval_runner.judge_faithfulness", side_effect=fake_faith), \
         patch("app.worker.eval.eval_runner.judge_answer_relevancy", side_effect=fake_rel):
        result = await runner._run_answer(
            task_code="EVAL-TEST",
            cases=[{
                "case_id": 1,
                "question": "问题A？",
                "expected_chunk_ids": '["c1","c2"]',
                "expected_doc_ids": '["d1"]',
            }],
            kb_id=10,
            eval_config={
                "eval_mode": "answer", "top_k": 10, "search_mode": "hybrid",
                "judge_model_params": {
                    "llm_model": "judge-model",
                    "llm_api_url": "http://judge/v1",
                    "llm_api_key": "k",
                    "llm_max_tokens": 512,
                },
            },
        )

    # 回调成功
    assert result["callbackDelivered"] is True
    body = runner._client.post.call_args.kwargs["json"]

    # 逐用例结果带答案与答案质量指标
    case_result = body["caseResults"][0]
    assert case_result["answerText"] == "答案包含事实A与事实B"
    assert case_result["recallAtK"]  # 检索指标仍在
    quality = json.loads(case_result["answerMetricsJson"])
    assert quality["faithfulness"] == 1.0
    assert quality["answer_relevancy"] == 1.0
    assert quality["judge_model"] == "judge-model"
    assert quality["judge_self_bias"] is False

    # 聚合指标含答案质量，且 eval_mode=answer
    summary = json.loads(body["metricSummary"])
    assert summary["eval_mode"] == "answer"
    assert summary["faithfulness"] == 1.0
    assert summary["hallucination_rate"] == 0.0
    assert summary["answer_relevancy"] == 1.0
    assert summary["judged_cases"] == 1
