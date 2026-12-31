"""可配置的外部解析引擎（外挂）与失败回退。

设计目标（对齐 WeKnora 的 parser_engine 机制，但保持本项目的轻量路线）：

- 按 parse_mode（文件类型）配置引擎：内置 / 外部 HTTP 服务。
- 外部服务统一走 HTTP 契约，既能接 MinerU，也能接 WeKnora 兼容的
  docreader、或任何自建深度解析服务；不引入 gRPC / proto 等重依赖。
- 外部引擎失败（网络、超时、非 200、返回体无正文）一律回退到该 mode 的
  内置解析器，不阻断入库；失败原因记入日志和诊断结构。
- 默认不配置 → ParserRegistry 行为与加本模块之前完全一致。

配置（环境变量，JSON）：

    RAG_PARSER_ENGINES={
      "pdf":  {"url": "http://mineru:8000/api/v1/parse", "api_key": "xxx",
               "timeout": 120, "label": "MinerU 版式解析"},
      "docx": {"url": "http://docreader:9000/parse", "label": "深度解析"}
    }

字段说明：
  url      必填，完整 endpoint（含路径）；为空则该项被忽略。
  api_key  可选，作为 Authorization: Bearer <api_key> 发送。
  timeout  可选，秒，默认 120。
  label    可选，诊断展示名，默认等于引擎 URL 的 host。
  modes    可选，该服务支持的文件类型列表；不填则只按配置键生效。

响应契约（与现有 MineruClient._adapt 一致）：
  JSON 对象的正文取 markdown / content / text / raw_text 之一，
  也兼容 data 嵌套；tables / images / page_ranges 原样透传。
"""

from __future__ import annotations

import json
import logging
import os
from dataclasses import dataclass, field
from urllib.parse import urlparse

from app.worker.ingest.parser_registry import BaseParser

logger = logging.getLogger(__name__)

ENV_ENGINES = "RAG_PARSER_ENGINES"


class EngineUnavailableError(RuntimeError):
    """外部引擎不可用——调用方据此回退内置解析器。"""


@dataclass
class EngineSpec:
    """单个外部引擎的配置。"""

    url: str
    api_key: str | None = None
    timeout: float = 120.0
    label: str = ""
    modes: tuple[str, ...] = field(default_factory=tuple)

    @property
    def enabled(self) -> bool:
        return bool(self.url.strip())

    @property
    def display_name(self) -> str:
        if self.label:
            return self.label
        try:
            return urlparse(self.url).netloc or self.url
        except Exception:  # noqa: BLE001
            return self.url


def load_engine_specs(raw_json: str | None = None) -> dict[str, EngineSpec]:
    """解析 RAG_PARSER_ENGINES。

    返回 ``parse_mode → EngineSpec``。任何配置错误都只记日志并跳过该项，
    绝不让一条坏配置阻断整个解析服务启动。
    """
    text = raw_json if raw_json is not None else os.getenv(ENV_ENGINES, "")
    if not text or not text.strip():
        return {}
    try:
        data = json.loads(text)
    except (ValueError, TypeError) as exc:
        logger.warning("【解析引擎】%s 不是合法 JSON，已忽略 | err=%s", ENV_ENGINES, exc)
        return {}
    if not isinstance(data, dict):
        logger.warning("【解析引擎】%s 顶层必须是 JSON 对象，已忽略", ENV_ENGINES)
        return {}

    specs: dict[str, EngineSpec] = {}
    for mode, raw in data.items():
        if not isinstance(mode, str) or not isinstance(raw, dict):
            logger.warning("【解析引擎】跳过非法配置项 | mode=%s", mode)
            continue
        url = str(raw.get("url") or "").strip()
        if not url:
            logger.warning("【解析引擎】跳过未配置 url 的项 | mode=%s", mode)
            continue
        try:
            timeout = float(raw.get("timeout") or 120.0)
        except (ValueError, TypeError):
            timeout = 120.0
        modes_raw = raw.get("modes") or ()
        modes = tuple(m.lower() for m in modes_raw) if isinstance(modes_raw, list) else ()
        spec = EngineSpec(
            url=url,
            api_key=raw.get("api_key") or None,
            timeout=timeout,
            label=str(raw.get("label") or ""),
            modes=modes,
        )
        specs[mode.lower()] = spec
        # modes 是“该服务支持哪些类型”的声明：为其中每个类型登记同一引擎，
        # 便于一个服务覆盖 pdf/docx 等多种格式，无需重复写多份配置。
        for extra in spec.modes:
            specs.setdefault(extra, spec)
    if specs:
        logger.info("【解析引擎】已加载外部引擎 | modes=%s", sorted(specs))
    return specs


def adapt_engine_payload(payload: object, filename: str, engine_name: str) -> dict:
    """把外部引擎返回的 JSON 适配成平台统一解析结构。

    与 MineruClient._adapt 保持同一套字段优先级，确保 MinerU 和自建服务
    可以互换而无需改下游。
    """
    if not isinstance(payload, dict):
        raise EngineUnavailableError("外部引擎返回体非 JSON 对象")

    raw_text = ""
    for key in ("markdown", "content", "text", "raw_text"):
        value = payload.get(key)
        if isinstance(value, str) and value.strip():
            raw_text = value
            break
    if not raw_text:
        data = payload.get("data")
        if isinstance(data, dict):
            for key in ("markdown", "content", "text"):
                value = data.get(key)
                if isinstance(value, str) and value.strip():
                    raw_text = value
                    break
    if not raw_text:
        raise EngineUnavailableError("外部引擎返回体缺少可用正文字段")

    title = payload.get("title") or (filename.rsplit(".", 1)[0] if filename else engine_name)
    sections = []
    for idx, block in enumerate(raw_text.split("\n\n")):
        block = block.strip()
        if block:
            sections.append({"level": 1, "title": f"Section {idx + 1}", "content": block})

    result = {
        "title": title,
        "raw_text": raw_text,
        "sections": sections,
        "tables": payload.get("tables") if isinstance(payload.get("tables"), list) else [],
        "images": payload.get("images") if isinstance(payload.get("images"), list) else [],
        "page_ranges": payload.get("page_ranges") if isinstance(payload.get("page_ranges"), list) else [],
        "parse_engine": engine_name,
    }
    return result


class HttpEngineParser(BaseParser):
    """外部 HTTP 解析引擎：调用成功后适配结果，失败回退内置解析器。

    把它注册为某个 parse_mode 的解析器后，生产链路无需任何改动：
    ParserService 调用的仍是同一个 get_parser(mode).parse_bytes()。
    """

    def __init__(self, spec: EngineSpec, fallback: BaseParser, parse_mode: str) -> None:
        self._spec = spec
        self._fallback = fallback
        self._mode = parse_mode
        self._name = spec.display_name

    @property
    def spec(self) -> EngineSpec:
        return self._spec

    @property
    def fallback(self) -> BaseParser:
        return self._fallback

    def apply_multimodal_overrides(self, multimodal_config: dict | None) -> None:
        """转发给内置解析器，保证外挂降级后的 OCR 仍能用任务级配置。"""
        fn = getattr(self._fallback, "apply_multimodal_overrides", None)
        if callable(fn):
            fn(multimodal_config)

    def apply_asr_overrides(self, asr_config: dict | None) -> None:
        """转发给内置解析器，保证外挂降级后的音频解析仍能用任务级 ASR 配置。"""
        fn = getattr(self._fallback, "apply_asr_overrides", None)
        if callable(fn):
            fn(asr_config)

    async def _call_engine(self, raw_bytes: bytes, filename: str) -> dict:
        try:
            import httpx
        except ImportError as exc:  # pragma: no cover - httpx 是既有依赖
            raise EngineUnavailableError("httpx 未安装") from exc

        headers: dict[str, str] = {}
        if self._spec.api_key:
            headers["Authorization"] = f"Bearer {self._spec.api_key}"
        try:
            async with httpx.AsyncClient(timeout=self._spec.timeout) as client:
                resp = await client.post(
                    self._spec.url,
                    files={"file": (filename or "document", raw_bytes, "application/octet-stream")},
                    data={"file_name": filename, "parse_mode": self._mode},
                    headers=headers,
                )
            if resp.status_code != 200:
                raise EngineUnavailableError(f"外部引擎返回 HTTP {resp.status_code}")
            payload = resp.json()
        except EngineUnavailableError:
            raise
        except Exception as exc:  # noqa: BLE001 - 外部服务异常统一降级
            raise EngineUnavailableError(
                f"外部引擎调用失败: {type(exc).__name__}: {exc}"
            ) from exc
        return adapt_engine_payload(payload, filename, self._name)

    async def parse(self, raw_text: str) -> dict:
        # 文本模式不走外挂（外挂契约面向二进制文件），直接交给内置。
        return await self._fallback.parse(raw_text)

    async def parse_bytes(self, raw_bytes: bytes, filename: str = "") -> dict:
        try:
            result = await self._call_engine(raw_bytes, filename)
            logger.info(
                "【解析引擎】外挂解析成功 | mode=%s | engine=%s | 正文=%d",
                self._mode, self._name, len(result.get("raw_text", "")),
            )
            return result
        except EngineUnavailableError as exc:
            logger.warning(
                "【解析引擎】外挂失败，回退内置 | mode=%s | engine=%s | 原因=%s",
                self._mode, self._name, exc,
            )
            result = await self._fallback.parse_bytes(raw_bytes, filename)
            result.setdefault("parse_engine", "builtin")
            result["engine_fallback_reason"] = str(exc)
            return result
