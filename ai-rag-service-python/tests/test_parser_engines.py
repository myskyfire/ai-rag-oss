"""外部解析引擎（外挂）与 PDF 版面增强测试。"""

from __future__ import annotations

import json

import pytest

from app.worker.ingest import pdf_layout
from app.worker.ingest.parser_engines import (
    EngineUnavailableError,
    HttpEngineParser,
    adapt_engine_payload,
    load_engine_specs,
)
from app.worker.ingest.parser_registry import BaseParser, ParserRegistry


class _FakeBuiltin(BaseParser):
    def __init__(self) -> None:
        self.calls = 0

    async def parse(self, raw_text: str) -> dict:
        return {"title": "builtin", "raw_text": raw_text, "parse_engine": "builtin"}

    async def parse_bytes(self, raw_bytes: bytes, filename: str = "") -> dict:
        self.calls += 1
        return {"title": "builtin", "raw_text": "内置解析结果", "parse_engine": "builtin"}


def test_load_engine_specs_empty(monkeypatch) -> None:
    monkeypatch.delenv("RAG_PARSER_ENGINES", raising=False)
    assert load_engine_specs() == {}


def test_load_engine_specs_bad_json(monkeypatch) -> None:
    monkeypatch.setenv("RAG_PARSER_ENGINES", "not-json")
    assert load_engine_specs() == {}


def test_load_engine_specs_modes_expand(monkeypatch) -> None:
    cfg = {
        "pdf": {
            "url": "http://deep:9000/parse",
            "api_key": "k",
            "timeout": 30,
            "label": "深度解析",
            "modes": ["docx", "pptx"],
        }
    }
    monkeypatch.setenv("RAG_PARSER_ENGINES", json.dumps(cfg))
    specs = load_engine_specs()
    assert set(specs) == {"pdf", "docx", "pptx"}
    assert specs["docx"].url == "http://deep:9000/parse"
    assert specs["docx"].label == "深度解析"
    assert specs["pdf"].timeout == 30
    assert specs["pdf"].api_key == "k"


def test_load_engine_specs_skips_missing_url(monkeypatch) -> None:
    monkeypatch.setenv("RAG_PARSER_ENGINES", json.dumps({"pdf": {"label": "x"}}))
    assert load_engine_specs() == {}


def test_adapt_payload_compat_fields() -> None:
    result = adapt_engine_payload(
        {"markdown": "# 标题\n\n正文", "tables": [{"a": 1}]}, "demo.pdf", "MinerU"
    )
    assert result["raw_text"] == "# 标题\n\n正文"
    assert result["parse_engine"] == "MinerU"
    assert result["tables"] == [{"a": 1}]
    assert len(result["sections"]) == 2


def test_adapt_payload_nested_data() -> None:
    result = adapt_engine_payload({"data": {"content": "嵌套正文"}}, "x.pdf", "E")
    assert result["raw_text"] == "嵌套正文"


def test_adapt_payload_empty_raises() -> None:
    with pytest.raises(EngineUnavailableError):
        adapt_engine_payload({}, "x.pdf", "E")


@pytest.mark.anyio
async def test_http_engine_success(monkeypatch) -> None:
    """外挂成功时返回引擎结果，不调用内置。"""
    from app.worker.ingest import parser_engines as pe

    class _Resp:
        status_code = 200

        def json(self):
            return {"markdown": "外挂解析正文"}

    class _Client:
        def __init__(self, **kwargs):
            pass

        async def __aenter__(self):
            return self

        async def __aexit__(self, *args):
            return False

        async def post(self, *args, **kwargs):
            return _Resp()

    monkeypatch.setattr("httpx.AsyncClient", _Client, raising=False)
    spec = pe.EngineSpec(url="http://deep/parse", label="深度引擎")
    builtin = _FakeBuiltin()
    parser = HttpEngineParser(spec, builtin, "pdf")
    result = await parser.parse_bytes(b"%PDF", "a.pdf")
    assert result["raw_text"] == "外挂解析正文"
    assert result["parse_engine"] == "深度引擎"
    assert builtin.calls == 0


@pytest.mark.anyio
async def test_http_engine_fallback_on_failure(monkeypatch) -> None:
    """外挂失败时回退内置，且带回落原因。"""
    class _Client:
        def __init__(self, **kwargs):
            pass

        async def __aenter__(self):
            return self

        async def __aexit__(self, *args):
            return False

        async def post(self, *args, **kwargs):
            raise RuntimeError("connection refused")

    monkeypatch.setattr("httpx.AsyncClient", _Client, raising=False)
    from app.worker.ingest import parser_engines as pe

    spec = pe.EngineSpec(url="http://deep/parse", label="深度引擎")
    builtin = _FakeBuiltin()
    parser = HttpEngineParser(spec, builtin, "pdf")
    result = await parser.parse_bytes(b"%PDF", "a.pdf")
    assert result["raw_text"] == "内置解析结果"
    assert result["parse_engine"] == "builtin"
    assert "engine_fallback_reason" in result
    assert builtin.calls == 1


def test_registry_applies_engine_and_diagnostics(monkeypatch) -> None:
    """配置引擎后，对应 mode 被包装，诊断可见，其余 mode 不变。"""
    cfg = {"pdf": {"url": "http://deep/parse", "label": "深度引擎"}}
    monkeypatch.setenv("RAG_PARSER_ENGINES", json.dumps(cfg))
    registry = ParserRegistry()
    assert isinstance(registry.get_parser("pdf"), HttpEngineParser)
    status = registry.engine_status()
    assert status["pdf"]["source"] == "engine"
    assert status["pdf"]["engine"] == "深度引擎"
    assert status["docx"]["source"] == "builtin"


def test_registry_no_engine_unchanged(monkeypatch) -> None:
    monkeypatch.delenv("RAG_PARSER_ENGINES", raising=False)
    registry = ParserRegistry()
    assert registry.engine_status()["pdf"]["source"] == "builtin"


# ---------- PDF 版面增强 ----------

def test_pdf_layout_disabled_when_flag_off(monkeypatch) -> None:
    monkeypatch.setattr(pdf_layout, "ENABLE_PDF_LAYOUT", False)
    text, applied = pdf_layout.extract_page_text_from_bytes(b"%PDF", 0, fallback_text="原文本")
    assert text == "原文本"
    assert applied is False


def test_private_use_glyph_text_detection() -> None:
    # 超过一半可见字符落在 private-use 区 → 判为无 Unicode map 的乱码页
    assert pdf_layout.is_unmapped_glyph_text("\ue000\ue001\ue002\ue003中文") is True
    # 正常中文/英文文本不误判；空白字符不参与计数
    assert pdf_layout.is_unmapped_glyph_text("第一章 系统概述 normal text") is False
    assert pdf_layout.is_unmapped_glyph_text("   \n\t ") is False
    assert pdf_layout.is_unmapped_glyph_text(None) is False
    # 刚好等于阈值不丢弃（严格大于）
    assert pdf_layout.is_unmapped_glyph_text("\ue000\ue001\ue002正常中文") is False


def test_pdf_parser_drops_unmapped_glyph_page(monkeypatch) -> None:
    from app.worker.ingest.parser_registry import PdfParser

    monkeypatch.setattr(pdf_layout, "DROP_UNMAPPED_GLYPH_TEXT", True)
    dropped = PdfParser._drop_unmapped_glyph_text(
        "\ue000\ue001\ue002\ue003中文", 1, "garbled.pdf",
    )
    assert dropped == ""
    # 开关关闭时保留原文本（排障/回归用）
    monkeypatch.setattr(pdf_layout, "DROP_UNMAPPED_GLYPH_TEXT", False)
    kept = PdfParser._drop_unmapped_glyph_text(
        "\ue000\ue001\ue002\ue003中文", 1, "garbled.pdf",
    )
    assert kept == "\ue000\ue001\ue002\ue003中文"


def test_join_line_glyphs_spaces_and_numbers() -> None:
    chars = [
        {"x0": 0, "x1": 5, "ch": "A"},
        {"x0": 20, "x1": 25, "ch": "B"},
        {"x0": 30, "x1": 35, "ch": "1"},
        {"x0": 35.5, "x1": 40.5, "ch": "2"},  # kerning 间隙不插空格
        {"x0": 41, "x1": 46, "ch": "4"},
    ]
    text = pdf_layout._join_line_glyphs(chars)
    assert text == "A B 124"


def test_segments_promote_heading() -> None:
    lines = [
        {"h": 20.0, "text": "第一章 系统总体概述与设计目标"},
        {"h": 10.0, "text": "这是一段普通正文内容，字号正常。"},
        {"h": 10.0, "text": "另一段普通正文内容，字号正常。"},
    ]
    result = pdf_layout._segments_to_markdown(lines)
    assert result.startswith("# 第一章 系统总体概述与设计目标")


def test_split_columns_detects_gutter() -> None:
    # 左列两块 + 右列两块，中间有大空隙
    chars = [
        {"x0": 10, "x1": 20, "y0": 10, "y1": 15, "ch": "L"},
        {"x0": 10, "x1": 20, "y0": 30, "y1": 35, "ch": "L"},
        {"x0": 100, "x1": 110, "y0": 10, "y1": 15, "ch": "R"},
        {"x0": 100, "x1": 110, "y0": 30, "y1": 35, "ch": "R"},
    ]
    cols = pdf_layout._split_columns(chars, scale=5.0, width=120.0)
    assert len(cols) == 2
