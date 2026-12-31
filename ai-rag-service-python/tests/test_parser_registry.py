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
    classify_pdf_page,
    page_image_area_ratio,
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


def test_pdf_scanned_page_never_returns_binary_garbage_as_text() -> None:
    """扫描件 PDF 不得把错误提示当正文，必须保留图片占位符供 EMPTY_CONTENT 拦截。

    回归：pdfplumber 空文本 + PyPDF2 未安装时，旧实现返回
    '[PDF binary content, N bytes...]' 当正文（71 字符），绕过空内容检查入库。
    """
    import asyncio
    from pathlib import Path
    from unittest.mock import patch

    from app.worker.ingest.parser_registry import PdfParser

    sample = Path(__file__).parent.parent / "scripts" / "parse_ab_samples" / "scanned.pdf"
    if not sample.exists():
        import pytest
        pytest.skip("合成样例未生成，先运行 scripts/parse_ab.py generate")

    parser = PdfParser()
    result = asyncio.run(parser.parse_bytes(sample.read_bytes(), filename="scanned.pdf"))

    assert result["raw_text"] == "", "扫描页正文必须为空，不能塞错误提示"
    assert any(img.get("type") == "image" for img in result["images"]), "必须保留图片占位符"
    assert "embedded_images" in result, "图片字段必须存在（下游按 or [] 消费）"
    assert "PDF binary content" not in str(result)


def test_pdf_no_library_returns_empty_text_with_error_flag() -> None:
    """无任何 PDF 库时返回空正文 + parse_error 标记，不伪造正文。"""
    import asyncio
    from unittest.mock import patch

    from app.worker.ingest.parser_registry import PdfParser

    parser = PdfParser()
    with patch.dict("sys.modules", {"pdfplumber": None, "PyPDF2": None}):
        result = asyncio.run(parser.parse_bytes(b"%PDF-1.4 fake", filename="broken.pdf"))

    assert result["raw_text"] == ""
    assert result.get("parse_error") == "NO_PDF_LIBRARY"
    assert result["embedded_images"] == []


def test_scanned_page_ocr_fills_raw_text_and_page_ranges() -> None:
    """扫描页 OCR 成功时，文字回填正文并记录页码区间。"""
    import asyncio
    from pathlib import Path
    from unittest.mock import patch

    from app.worker.ingest.parser_registry import PdfParser

    sample = Path(__file__).parent.parent / "scripts" / "parse_ab_samples" / "scanned.pdf"
    if not sample.exists():
        import pytest
        pytest.skip("合成样例未生成，先运行 scripts/parse_ab.py generate")

    parser = PdfParser()
    parser.apply_multimodal_overrides({
        "enabled": True, "model": "fake-vlm", "apiUrl": "http://fake/v1", "apiKey": "k",
    })

    async def fake_ocr(_raw: bytes, page_num: int) -> str:
        return "第一条扫描内容\n第二条扫描内容"

    with patch.object(parser, "_ocr_scanned_page", side_effect=fake_ocr):
        result = asyncio.run(parser.parse_bytes(sample.read_bytes(), filename="scanned.pdf"))

    assert "第一条扫描内容" in result["raw_text"]
    assert result["page_ranges"], "OCR 回填后应有页码区间"
    assert result["page_ranges"][0]["page"] == 1
    assert result["images"] == [], "OCR 成功的页不应再留图片占位"
    assert parser._task_multimodal_config is None, "任务级配置用后应清空"


def test_scanned_page_ocr_failure_falls_back_to_placeholder() -> None:
    """OCR 调用失败时 fail-soft：保留图片占位，不把错误写进正文。"""
    import asyncio
    from pathlib import Path
    from unittest.mock import patch

    from app.worker.ingest.parser_registry import PdfParser

    sample = Path(__file__).parent.parent / "scripts" / "parse_ab_samples" / "scanned.pdf"
    if not sample.exists():
        import pytest
        pytest.skip("合成样例未生成，先运行 scripts/parse_ab.py generate")

    parser = PdfParser()
    parser.apply_multimodal_overrides({
        "enabled": True, "model": "fake-vlm", "apiUrl": "http://fake/v1",
    })

    async def failed_ocr(_raw: bytes, _page_num: int) -> None:
        return None

    with patch.object(parser, "_ocr_scanned_page", side_effect=failed_ocr):
        result = asyncio.run(parser.parse_bytes(sample.read_bytes(), filename="scanned.pdf"))

    assert result["raw_text"] == ""
    assert any(img.get("type") == "image" for img in result["images"])


def test_mineru_pdf_parser_forwards_multimodal_overrides() -> None:
    """包装器必须把多模态配置转发给内置解析器。"""
    from app.worker.ingest.parser_registry import MineruPdfParser

    parser = MineruPdfParser()
    cfg = {"enabled": True, "model": "qwen3-omni-flash"}
    parser.apply_multimodal_overrides(cfg)
    assert parser._builtin._task_multimodal_config == cfg


# ============ 借鉴 WeKnora：图片面积占比扫描页判定 ============

def test_classify_pdf_page_prefers_image_area_over_text_len() -> None:
    """图片面积占比是主信号：占比高即使文字层很长也判为扫描页。"""
    assert classify_pdf_page(image_area_ratio=0.95, text_len=500) == "scanned"
    assert classify_pdf_page(image_area_ratio=0.5, text_len=0) == "scanned"
    assert classify_pdf_page(image_area_ratio=0.02, text_len=2000) == "text"
    # 次级信号：文字稀疏 + 有一定图片
    assert classify_pdf_page(image_area_ratio=0.2, text_len=3) == "scanned"
    assert classify_pdf_page(image_area_ratio=0.2, text_len=100) == "text"
    # 空白页：无图片无文字 → text（不放宽到"有图才渲染"之外）
    assert classify_pdf_page(image_area_ratio=0.0, text_len=0) == "text"


def test_page_image_area_ratio_computes_bbox_coverage() -> None:
    """面积占比按图片 bbox 面积 / 页面面积计算，异常返回 0.0。"""
    page = MagicMock()
    page.width = 100.0
    page.height = 100.0
    page.images = [
        {"x0": 0, "x1": 100, "top": 0, "bottom": 100},  # 满页 = 1.0
    ]
    assert page_image_area_ratio(page) == pytest.approx(1.0)

    page.images = [
        {"x0": 0, "x1": 50, "top": 0, "bottom": 50},  # 1/4 页
    ]
    assert page_image_area_ratio(page) == pytest.approx(0.25)

    bad = MagicMock()
    bad.width = 0
    bad.height = 100
    bad.images = []
    assert page_image_area_ratio(bad) == 0.0


def test_scanned_pdf_with_garbled_text_layer_uses_ocr(monkeypatch) -> None:
    """回归核心：扫描件带一层低质量乱码文字层时，必须走 OCR 而非入库乱码。

    构造：满页图片（占比≈1.0）+ 一小段乱码文字层（<10 字符）。
    旧逻辑只看 page_text 非空 → 把乱码当正文；新逻辑判为扫描页 → OCR。
    """
    import asyncio
    import fitz

    from app.worker.ingest.parser_registry import PdfParser

    doc = fitz.open()
    page = doc.new_page(width=612, height=792)
    # 满页白底图片
    img = fitz.Pixmap(fitz.csRGB, fitz.IRect(0, 0, 612, 792), False)
    img.clear_with(255)
    page.insert_image(page.rect, pixmap=img)
    # 低质量乱码文字层（模拟 OCR 文本层）
    page.insert_text((72, 72), "garbled")
    buf = doc.tobytes()
    doc.close()

    parser = PdfParser()
    parser.apply_multimodal_overrides({
        "enabled": True, "model": "fake-vlm", "apiUrl": "http://fake/v1",
    })

    async def fake_ocr(_raw: bytes, _page_num: int) -> str:
        return "第一条OCR正文\n第二条OCR正文"

    monkeypatch.setattr(parser, "_ocr_scanned_page", fake_ocr)
    result = asyncio.run(parser.parse_bytes(buf, filename="garbled_scan.pdf"))

    assert "第一条OCR正文" in result["raw_text"], "扫描页应走 OCR 回填"
    assert "garbled" not in result["raw_text"], "乱码文字层不得入库"


def test_native_text_pdf_not_routed_to_ocr(monkeypatch) -> None:
    """原生文本页（图片占比低、文字充足）必须继续用文字层，不触发 OCR。"""
    import asyncio
    import fitz

    from app.worker.ingest.parser_registry import PdfParser

    doc = fitz.open()
    page = doc.new_page(width=612, height=792)
    page.insert_text((72, 72), "This is a native digital text page. " * 5)
    buf = doc.tobytes()
    doc.close()

    parser = PdfParser()
    parser.apply_multimodal_overrides({
        "enabled": True, "model": "fake-vlm", "apiUrl": "http://fake/v1",
    })

    async def should_not_call(*_a, **_kw):
        raise AssertionError("原生文本页不应调用 OCR")

    monkeypatch.setattr(parser, "_ocr_scanned_page", should_not_call)
    result = asyncio.run(parser.parse_bytes(buf, filename="native.pdf"))

    assert "native digital text page" in result["raw_text"]


# ============ WeKnora 式 "No text content" 契约 ============

def test_ocr_prompt_has_no_text_contract_and_structure_rules() -> None:
    """OCR prompt 是系统私有：含无文字契约与版面规则，且不含业务自定义指令占位。"""
    from app.worker.ingest.vision_ocr import OCR_PROMPT

    assert "No text content" in OCR_PROMPT
    assert "表格" in OCR_PROMPT and "LaTeX" in OCR_PROMPT
    assert "页眉" in OCR_PROMPT
    # 不得把知识库自定义指令字段拼进 prompt
    assert "custom" not in OCR_PROMPT.lower()


def test_normalize_vision_text_collapses_no_text_variants() -> None:
    """'无文字'的多种写法统一归一为 None。"""
    from app.worker.ingest.vision_ocr import normalize_vision_text

    for raw in [
        "No text content.", "无文字内容", "没有文字", "未识别到文字",
        "```markdown\nNo text content.\n```", "<p>无文字内容</p>",
    ]:
        assert normalize_vision_text(raw) is None, f"应归一为空: {raw!r}"

    assert normalize_vision_text("第一章 概述") == "第一章 概述"
    assert normalize_vision_text(None) is None
    assert normalize_vision_text("   ") is None


# ============ PDF 跨页段落续接 / 续表合并 ============

def _fake_pdf_bytes(pages: int) -> bytes:
    """生成真实的最小 PDF 字节，供内嵌图片抽取等下游逻辑安全读取。"""
    import fitz

    doc = fitz.open()
    for _ in range(pages):
        doc.new_page(width=612, height=792)
    data = doc.tobytes()
    doc.close()
    return data


def _run_pdf_parse(
    monkeypatch,
    texts: list[str],
    tables: dict[int, list[list[list[str]]]] | None = None,
    *,
    enable_table: bool = False,
):
    """用受控的逐页文本与表格跑 PdfParser.parse_source。"""
    import asyncio
    from types import SimpleNamespace

    import pdfplumber

    import app.worker.ingest.parser_registry as pr
    from app.worker.ingest import pdf_layout

    monkeypatch.setattr(pdf_layout, "ENABLE_PDF_LAYOUT", False)

    pages = []
    for idx, text in enumerate(texts, start=1):
        page = MagicMock()
        page.page_number = idx
        page.width = 612.0
        page.height = 792.0
        page.images = []
        page.extract_text.return_value = text
        page.extract_tables.return_value = (tables or {}).get(idx, [])
        pages.append(page)

    pdf_ctx = MagicMock()
    pdf_ctx.__enter__.return_value.pages = pages
    pdf_ctx.__exit__.return_value = None
    monkeypatch.setattr(pdfplumber, "open", lambda *_a, **_kw: pdf_ctx)

    cfg = SimpleNamespace(pipeline=SimpleNamespace(enable_pdf_table=enable_table))
    parser = pr.PdfParser(config=cfg)
    return asyncio.run(parser.parse_source(_fake_pdf_bytes(len(texts)), filename="cross_page.pdf"))


def _assert_page_ranges_exact(result: dict) -> None:
    """page_ranges 必须与 raw_text 严格对齐、单调递增且不重叠。"""
    raw = result["raw_text"]
    prev_end = 0
    for pr in result["page_ranges"]:
        assert pr["start"] >= prev_end, "page_ranges 不得重叠或倒退"
        assert raw[pr["start"]:pr["end"]].strip(), "page_range 必须覆盖真实文本"
        prev_end = pr["end"]
    assert prev_end <= len(raw)


def test_cross_page_body_continuation_joins_broken_sentence(monkeypatch) -> None:
    """页尾断句 + 下页首句应合并为同段（仅一个换行），且合并段归起始页。"""
    result = _run_pdf_parse(monkeypatch, [
        "本合同适用于双方后续签署的补充协议，\n任何一方不得单方面",
        "变更已生效条款，除非取得对方书面同意。\n\n第二条 保密义务",
    ])
    raw = result["raw_text"]
    assert "任何一方不得单方面\n变更已生效条款" in raw, "跨页断句应续接（单换行而非空行）"
    assert len(result["page_ranges"]) == 1
    assert result["page_ranges"][0]["page"] == 1
    assert result["page_ranges"][0]["end"] == len(raw)
    _assert_page_ranges_exact(result)


def test_cross_page_body_not_joined_on_complete_sentence_or_heading(monkeypatch) -> None:
    """完整句收尾或下页以标题开头时，不得误合并。"""
    result = _run_pdf_parse(monkeypatch, [
        "第一条 适用范围。\n任何一方不得单方面变更条款，",
        "## 第二条 保密义务\n双方应对合作信息保密。",
    ])
    raw = result["raw_text"]
    assert "第一条 适用范围。\n任何一方不得单方面变更条款，\n\n## 第二条" in raw
    assert len(result["page_ranges"]) == 2
    _assert_page_ranges_exact(result)


def test_cross_page_page_number_noise_does_not_block_continuation(monkeypatch) -> None:
    """页眉页脚页码行在清洗阶段才删，续接判定必须跳过这些噪声行。"""
    p1 = "本合同适用于双方后续签署的补充协议，\n任何一方不得单方面\n第 1 页"
    p2 = "2\n变更已生效条款，除非取得对方书面同意。\nPage 2 of 3"
    result = _run_pdf_parse(monkeypatch, [p1, p2])
    raw = result["raw_text"]
    # 页码噪声行留到清洗阶段删除；解析阶段以单换行续接，而非页间空行
    assert raw == p1 + "\n" + p2
    assert len(result["page_ranges"]) == 1
    assert result["page_ranges"][0]["end"] == len(raw)
    _assert_page_ranges_exact(result)


def test_cross_page_table_continuation_merges_rows(monkeypatch) -> None:
    """相邻页同列数、同表头的续表应合并为一张表，去掉下页重复表头。"""
    header = ["项目", "金额", "备注"]
    result = _run_pdf_parse(
        monkeypatch,
        ["第一页说明文字。", "第二页说明文字。"],
        tables={
            1: [[header, ["A", "100", "一季度"], ["B", "200", "一季度"]]],
            2: [[header, ["C", "300", "二季度"]]],
        },
        enable_table=True,
    )
    assert len(result["tables"]) == 1, "跨页续表应合并为一张表"
    tbl = result["tables"][0]
    assert tbl["page"] == 1, "合并表保留起始页码"
    assert [row[0] for row in tbl["rows"]] == ["项目", "A", "B", "C"]
    assert result["raw_text"].count("| 项目 | 金额 | 备注 |") == 1, "重复表头应被去掉"
    assert "C | 300 | 二季度" in result["raw_text"]
    _assert_page_ranges_exact(result)


def test_cross_page_table_not_merged_when_header_differs(monkeypatch) -> None:
    """表头不同或列数不同时保守不合并，避免误拼两张独立表。"""
    result = _run_pdf_parse(
        monkeypatch,
        ["第一页说明。", "第二页说明。"],
        tables={
            1: [[["项目", "金额"], ["A", "100"], ["B", "200"]]],
            2: [[["部门", "人数"], ["研发", "30"]]],
        },
        enable_table=True,
    )
    assert len(result["tables"]) == 2
    assert result["tables"][0]["page"] == 1
    assert result["tables"][1]["page"] == 2
    _assert_page_ranges_exact(result)


def test_cross_page_disabled_by_flag_keeps_legacy_behavior(monkeypatch) -> None:
    """开关关闭时回退旧行为：页间仍以空行分隔，表格不合并。"""
    import app.worker.ingest.parser_registry as pr

    monkeypatch.setattr(pr, "CROSS_PAGE_ENABLED", False)
    body_result = _run_pdf_parse(monkeypatch, ["任何一方不得单方面", "变更已生效条款。"])
    assert body_result["raw_text"] == "任何一方不得单方面\n\n变更已生效条款。"
    assert len(body_result["page_ranges"]) == 2
    _assert_page_ranges_exact(body_result)

    header = ["项目", "金额"]
    table_result = _run_pdf_parse(
        monkeypatch,
        ["第一页。", "第二页。"],
        tables={
            1: [[header, ["A", "100"], ["B", "200"]]],
            2: [[header, ["C", "300"]]],
        },
        enable_table=True,
    )
    assert len(table_result["tables"]) == 2
    _assert_page_ranges_exact(table_result)
