"""A2 原文位置定位：chunk 正文按 page_ranges 回填 source_page（页码级）。

覆盖：
- 回填正确性（chunk 落在第几页）
- 已有 source_page 的 chunk 不被覆盖（图片分片/结构化行）
- 关闭开关时不回填
- 全角/空白差异下的稳健匹配
- 无 page_ranges / 匹配失败时静默跳过、不抛错
"""
import asyncio

from app.worker.ingest.chunk_service import ChunkService


PAGE1 = "第一章 系统概述\n本系统用于演示原文页码定位能力，包含用户管理与权限控制两大模块。"
PAGE2 = "第二章 检索流程\n检索分为向量召回与关键词召回两路，最后经过重排模型统一融合排序。"
PAGE3 = "第三章 运维监控\n系统提供可观测与审计能力，记录每次检索的耗时与命中情况。"

RAW_TEXT = PAGE1 + "\n\n" + PAGE2 + "\n\n" + PAGE3

# page_ranges 的 start/end 基于 RAW_TEXT 的字符偏移
PAGE_RANGES = []
_offset = 0
for _p, _t in enumerate((PAGE1, PAGE2, PAGE3), start=1):
    PAGE_RANGES.append({"page": _p, "start": _offset, "end": _offset + len(_t)})
    _offset += len(_t) + 2


def _parsed():
    return {"raw_text": RAW_TEXT, "cleaned_text": RAW_TEXT, "page_ranges": PAGE_RANGES, "title": "测试文档"}


def test_backfill_assigns_correct_page():
    chunks = [
        {"content": "本系统用于演示原文页码定位能力"},
        {"content": "检索分为向量召回与关键词召回两路"},
        {"content": "系统提供可观测与审计能力"},
    ]
    filled = ChunkService._backfill_source_page(chunks, _parsed())
    assert filled == 3
    assert [c["source_page"] for c in chunks] == [1, 2, 3]


def test_backfill_does_not_overwrite_existing_page():
    chunks = [
        {"content": "本系统用于演示原文页码定位能力", "source_page": 99},  # 图片分片已有精确页码
        {"content": "检索分为向量召回与关键词召回两路"},
    ]
    filled = ChunkService._backfill_source_page(chunks, _parsed())
    assert filled == 1
    assert chunks[0]["source_page"] == 99
    assert chunks[1]["source_page"] == 2


def test_backfill_tolerates_fullwidth_and_whitespace():
    # 清洗把中文段落里的空格去掉、部分标点全角化；归一化后仍应命中
    chunks = [{"content": "检索分为向量召回 与关键词召回两路"}]
    filled = ChunkService._backfill_source_page(chunks, _parsed())
    assert filled == 1
    assert chunks[0]["source_page"] == 2


def test_backfill_skips_when_no_page_ranges():
    chunks = [{"content": "任意内容"}]
    parsed = {"raw_text": "任意内容", "cleaned_text": "任意内容", "page_ranges": []}
    assert ChunkService._backfill_source_page(chunks, parsed) == 0
    assert "source_page" not in chunks[0]


def test_backfill_skips_unmatched_chunk_without_error():
    chunks = [{"content": "这段内容完全不在原文里出现xyz"}]
    assert ChunkService._backfill_source_page(chunks, _parsed()) == 0
    assert "source_page" not in chunks[0]


def test_chunk_text_respects_backfill_switch():
    svc = ChunkService()
    parsed = _parsed()

    off = asyncio.run(svc.chunk_text(parsed, chunk_strategy="paragraph", chunk_size=200, overlap_size=0))
    assert all("source_page" not in c for c in off), "开关关闭时不应回填"

    on = asyncio.run(svc.chunk_text(
        parsed, chunk_strategy="paragraph", chunk_size=200, overlap_size=0,
        source_page_backfill=True,
    ))
    assert any(c.get("source_page") is not None for c in on), "开关打开时应回填至少一块"
