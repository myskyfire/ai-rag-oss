"""答案质量判官单测：faithfulness/relevancy 判定 + 聚合。"""
from __future__ import annotations

import json
from types import SimpleNamespace

import pytest

from app.worker.eval.answer_judge import (
    _extract_json,
    _as_bool,
    build_judge_config,
    judge_answer_relevancy,
    judge_faithfulness,
)
from app.worker.eval.metrics import aggregate_answer_metrics


class FakeGenerate:
    """按 prompt 里的关键词返回预设的判官输出，模拟 LLM。"""

    def __init__(self, outputs: list[str]) -> None:
        self.outputs = outputs
        self.calls: list[tuple[str, dict | None]] = []

    async def __call__(self, prompt: str, config: dict | None) -> dict:
        self.calls.append((prompt, config))
        return {"answer": self.outputs.pop(0) if self.outputs else ""}


def test_extract_json_handles_fence_and_prose() -> None:
    assert _extract_json('{"a": 1}') == {"a": 1}
    assert _extract_json('```json\n{"a": 2}\n```') == {"a": 2}
    assert _extract_json('理由如下：\n{"a": 3}\n以上。') == {"a": 3}
    assert _extract_json("no json here") is None


def test_as_bool_supports_zh_and_numeric() -> None:
    assert _as_bool(True) and _as_bool(1) and _as_bool("yes") and _as_bool("是")
    assert not _as_bool(False) and not _as_bool(0) and not _as_bool("否") and not _as_bool("maybe")


@pytest.mark.anyio
async def test_faithfulness_counts_supported_claims() -> None:
    # 3 个 claim，2 个被支撑 → faithfulness = 2/3，幻觉率 = 1/3
    judge_out = json.dumps({
        "claims": [
            {"claim": "事实A", "supported": True, "reason": "context[1]"},
            {"claim": "事实B", "supported": False, "reason": "无依据"},
            {"claim": "事实C", "supported": "是", "reason": "context[2]"},
        ]
    }, ensure_ascii=False)
    gen = FakeGenerate([judge_out])
    result = await judge_faithfulness(
        "问题", "答案含A、B、C", ["上下文A和C"], gen, None
    )
    assert result["found"] is True
    assert result["faithfulness"] == pytest.approx(2 / 3, abs=1e-5)
    assert result["hallucination_rate"] == pytest.approx(1 / 3, abs=1e-5)
    assert len(result["claims"]) == 3


@pytest.mark.anyio
async def test_faithfulness_fail_soft_on_bad_output() -> None:
    gen = FakeGenerate(["不是 JSON"])
    result = await judge_faithfulness("q", "a", ["ctx"], gen, None)
    assert result["found"] is False
    assert result["faithfulness"] == 0.0


@pytest.mark.anyio
async def test_faithfulness_empty_answer_skips_judge() -> None:
    gen = FakeGenerate(["{}"])
    result = await judge_faithfulness("q", "", ["ctx"], gen, None)
    assert result["found"] is False
    assert gen.calls == []


@pytest.mark.anyio
async def test_answer_relevancy_normalizes_score() -> None:
    gen = FakeGenerate([json.dumps({"score": 2, "reason": "完全切题"})])
    result = await judge_answer_relevancy("q", "a", gen, None)
    assert result["found"] is True
    assert result["answer_relevancy"] == 1.0

    gen2 = FakeGenerate([json.dumps({"score": 1, "reason": "部分切题"})])
    result2 = await judge_answer_relevancy("q", "a", gen2, None)
    assert result2["answer_relevancy"] == 0.5


@pytest.mark.anyio
async def test_judge_uses_temperature_zero_config() -> None:
    gen = FakeGenerate([json.dumps({"score": 2, "reason": "ok"})])
    cfg = {"llm_model": "judge-model", "llm_ext_config": {"temperature": 0, "top_p": 1}}
    await judge_answer_relevancy("q", "a", gen, cfg)
    assert gen.calls[0][1] == cfg


def test_build_judge_config_detects_self_bias() -> None:
    # 未配独立判官 → 回退生成模型并标注自评偏差
    cfg, self_bias = build_judge_config({"llm_model": "glm"}, "glm")
    assert self_bias is True
    assert cfg["llm_model"] == "glm"

    # 配了不同判官（Java 下发 judge_model_params，不再读取 eval_judge_* 配置）→ 无自评偏差，且带独立 URL/key
    override = {
        "llm_model": "judge-x",
        "llm_api_url": "http://judge/v1",
        "llm_api_key": "k",
        "llm_max_tokens": 512,
    }
    cfg2, self_bias2 = build_judge_config(None, "glm", override)
    assert self_bias2 is False
    assert cfg2["llm_model"] == "judge-x"
    assert cfg2["llm_api_url"] == "http://judge/v1"
    assert cfg2["llm_api_key"] == "k"
    assert cfg2["llm_max_tokens"] == 512
    assert cfg2["llm_ext_config"]["temperature"] == 0


def test_build_judge_config_prefers_java_override() -> None:
    """判官只认 Java 随 eval_config 下发的 judge_model_params，不再有 .env 兜底。"""
    # 进程内即使还有旧式 eval_judge_* 字段也不再读取；未下发一律回退生成模型并标注自评偏差
    legacy_model = SimpleNamespace(
        eval_judge_model="env-judge",
        eval_judge_api_url="http://env/v1",
        eval_judge_api_key="env-key",
        eval_judge_max_tokens=512,
    )
    cfg_fallback, self_bias_fallback = build_judge_config(legacy_model, "gen-model", {})
    assert self_bias_fallback is True
    assert cfg_fallback["llm_model"] == "gen-model"
    assert "llm_api_url" not in cfg_fallback

    override = {
        "llm_model": "kb-judge",
        "llm_api_url": "http://kb/v1",
        "llm_api_key": "kb-key",
        "llm_max_tokens": 1024,
    }
    cfg, self_bias = build_judge_config(None, "gen-model", override)
    assert self_bias is False
    assert cfg["llm_model"] == "kb-judge"
    assert cfg["llm_api_url"] == "http://kb/v1"
    assert cfg["llm_api_key"] == "kb-key"
    assert cfg["llm_max_tokens"] == 1024
    assert cfg["llm_ext_config"]["temperature"] == 0

    # override 只给了 model，URL/key 缺失 → 只换 model，不覆盖 endpoint
    cfg3, _ = build_judge_config(None, "gen-model", {"llm_model": "only-model"})
    assert cfg3["llm_model"] == "only-model"
    assert "llm_api_url" not in cfg3
    assert "llm_api_key" not in cfg3


def test_aggregate_answer_metrics_skips_failed_and_unfound() -> None:
    results = [
        {
            "faithfulness": 1.0, "hallucination_rate": 0.0, "answer_relevancy": 1.0,
            "answer_metrics_json": json.dumps({"judge_found": True}),
        },
        {
            "faithfulness": 0.5, "hallucination_rate": 0.5, "answer_relevancy": 0.5,
            "answer_metrics_json": json.dumps({"judge_found": True}),
        },
        # 判官失败 → 不计入
        {
            "faithfulness": 0.0, "hallucination_rate": 1.0, "answer_relevancy": 0.0,
            "answer_metrics_json": json.dumps({"judge_found": False}),
        },
        # error 用例 → 不计入
        {"error": True, "faithfulness": 0.0},
    ]
    agg = aggregate_answer_metrics(results)
    assert agg["judged_cases"] == 2
    assert agg["faithfulness"] == pytest.approx(0.75)
    assert agg["hallucination_rate"] == pytest.approx(0.25)
    assert agg["answer_relevancy"] == pytest.approx(0.75)
