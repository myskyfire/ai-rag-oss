from __future__ import annotations

from unittest.mock import AsyncMock, MagicMock

import pytest

from app.worker.ingest.parser_registry import (
    HtmlParser,
    ImageOcrParser,
    MarkdownParser,
    ParserRegistry,
    PptParser,
    TextParser,
)
from app.worker.ingest.parser_service import ParserService


@pytest.mark.anyio
async def test_text_and_markdown_parsers_normalize_input_and_pick_titles() -> None:
    text_result = await TextParser().parse("\n  第一行标题  \n正文\n")
    markdown_result = await MarkdownParser().parse("\n# 积分规则\n\n正文\n")

    assert text_result == {
        "title": "第一行标题",
        "raw_text": "第一行标题  \n正文",
        "sections": [{"level": 1, "title": "Main", "content": "第一行标题  \n正文"}],
    }
    assert markdown_result == {
        "title": "积分规则",
        "raw_text": "# 积分规则\n\n正文",
        "sections": [{"level": 1, "title": "积分规则", "content": "# 积分规则\n\n正文"}],
    }


@pytest.mark.anyio
async def test_html_parser_removes_non_content_nodes_and_honors_html_title() -> None:
    result = await HtmlParser().parse(
        "<html><head><title>积分平台</title><style>hidden</style></head>"
        "<body><header>导航</header><h1>兑换规则</h1><p>积分可兑换礼品。</p>"
        "<script>hidden()</script><footer>页脚</footer></body></html>"
    )

    assert result["title"] == "积分平台"
    assert "兑换规则" in result["raw_text"]
    assert "积分可兑换礼品。" in result["raw_text"]
    assert "导航" not in result["raw_text"]
    assert "hidden" not in result["raw_text"]
    assert "页脚" not in result["raw_text"]


def test_registry_uses_mode_aliases_and_safely_falls_back_to_text() -> None:
    registry = ParserRegistry()

    assert isinstance(registry.get_parser("md"), MarkdownParser)
    assert isinstance(registry.get_parser("html"), HtmlParser)
    assert isinstance(registry.get_parser("pptx"), PptParser)
    assert isinstance(registry.get_parser("ppt"), PptParser)
    assert isinstance(registry.get_parser("unsupported-mode"), TextParser)


def test_pptx_extension_maps_to_binary_pptx_mode() -> None:
    assert ParserService.fix_parse_mode("text", "领域产品分享.pptx") == "pptx"
    assert ParserService.fix_parse_mode("text", "old_deck.PPT") == "pptx"
    assert ParserService.is_binary_mode("pptx") is True
    assert ParserService.is_binary_mode("ppt") is True


@pytest.mark.anyio
async def test_parser_service_falls_back_when_byte_parser_is_not_implemented() -> None:
    parser = AsyncMock()
    parser.parse_bytes.side_effect = NotImplementedError
    parser.parse.return_value = {"title": "回退", "raw_text": "中文", "sections": []}
    registry = MagicMock()
    registry.get_parser.return_value = parser
    service = ParserService.__new__(ParserService)
    service._registry = registry

    result = await service.parse_bytes("中文".encode(), parse_mode="text", filename="note.txt")

    assert result["title"] == "回退"
    parser.parse_bytes.assert_awaited_once_with("中文".encode(), filename="note.txt")
    parser.parse.assert_awaited_once_with("中文")
    assert ParserService.is_binary_mode("PDF") is True
    assert ParserService.is_binary_mode("markdown") is False


@pytest.mark.anyio
async def test_ppt_parser_extracts_slide_text_table_and_image_placeholder() -> None:
    pytest.importorskip("pptx", reason="python-pptx 未安装")
    from io import BytesIO
    from pptx import Presentation

    prs = Presentation()
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    slide.shapes.add_textbox(0, 0, 914400, 914400).text_frame.text = "动态负载均衡策略"
    table_shape = slide.shapes.add_table(2, 2, 0, 1828800, 3657600, 914400)
    table = table_shape.table
    table.cell(0, 0).text, table.cell(0, 1).text = "策略", "权重"
    table.cell(1, 0).text, table.cell(1, 1).text = "轮询", "1"
    buf = BytesIO()
    prs.save(buf)

    result = await PptParser().parse_bytes(buf.getvalue(), filename="验证.pptx")

    assert result["title"] == "验证"
    assert "动态负载均衡策略" in result["raw_text"]
    assert "[Slide 1]" in result["raw_text"]
    assert "[TABLE]" in result["raw_text"]
    assert "轮询 | 1" in result["raw_text"]


@pytest.mark.anyio
async def test_ocr_failure_falls_back_to_multimodal_llm() -> None:
    """OCR 失败不应提前返回，必须继续走多模态 LLM 生成图片描述（优雅降级）。"""
    parser = ImageOcrParser()

    # 模拟 PaddleOCR 不可用（依赖缺失）
    broken_ocr = MagicMock()
    broken_ocr.recognize.side_effect = RuntimeError("no OCR engine available")
    parser._ocr = broken_ocr

    # 模拟多模态 LLM 成功返回描述
    parser._call_multimodal = AsyncMock(return_value="一张架构图，展示检索与问答链路")

    parser.apply_multimodal_overrides({
        "enabled": True,
        "model": "qwen3-omni-flash",
        "apiUrl": "https://example.com/v1/chat/completions",
        "apiKey": "test-key",
    })

    result = await parser.parse_bytes(b"fake-image-bytes", filename="架构图.png")

    # 关键断言：OCR 失败后仍调用了多模态 LLM，且描述进入正文
    parser._call_multimodal.assert_awaited_once()
    assert "一张架构图" in result["raw_text"]
    assert "[Image Description]" in result["raw_text"]
    assert result["ocr_blocks"] == []


@pytest.mark.anyio
async def test_ocr_failure_without_multimodal_still_returns_document() -> None:
    """OCR 失败且未配置多模态 LLM 时，仍返回可用文档，不抛异常。"""
    parser = ImageOcrParser()
    broken_ocr = MagicMock()
    broken_ocr.recognize.side_effect = RuntimeError("ocr engine down")
    parser._ocr = broken_ocr

    result = await parser.parse_bytes(b"fake-image-bytes", filename="纯图片.jpg")

    assert result["title"] == "纯图片"
    assert isinstance(result["raw_text"], str)
    assert result["ocr_blocks"] == []


@pytest.mark.anyio
@pytest.mark.parametrize("raw_url, expected", [
    ("https://api.example.com/compatible-mode/v1",
     "https://api.example.com/compatible-mode/v1/chat/completions"),
    ("https://api.example.com/compatible-mode",
     "https://api.example.com/compatible-mode/v1/chat/completions"),
    ("https://api.example.com/v1/chat/completions",
     "https://api.example.com/v1/chat/completions"),
    ("https://api.example.com/v1/chat/completions/",
     "https://api.example.com/v1/chat/completions"),
])
async def test_multimodal_endpoint_normalization(raw_url, expected, monkeypatch) -> None:
    """多模态 api_url 无论是 base url 还是完整端点，都应规范化到 /chat/completions。"""
    import httpx

    captured = {}

    class FakeResp:
        def raise_for_status(self): pass
        def json(self): return {"choices": [{"message": {"content": "描述"}}]}

    class FakeClient:
        def __init__(self, *a, **kw): pass
        async def __aenter__(self): return self
        async def __aexit__(self, *a): pass
        async def post(self, url, **kw):
            captured["url"] = url
            return FakeResp()

    monkeypatch.setattr(httpx, "AsyncClient", FakeClient)

    parser = ImageOcrParser()
    await parser._call_multimodal(
        b"img", "x.png", raw_url, "key", "model", 30.0,
    )
    assert captured["url"] == expected


def test_ocr_adapter_normalizes_rapidocr_result(monkeypatch) -> None:
    """rapidocr 后端：[[box, text, score], ...] 归一为 (bbox, text, conf)。"""
    from app.worker.ingest.parser_registry import _OcrEngine

    engine = _OcrEngine()
    fake = MagicMock(return_value=(
        [[[[0, 0], [1, 0], [1, 1], [0, 1]], "检索服务", 0.95],
         [[[0, 2], [1, 2], [1, 3], [0, 3]], "Qdrant", 0.88]],
        0.1,
    ))
    engine._engine = fake
    engine._backend = "rapidocr"

    lines = engine.recognize(b"img")
    assert lines[0][1] == "检索服务" and lines[0][2] == 0.95
    assert lines[1][1] == "Qdrant" and lines[1][2] == 0.88


def test_ocr_adapter_normalizes_paddleocr_result() -> None:
    """paddleocr 2.x 后端：[[box, (text, score)], ...] 归一为 (bbox, text, conf)。"""
    from app.worker.ingest.parser_registry import _OcrEngine

    engine = _OcrEngine()
    fake = MagicMock()
    fake.ocr.return_value = [[
        [[[0, 0], [1, 0], [1, 1], [0, 1]], ("向量数据库", 0.92)],
        [[[0, 2], [1, 2], [1, 3], [0, 3]], ("Elasticsearch", 0.81)],
    ]]
    engine._engine = fake
    engine._backend = "paddleocr"

    lines = engine.recognize(b"img")
    assert lines[0][1] == "向量数据库" and lines[0][2] == 0.92
    assert lines[1][1] == "Elasticsearch" and lines[1][2] == 0.81


# ============ P2-11: PDF 表格结构化 ============

def test_pdf_table_extract_from_page_structures_rows_and_markdown() -> None:
    """pdfplumber 的 extract_tables 结果转为结构化 rows + Markdown 表格。"""
    from app.worker.ingest.parser_registry import PdfParser

    page = MagicMock()
    page.extract_tables.return_value = [
        [["姓名", "分数"], ["张三", "90"], ["李四", None]],
    ]
    tables = PdfParser._extract_tables_from_page(page, 3)
    assert len(tables) == 1
    assert tables[0]["page"] == 3
    assert tables[0]["rows"][0] == ["姓名", "分数"]
    assert tables[0]["rows"][2][1] == ""  # None 转空串
    md = tables[0]["markdown"]
    assert md.startswith("| 姓名 | 分数 |")
    assert "| --- | --- |" in md
    assert "| 李四 |  |" in md


def test_pdf_table_extract_skips_empty_tables() -> None:
    from app.worker.ingest.parser_registry import PdfParser

    page = MagicMock()
    page.extract_tables.return_value = [None, [], [["只有表头"]]]
    tables = PdfParser._extract_tables_from_page(page, 1)
    assert len(tables) == 1
    assert tables[0]["rows"] == [["只有表头"]]


def test_pdf_table_disabled_by_default() -> None:
    """默认不开启表格结构化。"""
    from app.worker.ingest.parser_registry import PdfParser

    assert PdfParser()._enable_table is False
