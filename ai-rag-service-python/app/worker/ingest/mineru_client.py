"""MinerU 外部解析引擎客户端（可插拔 + 可降级）。

设计依据：《RAG文档理解增强（ASR与可插拔解析引擎路由）实施方案》ADR——
外部引擎以独立 HTTP 服务提供，Python 侧只做客户端；失败按降级链回退内置解析，不阻断入库。
本模块补齐 V2.1 核查确认的唯一真缺口：PDF 公式解析（MinerU 版式/表格/公式强于内置 pdfplumber）。

启用条件：PipelineSettings.enable_mineru=True 且配置了 mineru_api_url。
默认关闭，未配置时 ParserRegistry 完全不加载本客户端。
"""

from __future__ import annotations

import logging
from typing import Any

logger = logging.getLogger(__name__)


class MineruUnavailableError(RuntimeError):
    """MinerU 服务不可用或返回异常——调用方应降级回内置解析。"""


class MineruClient:
    """MinerU HTTP 客户端：把外部引擎结果适配成平台统一的解析结果结构。"""

    def __init__(self, api_url: str | None, api_key: str | None = None, timeout: float = 120.0) -> None:
        self.api_url = (api_url or "").rstrip("/")
        self.api_key = api_key
        self.timeout = timeout

    @property
    def enabled(self) -> bool:
        return bool(self.api_url)

    async def parse_pdf(self, raw_bytes: bytes, filename: str = "") -> dict:
        """调用 MinerU 解析 PDF，返回与内置 PdfParser 兼容的结构。

        返回结构：{title, raw_text, sections, tables, images, page_ranges}
        其中公式以 LaTeX（$...$ / $$...$$）形式保留在 raw_text 中，可被 BM25/向量索引消费。

        Raises:
            MineruUnavailableError: 服务不可达、超时或返回格式异常，调用方据此降级。
        """
        if not self.enabled:
            raise MineruUnavailableError("MINERU_API_URL 未配置")

        try:
            import httpx

            headers: dict[str, str] = {}
            if self.api_key:
                headers["Authorization"] = f"Bearer {self.api_key}"

            # MinerU 常见部署：POST /api/v1/parse，multipart 上传文件，返回结构化 JSON。
            async with httpx.AsyncClient(timeout=self.timeout) as client:
                resp = await client.post(
                    f"{self.api_url}/api/v1/parse",
                    files={"file": (filename or "document.pdf", raw_bytes, "application/pdf")},
                    headers=headers,
                )
            if resp.status_code != 200:
                raise MineruUnavailableError(f"MinerU 返回 HTTP {resp.status_code}")
            payload = resp.json()
        except MineruUnavailableError:
            raise
        except Exception as exc:  # noqa: BLE001 - 外部服务异常统一降级
            raise MineruUnavailableError(f"MinerU 调用失败: {type(exc).__name__}: {exc}") from exc

        return self._adapt(payload, filename)

    def _adapt(self, payload: dict[str, Any], filename: str) -> dict:
        """把 MinerU 返回体适配成平台解析结构。兼容 markdown/content 两种文本字段名。"""
        if not isinstance(payload, dict):
            raise MineruUnavailableError("MinerU 返回体非 JSON 对象")

        # MinerU 常把正文放在 markdown / content / text 之一；公式已内嵌为 LaTeX。
        raw_text = ""
        for key in ("markdown", "content", "text", "raw_text"):
            value = payload.get(key)
            if isinstance(value, str) and value.strip():
                raw_text = value
                break
        if not raw_text:
            # 部分版本返回 data 嵌套
            data = payload.get("data")
            if isinstance(data, dict):
                for key in ("markdown", "content", "text"):
                    value = data.get(key)
                    if isinstance(value, str) and value.strip():
                        raw_text = value
                        break
        if not raw_text:
            raise MineruUnavailableError("MinerU 返回体缺少可用正文字段")

        title = payload.get("title") or (filename.rsplit(".", 1)[0] if filename else "MinerU PDF")
        tables = payload.get("tables") if isinstance(payload.get("tables"), list) else []
        images = payload.get("images") if isinstance(payload.get("images"), list) else []
        page_ranges = payload.get("page_ranges") if isinstance(payload.get("page_ranges"), list) else []

        # 简单分段：按空行切，保留顺序，供下游 sections 消费。
        sections = []
        for idx, block in enumerate(raw_text.split("\n\n")):
            block = block.strip()
            if block:
                sections.append({"level": 1, "title": f"Section {idx + 1}", "content": block})

        return {
            "title": title,
            "raw_text": raw_text,
            "sections": sections,
            "tables": tables,
            "images": images,
            "page_ranges": page_ranges,
            "parse_engine": "mineru",
        }
