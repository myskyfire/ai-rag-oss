from __future__ import annotations

import json
from unittest.mock import AsyncMock, patch

import httpx
import pytest

from app.worker.eval.eval_runner import EvalRunner


def runner() -> EvalRunner:
    instance = EvalRunner.__new__(EvalRunner)
    instance._base_url = "https://java.invalid"
    instance._timeout_ms = 1_000
    instance._max_retries = 2
    instance._gw_sys_id = "worker"
    instance._gw_access_key_secret = "worker-secret"
    instance._client = AsyncMock()
    return instance


@pytest.mark.anyio
async def test_evaluate_one_prefers_expected_chunks_and_preserves_recall_metadata() -> None:
    instance = runner()
    recall_worker = AsyncMock()
    recall_worker.recall.return_value = [
        {"chunk_id": "chunk-1", "item_id": "doc-1", "score": 0.9, "recall_sources": ["vector"]},
        {"chunk_id": "chunk-2", "item_id": "doc-2", "score": 0.5, "recall_sources": ["bm25"]},
    ]

    result = await instance._evaluate_one(
        worker=recall_worker,
        case={
            "case_id": 8,
            "question": "积分如何兑换？",
            "expected_doc_ids": '["doc-1"]',
            "expected_chunk_ids": '["chunk-2"]',
        },
        kb_ids=["101"],
        search_mode="hybrid",
        top_k=5,
        trace_id="EVAL-8",
    )

    assert result["case_id"] == 8
    assert result["predicted_ids"] == ["chunk-1", "chunk-2"]
    assert result["expected_ids"] == ["chunk-2"]
    assert result["recall@5"] == 1.0
    assert result["mrr"] == 0.5
    assert result["hits"] == [
        {"chunk_id": "chunk-1", "item_id": "doc-1", "score": 0.9, "recall_sources": ["vector"]},
        {"chunk_id": "chunk-2", "item_id": "doc-2", "score": 0.5, "recall_sources": ["bm25"]},
    ]
    recall_worker.recall.assert_awaited_once_with(
        query="积分如何兑换？",
        kb_ids=["101"],
        search_mode="hybrid",
        top_k=5,
        trace_id="EVAL-8",
    )


def test_config_and_identifier_parsers_tolerate_invalid_input() -> None:
    assert EvalRunner._parse_eval_config('{"top_k": 8}') == {"top_k": 8}
    assert EvalRunner._parse_eval_config("not-json") == {}
    assert EvalRunner._parse_eval_config(["not", "a", "mapping"]) == {}
    assert EvalRunner._parse_json_list('[1, "chunk-2"]') == ["1", "chunk-2"]
    assert EvalRunner._parse_json_list("not-json") == []


@pytest.mark.anyio
async def test_run_isolates_case_failure_and_builds_completed_callback_payload() -> None:
    instance = runner()
    instance._callback_completed = AsyncMock(return_value={"callbackDelivered": True})
    successful = {
        "case_id": 1,
        "recalled_count": 1,
        "predicted_ids": ["chunk-1"],
        "expected_ids": ["chunk-1"],
        "hits": [{"recall_sources": ["vector"]}],
        "latency_ms": 12,
        "recall@5": 1.0,
        "ndcg@5": 1.0,
        "mrr": 1.0,
    }
    instance._evaluate_one = AsyncMock(side_effect=[successful, RuntimeError("bad case")])

    with patch("app.worker.eval.eval_runner.MultiRecallWorker", return_value=object()):
        result = await instance.run(
            {
                "task_code": "EVAL-101",
                "kb_id": 101,
                "eval_config": '{"search_mode": "keyword", "top_k": 3}',
                "cases": [
                    {"case_id": 1, "question": "正常问题"},
                    {"case_id": 2, "question": "异常问题"},
                    {"case_id": 3, "question": ""},
                ],
            }
        )

    assert result == {"callbackDelivered": True}
    instance._callback_completed.assert_awaited_once()
    callback = instance._callback_completed.await_args.kwargs
    assert callback["task_code"] == "EVAL-101"
    assert callback["total_cases"] == 3
    assert callback["completed_cases"] == 2
    assert callback["case_results"][1] == {
        "case_id": 2,
        "error": True,
        "error_message": "用例执行异常",
    }
    assert callback["metric_summary"]["total_cases"] == 2
    first_call = instance._evaluate_one.await_args_list[0].kwargs
    assert first_call["kb_ids"] == ["101"]
    assert first_call["search_mode"] == "keyword"
    assert first_call["top_k"] == 3


@pytest.mark.anyio
async def test_eval_callback_retries_with_new_nonce_and_stable_callback_id() -> None:
    instance = runner()
    requests = []

    async def post(url, json, headers):
        requests.append((url, json, headers))
        return httpx.Response(
            503 if len(requests) == 1 else 200,
            json={"accepted": True},
            request=httpx.Request("POST", url),
        )

    instance._client.post = post
    result = await instance._post_callback({"taskCode": "EVAL-retry", "taskStatus": "completed"}, "EVAL-retry")

    assert result["callbackDelivered"] is True
    assert len(requests) == 2
    assert requests[0][1]["callbackId"] == requests[1][1]["callbackId"]
    assert "X-Callback-Id" not in requests[0][2]
    assert requests[0][2]["sign-server-auth"].split("|")[0] == "worker"
    assert requests[1][2]["sign-server-auth"].split("|")[0] == "worker"


@pytest.mark.anyio
async def test_completed_callback_uses_camel_case_payload_and_gateway_headers() -> None:
    instance = runner()
    instance._post_callback = AsyncMock(return_value={"callbackDelivered": True})

    result = await instance._callback_completed(
        task_code="EVAL-102",
        total_cases=1,
        completed_cases=1,
        metric_summary={"recall@5": 1.0},
        case_results=[
            {
                "case_id": 10,
                "predicted_ids": ["chunk-1"],
                "recalled_doc_ids": ["doc-1"],
                "recalled_chunk_ids": ["chunk-1"],
                "recall@5": 1.0,
                "ndcg@5": 1.0,
                "mrr": 1.0,
                "latency_ms": 20,
            }
        ],
    )

    assert result == {"callbackDelivered": True}
    body, task_code = instance._post_callback.await_args.args
    assert task_code == "EVAL-102"
    assert body["taskCode"] == "EVAL-102"
    assert body["taskStatus"] == "completed"
    assert body["totalCases"] == 1
    assert body["completedCases"] == 1
    assert json.loads(body["metricSummary"]) == {"recall@5": 1.0}
    assert body["caseResults"][0]["caseId"] == 10
    assert json.loads(body["caseResults"][0]["recalledChunkIds"]) == ["chunk-1"]
    headers = instance._build_headers()
    assert headers["Content-Type"] == "application/json"
    assert headers["sysid"] == "worker"
    assert len(headers["sign-server-auth"].split("|")) == 3
    assert "X-Callback-Id" not in headers


@pytest.mark.anyio
async def test_anchor_mode_uses_semantic_anchor_matching() -> None:
    """anchor 模式：doc 逻辑键 + fingerprint 命中，输出 eval_core 口径（hit@10/recall/mrr）。"""
    instance = EvalRunner.__new__(EvalRunner)
    from unittest.mock import MagicMock
    instance._client = AsyncMock()
    fake_resp = MagicMock()
    fake_resp.status_code = 200
    fake_resp.content = b"{}"
    fake_resp.json.return_value = {}
    fake_resp.raise_for_status = lambda: None
    instance._client.post.return_value = fake_resp
    instance._base_url = "http://java.invalid"
    instance._gw_sys_id = "sys"
    instance._gw_access_key_secret = "sec"
    instance._timeout_ms = 1000
    instance._max_retries = 1

    async def fake_recall(query, kb_ids, search_mode, top_k, trace_id):
        return [
            {
                "item_id": "item-R",
                "chunk_text": "Qdrant 数据来源主要是 kbitemchunk",
                "fused_score": 0.9,
            },
            {
                "item_id": "item-X",
                "chunk_text": "完全无关的内容",
                "fused_score": 0.5,
            },
        ]

    import app.worker.eval.eval_runner as mod

    original = mod.MultiRecallWorker
    fake_worker = type("W", (), {"recall": staticmethod(fake_recall)})()
    mod.MultiRecallWorker = lambda: fake_worker
    try:
        anchors = {
            "a1": {"doc": "R", "fingerprint": "qdrant数据来源主要是kbitemchunk"},
            "bad": {"doc": "X", "fingerprint": "不该出现的锚点"},
        }
        documents = {"R": {"item_id": "item-R"}, "X": {"item_id": "item-X"}}
        case = {
            "case_id": 1,
            "case_key": "simple-001",
            "question": "语义向量召回用哪个向量数据库",
            "anchor_json": {
                "cat": "simple",
                "expected": ["a1"],
                "forbidden": ["bad"],
                "scope": ["R"],
            },
        }
        await instance._run_anchor(
            task_code="EVAL-ANCHOR-1",
            cases=[case],
            kb_id=1,
            eval_config={
                "eval_mode": "anchor",
                "top_k": 10,
                "gold_config": {"anchors": anchors, "documents": documents, "matching": {}},
            },
        )
    finally:
        mod.MultiRecallWorker = original

    body = instance._client.post.call_args.kwargs["json"]
    summary = json.loads(body["metricSummary"])
    assert body["taskStatus"] == "completed"
    assert summary["overall"]["hit@10"] == 1.0
    assert summary["overall"]["mrr"] == 1.0
    assert body["caseResults"][0]["caseId"] == 1
    metrics = json.loads(body["caseResults"][0]["answerMetricsJson"])
    assert metrics["evalMode"] == "anchor"
    assert metrics["hit"] is True
