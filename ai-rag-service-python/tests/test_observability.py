"""LLM/Agent 可观测埋点单测：默认 no-op、traceId 规范化、OTLP 导出协议。"""

from __future__ import annotations

import json
import uuid
from urllib.request import Request

import pytest

from app.core.trace_context import set_trace_id
from app.infra.observability import Observability, GenAiSpan, otel_trace_id


def test_otel_trace_id_uuid_matches_java_algorithm() -> None:
    """标准 UUID 去横线 = 32 hex，与 Java ObservabilityIds.traceId 一致。"""
    value = "2132483346868097027-afe ad5ff"  # 非 UUID，走 hash 分支
    assert len(otel_trace_id(value)) == 32
    u = str(uuid.uuid4())
    assert otel_trace_id(u) == u.replace("-", "")


def test_otel_trace_id_is_deterministic_for_non_uuid() -> None:
    """非 UUID traceId 必须确定性映射，保证 Java/Python 落在同一 trace。"""
    raw = "my-custom-trace-id"
    assert otel_trace_id(raw) == otel_trace_id(raw)
    assert otel_trace_id(raw) != otel_trace_id("other-trace-id")


def test_disabled_observability_is_noop(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("RAG_OBSERVABILITY_ENABLED", "false")
    obs = Observability()
    span = obs.start("gen_ai.chat", "CLIENT", "t-1")
    span.attr("gen_ai.request.model", "m").attr("gen_ai.usage.input_tokens", 10)
    obs.finish(span)
    assert span.enabled is False
    assert obs.exported == 0


def test_enabled_exports_otlp_json(monkeypatch: pytest.MonkeyPatch) -> None:
    """开启后投递到 OTLP endpoint，payload 含 gen_ai.* 属性、traceId 32 hex。"""
    monkeypatch.setenv("RAG_OBSERVABILITY_ENABLED", "true")
    monkeypatch.setenv("RAG_OBSERVABILITY_OTLP_ENDPOINT", "http://langfuse.local/api/public/otel/v1/traces")
    monkeypatch.setenv("RAG_OBSERVABILITY_AUTH_HEADER", "Bearer sk-lf-test")
    monkeypatch.setenv("RAG_OBSERVABILITY_PROJECT_ID", "proj-1")

    captured: dict = {}

    class FakeResponse:
        def read(self) -> bytes:
            return b""

        def __enter__(self) -> "FakeResponse":
            return self

        def __exit__(self, *args) -> None:
            return None

    def fake_urlopen(req: Request, timeout: int) -> FakeResponse:
        captured["url"] = req.full_url
        captured["headers"] = dict(req.header_items())
        captured["body"] = json.loads(req.data.decode("utf-8"))
        return FakeResponse()

    monkeypatch.setattr("urllib.request.urlopen", fake_urlopen)
    set_trace_id("abc-123")

    obs = Observability()
    assert obs.enabled is True
    span = obs.start("gen_ai.chat", "CLIENT")
    span.attr("gen_ai.request.model", "gpt-test").attr("gen_ai.usage.input_tokens", 12)
    obs.finish(span)

    assert captured["url"].endswith("/api/public/otel/v1/traces")
    assert captured["headers"]["Authorization"] == "Bearer sk-lf-test"
    assert captured["headers"]["Langfuse-project-id"] == "proj-1"
    rs = captured["body"]["resourceSpans"][0]
    assert rs["resource"]["attributes"][0]["value"]["stringValue"] == "ai-rag-python"
    otel_span = rs["scopeSpans"][0]["spans"][0]
    assert otel_span["name"] == "gen_ai.chat"
    assert len(otel_span["traceId"]) == 32
    attrs = {a["key"]: a["value"] for a in otel_span["attributes"]}
    assert attrs["gen_ai.request.model"]["stringValue"] == "gpt-test"
    assert attrs["gen_ai.usage.input_tokens"]["intValue"] == "12"


def test_failed_export_does_not_raise(monkeypatch: pytest.MonkeyPatch) -> None:
    """导出失败只计数、不抛异常，不能阻断文档处理/问答主流程。"""
    monkeypatch.setenv("RAG_OBSERVABILITY_ENABLED", "true")
    monkeypatch.setenv("RAG_OBSERVABILITY_OTLP_ENDPOINT", "http://unreachable.local/otel")

    def fake_urlopen(req: Request, timeout: int):
        raise OSError("network down")

    monkeypatch.setattr("urllib.request.urlopen", fake_urlopen)
    obs = Observability()
    span = obs.start("gen_ai.embeddings", "CLIENT")
    obs.finish(span)
    assert obs.failed == 1


def test_sampling_rate_zero_drops_export(monkeypatch: pytest.MonkeyPatch) -> None:
    """G5：采样率 0 时 span 仍创建完成，但不导出，业务链路不受影响。"""
    monkeypatch.setenv("RAG_OBSERVABILITY_ENABLED", "true")
    monkeypatch.setenv("RAG_OBSERVABILITY_SAMPLE_RATE", "0")
    monkeypatch.setenv("RAG_OBSERVABILITY_OTLP_ENDPOINT", "http://unused/otel")
    observed = []

    def fake_urlopen(req: Request, timeout: int):
        observed.append(req)
        raise OSError("should not be called")

    monkeypatch.setattr("urllib.request.urlopen", fake_urlopen)
    obs = Observability()
    span = obs.start("gen_ai.chat", "CLIENT", "t-sample-0")
    assert span.enabled is True
    assert span.sampled is False
    obs.finish(span)
    assert obs.exported == 0
    assert observed == []


def test_sampling_rate_one_exports(monkeypatch: pytest.MonkeyPatch) -> None:
    """G5：采样率 1（默认）时 span 正常导出，行为与采样前一致。"""
    monkeypatch.setenv("RAG_OBSERVABILITY_ENABLED", "true")
    monkeypatch.setenv("RAG_OBSERVABILITY_SAMPLE_RATE", "1.0")
    monkeypatch.setenv("RAG_OBSERVABILITY_OTLP_ENDPOINT", "http://collector.local/otel")

    class FakeResp:
        def read(self):
            return b""

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

    monkeypatch.setattr("urllib.request.urlopen", lambda *a, **k: FakeResp())
    obs = Observability()
    span = obs.start("gen_ai.chat", "CLIENT", "t-sample-1")
    assert span.sampled is True
    obs.finish(span)
    assert obs.exported == 1
