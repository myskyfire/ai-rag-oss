"""扩展格式解析器测试：XMind / CSV / EPUB / ODF / RTF / MHTML / 映射对齐。

重点覆盖与 WeKnora 对齐的格式清单，以及此前音频「注册了解析器却读成乱码」的回归。
"""
from __future__ import annotations

import io
import json
import zipfile

import pytest

from app.worker.ingest import extended_parsers as ep
from app.worker.ingest.parser_registry import ParserRegistry
from app.worker.ingest.parser_service import ParserService


def _xmind_json_bytes(sheets: list) -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        z.writestr("content.json", json.dumps(sheets, ensure_ascii=False))
    return buf.getvalue()


# ============ XMind ============

def test_xmind_json_outline_keeps_hierarchy_and_notes() -> None:
    sheets = [{
        "title": "产品规划",
        "rootTopic": {
            "title": "检索增强",
            "children": {"attached": [
                {"title": "多路召回", "children": {"attached": [
                    {"title": "向量", "notes": {"plain": {"content": "bge-m3"}}},
                    {"title": "关键词"},
                ]}},
            ]},
        },
    }]
    result = ep.parse_xmind(_xmind_json_bytes(sheets), filename="规划.xmind")

    assert result["title"] == "规划"
    assert "# 产品规划" in result["raw_text"]
    assert "- 检索增强" in result["raw_text"]
    assert "- 多路召回" in result["raw_text"]
    assert "  - 向量" in result["raw_text"]
    assert "bge-m3" in result["raw_text"]  # 备注进入正文
    assert result["xmind"]["topic_count"] >= 4


def test_xmind_xml_outline_parsed() -> None:
    content_xml = (
        '<xmap-content xmlns="urn:xmind:xmap:xmlns:content:2.0">'
        '<sheet><title>大纲</title>'
        '<topic><title>根节点</title><children><topics type="attached">'
        '<topic><title>子节点A</title></topic>'
        '</topics></children></topic>'
        '</sheet></xmap-content>'
    )
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        z.writestr("content.xml", content_xml)
    result = ep.parse_xmind(buf.getvalue(), filename="导图.xmind")

    assert "# 大纲" in result["raw_text"]
    assert "- 根节点" in result["raw_text"]
    assert "- 子节点A" in result["raw_text"]
    assert result["xmind"]["content_format"] == "xml"


def test_xmind_empty_topics_rejected() -> None:
    """空 sheet 列表不得产出空正文文档，应明确拒绝。"""
    with pytest.raises(ValueError, match="没有可解析的主题"):
        ep.parse_xmind(_xmind_json_bytes([]))


def test_xmind_bad_zip_rejected() -> None:
    with pytest.raises(ValueError, match="XMind"):
        ep.parse_xmind(b"not a zip")


# ============ CSV ============

def test_csv_structures_table_and_markdown() -> None:
    raw = "姓名,分数\n张三,90\n李四,85\n".encode("utf-8")
    result = ep.parse_csv(raw, filename="成绩.csv")

    assert result["title"] == "成绩"
    assert "| 张三 | 90 |" in result["raw_text"]
    assert "| --- | --- |" in result["raw_text"]
    table = result["tables"][0]
    assert table["headers"] == ["姓名", "分数"]
    assert table["rows"][0] == {"姓名": "张三", "分数": "90"}
    assert table["complexity"]["row_count"] == 2


def test_csv_gbk_encoding_fallback() -> None:
    raw = "名称,值\n中文,数据\n".encode("gbk")
    result = ep.parse_csv(raw, filename="gbk.csv")
    assert "中文" in result["raw_text"]
    assert "数据" in result["raw_text"]


# ============ RTF / MHTML / ODF ============

def test_rtf_extracts_text_and_unicode() -> None:
    raw = (r"{\rtf1\ansi {\fonttbl\f0\fswiss Helvetica;}\f0\pard "
           r"Hello \u20320? World\par}").encode("ascii")
    result = ep.parse_rtf(raw, filename="文档.rtf")
    assert "Hello" in result["raw_text"]
    assert "你" in result["raw_text"]  # \u20320 -> 你
    assert "fonttbl" not in result["raw_text"]


def test_mhtml_extracts_html_part() -> None:
    html = "<html><body><h1>网页标题</h1><p>正文内容</p></body></html>".encode("utf-8")
    raw = (
        b"MIME-Version: 1.0\r\n"
        b"Content-Type: multipart/related; boundary=\"BOUND\"\r\n\r\n"
        b"--BOUND\r\nContent-Type: text/plain\r\n\r\nignored\r\n"
        b"--BOUND\r\nContent-Type: text/html; charset=utf-8\r\n\r\n"
        + html + b"\r\n"
        b"--BOUND--\r\n"
    )
    result = ep.parse_mhtml(raw, filename="存档.mhtml")
    assert "网页标题" in result["raw_text"]
    assert "正文内容" in result["raw_text"]


def test_odf_extracts_heading_and_paragraph() -> None:
    content_xml = (
        '<?xml version="1.0"?>'
        '<office:document-content '
        'xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0" '
        'xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0">'
        '<office:body><office:text>'
        '<text:h text:outline-level="1">第一章</text:h>'
        '<text:p>这里是正文段落。</text:p>'
        '</office:text></office:body></office:document-content>'
    )
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        z.writestr("content.xml", content_xml)
    result = ep.parse_odf(buf.getvalue(), filename="文档.odt")
    assert "# 第一章" in result["raw_text"]
    assert "这里是正文段落。" in result["raw_text"]


# ============ 注册表与映射对齐 ============

def test_registry_registers_all_weknora_extensions() -> None:
    registry = ParserRegistry()
    modes = set(registry.supported_modes())
    for mode in ("xmind", "csv", "epub", "odt", "ods", "odp", "rtf", "mhtml", "docm", "pptm"):
        assert mode in modes, f"缺少解析器模式: {mode}"


def test_extension_to_mode_covers_weknora_formats() -> None:
    """WeKnora 44 种清单里的格式，扩展名映射必须覆盖。"""
    # 这些格式必须映射到专用解析器（结果非 text）
    dedicated = (
        "pdf docx doc epub docm odt rtf html htm mhtml md markdown xmind "
        "png jpg jpeg gif bmp tiff webp csv xlsx xls pptx ppt xlsm ods "
        "pptm odp mp3 wav m4a flac ogg"
    ).split()
    for ext in dedicated:
        assert ParserService.fix_parse_mode("text", f"demo.{ext}") != "text", (
            f"扩展名 .{ext} 未被映射，会当纯文本处理"
        )
    # txt / json 天然走 text 模式；json 显式映射以确保两条链路一致
    assert ParserService.fix_parse_mode("text", "demo.txt") == "text"
    assert ParserService.fix_parse_mode("text", "demo.json") == "text"


def test_audio_and_new_formats_are_binary_modes() -> None:
    """此前音频只在注册表、不在二进制集合，会被 load_text 读成乱码。"""
    for mode in ("mp3", "wav", "m4a", "flac", "ogg", "xmind", "csv", "epub", "odt", "rtf", "docm"):
        assert ParserService.is_binary_mode(mode) is True, f"{mode} 应为二进制模式"


@pytest.mark.anyio
async def test_registry_xmind_parser_via_bytes_interface() -> None:
    """通过统一 BaseParser 接口（生产链路）解析 XMind。"""
    sheets = [{"title": "S", "rootTopic": {"title": "R", "children": {"attached": [{"title": "C"}]}}}]
    parser = ParserRegistry().get_parser("xmind")
    result = await parser.parse_bytes(_xmind_json_bytes(sheets), filename="x.xmind")
    assert "- R" in result["raw_text"]
    assert "- C" in result["raw_text"]
