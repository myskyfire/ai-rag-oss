"""LLM / Agent 链路可观测埋点（默认 no-op）。

与 Java 侧 AgentObservability 对齐：
- 现在把埋点铺进 Python Worker 的 LLM / embedding 调用，将来接 Langfuse 只需
  打开开关 + 填 OTLP endpoint，业务代码零改动。
- 走 OTel 标准 gen_ai.* 语义约定，Langfuse 的 OTLP endpoint 会把带 gen_ai.*
  的 span 渲染成 generation。
- 默认 RAG_OBSERVABILITY_ENABLED=false：不序列化、不发网络请求、零副作用。
- 零第三方依赖：标准库 urllib.request 直接 POST OTLP/HTTP JSON。
- 内容脱敏：默认不上报 prompt/completion 正文，只传模型/token/耗时/错误码。

trace context 复用项目既有的 contextvar trace_id（app.core.trace_context）：
Java 调 Python 时用 payload.trace_id 传入，TraceIdMiddleware 写进 contextvar，
两端用同一算法算出同一个 OTel traceId，天然落在同一条 trace 上。
"""

from __future__ import annotations

import hashlib
import json
import logging
import os
import re
import time
import uuid
from contextlib import contextmanager
from dataclasses import dataclass, field
from typing import Any, Iterator

from app.core.trace_context import get_trace_id

logger = logging.getLogger(__name__)

_HEX32 = re.compile(r"^[0-9a-f]{32}$")
_ZERO_TRACE_ID = "0" * 32


def otel_trace_id(raw: str | None) -> str:
    """把项目 trace_id 规范成 32-hex OTel traceId（与 Java 侧算法一致）。"""
    if not raw:
        return uuid.uuid4().hex
    cleaned = raw.strip().lower().replace("-", "")
    if _HEX32.match(cleaned) and cleaned != _ZERO_TRACE_ID:
        return cleaned
    return hashlib.sha256(raw.strip().encode("utf-8")).hexdigest()[:32]


def _span_id() -> str:
    return hashlib.sha256(uuid.uuid4().hex.encode("utf-8")).hexdigest()[:16]


def _attr(key: str, value: Any) -> dict[str, Any]:
    """把 Python 值转成 OTLP attribute（int/bool/string）。"""
    if isinstance(value, bool):
        return {"key": key, "value": {"boolValue": value}}
    if isinstance(value, (int, float)):
        return {"key": key, "value": {"intValue": str(int(value))}}
    return {"key": key, "value": {"stringValue": str(value)}}


@dataclass
class GenAiSpan:
    """内存态 span；enabled=False 时所有操作 no-op。"""

    name: str
    enabled: bool = True
    kind: str = "INTERNAL"
    trace_id: str = ""
    span_id: str = ""
    parent_span_id: str | None = None
    start_ns: int = field(default_factory=time.time_ns)
    attributes: dict[str, Any] = field(default_factory=dict)
    status_code: str = "UNSET"
    status_message: str = ""
    end_ns: int = 0
    sampled: bool = True  # G5 采样决策：False 时完成链路但不导出

    def attr(self, key: str, value: Any) -> "GenAiSpan":
        if self.enabled and key is not None and value is not None:
            self.attributes[key] = value
        return self

    def finish_ok(self) -> None:
        if not self.enabled:
            return
        self.end_ns = time.time_ns()
        self.status_code = "OK"

    def finish_error(self, message: str | None) -> None:
        if not self.enabled:
            return
        self.end_ns = time.time_ns()
        self.status_code = "ERROR"
        self.status_message = (message or "error")[:512]


class Observability:
    """埋点门面，进程单例；默认全关，配置只从环境变量读（不进配置文件）。"""

    def __init__(self) -> None:
        self.enabled = os.getenv("RAG_OBSERVABILITY_ENABLED", "false").lower() in {"1", "true", "yes"}
        self.endpoint = os.getenv("RAG_OBSERVABILITY_OTLP_ENDPOINT", "").strip()
        self.auth_header = os.getenv("RAG_OBSERVABILITY_AUTH_HEADER", "").strip()
        self.project_id = os.getenv("RAG_OBSERVABILITY_PROJECT_ID", "").strip()
        self.service_name = os.getenv("RAG_OBSERVABILITY_SERVICE_NAME", "ai-rag-python").strip()
        self.capture_content = os.getenv("RAG_OBSERVABILITY_CAPTURE_CONTENT", "false").lower() in {"1", "true", "yes"}
        # G5 采样率 0..1：Python 侧无本地父子 Span 栈，按同一口径比例采样（默认 1.0 全采）
        try:
            self.sample_rate = float(os.getenv("RAG_OBSERVABILITY_SAMPLE_RATE", "1.0"))
        except ValueError:
            self.sample_rate = 1.0
        # 测试/诊断用计数器
        self.exported = 0
        self.failed = 0

    def start(self, name: str, kind: str = "INTERNAL", trace_id: str | None = None) -> GenAiSpan:
        """开始一个 span；开关关闭时返回 no-op span，调用方无需分支。"""
        if not self.enabled:
            return GenAiSpan(name=name, enabled=False)
        tid = otel_trace_id(trace_id or get_trace_id())
        # G5：未命中采样的 span 仍正常走完业务，只是导出时跳过
        sampled = self._decide_sampled()
        return GenAiSpan(name=name, kind=kind, trace_id=tid, span_id=_span_id(), sampled=sampled)

    def _decide_sampled(self) -> bool:
        if self.sample_rate >= 1.0:
            return True
        if self.sample_rate <= 0.0:
            return False
        import random
        return random.random() < self.sample_rate

    def finish(self, span: GenAiSpan) -> None:
        """结束并导出；失败只记日志，绝不影响主流程。"""
        if span is None or not span.enabled:
            return
        try:
            if span.end_ns == 0:
                span.finish_ok()
            if self.endpoint and span.sampled:
                self._export(span)
        except Exception as exc:  # noqa: BLE001 - best effort
            logger.debug("observability finish failed | span=%s | reason=%s", span.name, exc)

    def fail(self, span: GenAiSpan, error_code: str) -> None:
        if span is None or not span.enabled:
            return
        span.finish_error(error_code)
        self.finish(span)

    @contextmanager
    def span(self, name: str, kind: str = "INTERNAL", trace_id: str | None = None) -> Iterator[GenAiSpan]:
        """上下文管理器用法：with obs.span("gen_ai.chat") as s: ..."""
        s = self.start(name, kind, trace_id)
        try:
            yield s
        except Exception as exc:
            self.fail(s, type(exc).__name__)
            raise
        else:
            self.finish(s)

    def _export(self, span: GenAiSpan) -> None:
        import urllib.request  # 延迟导入，默认关闭时不产生任何开销

        scope_attrs = [_attr("service.name", self.service_name)]
        span_attrs = [_attr(k, v) for k, v in span.attributes.items()]
        span_payload: dict[str, Any] = {
            "traceId": span.trace_id,
            "spanId": span.span_id,
            "name": span.name,
            "kind": span.kind,
            "startTimeUnixNano": str(span.start_ns),
            "endTimeUnixNano": str(span.end_ns or time.time_ns()),
            "attributes": span_attrs,
        }
        if span.parent_span_id:
            span_payload["parentSpanId"] = span.parent_span_id
        if span.status_code == "ERROR":
            span_payload["status"] = {
                "code": "STATUS_CODE_ERROR",
                "message": span.status_message,
            }
        body = json.dumps({
            "resourceSpans": [{
                "resource": {"attributes": scope_attrs},
                "scopeSpans": [{
                    "scope": {"name": "ai-rag-observability", "version": "1.0"},
                    "spans": [span_payload],
                }],
            }],
        }).encode("utf-8")

        headers = {"Content-Type": "application/json"}
        if self.auth_header:
            headers["Authorization"] = self.auth_header
        if self.project_id:
            headers["langfuse-project-id"] = self.project_id
            headers["x-langfuse-ingestion-version"] = "4"
        req = urllib.request.Request(self.endpoint, data=body, headers=headers, method="POST")
        try:
            with urllib.request.urlopen(req, timeout=3) as resp:  # noqa: S310 - endpoint 来自环境变量
                resp.read()
            self.exported += 1
        except Exception as exc:  # noqa: BLE001
            self.failed += 1
            logger.debug("observability export failed | span=%s | reason=%s", span.name, exc)


_observability = Observability()


def get_observability() -> Observability:
    return _observability


@contextmanager
def observe(name: str, kind: str = "INTERNAL", trace_id: str | None = None) -> Iterator[GenAiSpan]:
    """模块级便捷入口：with observe("gen_ai.chat") as s: ..."""
    with get_observability().span(name, kind, trace_id) as span:
        yield span
