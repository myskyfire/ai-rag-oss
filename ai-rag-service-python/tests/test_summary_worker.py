from __future__ import annotations

import pytest

from app.worker.summary.summary_worker import SummaryWorker


def test_parse_json_tolerates_fenced_and_prose() -> None:
    worker = SummaryWorker.__new__(SummaryWorker)
    assert worker._parse_json('```json\n{"a": 1}\n```') == {"a": 1}
    assert worker._parse_json('结果是：{"shortSummary": "x"} 完毕') == {"shortSummary": "x"}
    assert worker._parse_json('not json at all') is None


def test_validate_and_clean_keeps_only_whitelist_and_requires_short_summary() -> None:
    worker = SummaryWorker.__new__(SummaryWorker)
    ok = {
        "shortSummary": "短摘要",
        "longSummary": "长摘要",
        "keyPoints": ["a", "b"],
        "keywords": ["k"],
        "documentType": "手册",
        "applicableScope": "内部",
        "freshnessRisk": "低",
        "suggestedTags": ["t"],
        "qualityCaveats": "",
        "evil": "should be dropped",
    }
    cleaned = worker._validate_and_clean(ok)
    assert cleaned is not None
    assert cleaned["shortSummary"] == "短摘要"
    assert "evil" not in cleaned

    # 缺少 shortSummary → 拒绝
    assert worker._validate_and_clean({"longSummary": "x"}) is None
    # keyPoints 含非字符串 → 拒绝
    assert worker._validate_and_clean({"shortSummary": "x", "keyPoints": [1]}) is None


@pytest.mark.anyio
async def test_summarize_empty_content_returns_failure() -> None:
    worker = SummaryWorker.__new__(SummaryWorker)
    worker._llm_worker = None  # 空内容不会走到 LLM
    result = await worker.summarize("   ")
    assert result["ok"] is False
    assert result["error_code"] == "EMPTY_CONTENT"


class _FakeLlmWorker:
    """记录实际收到的 prompt，用于验证正文确实传给 LLM。"""

    def __init__(self, answer: str) -> None:
        self.answer = answer
        self.received_prompt: str | None = None

    async def generate_raw(self, prompt: str, knowledge_base_config: dict | None = None) -> dict:
        self.received_prompt = prompt
        return {"answer": self.answer, "prompt": prompt}


@pytest.mark.anyio
async def test_summarize_sends_document_content_to_llm() -> None:
    """回归：修复前正文构造了却没传，模型只收到空 context。"""
    answer = '{"shortSummary": "测试摘要", "keyPoints": ["要点"]}'
    fake = _FakeLlmWorker(answer)
    worker = SummaryWorker.__new__(SummaryWorker)
    worker._llm_worker = fake

    result = await worker.summarize("这是一段用于摘要的文档正文内容")

    assert result["ok"] is True
    assert result["summary"]["shortSummary"] == "测试摘要"
    assert fake.received_prompt is not None
    assert "这是一段用于摘要的文档正文内容" in fake.received_prompt
