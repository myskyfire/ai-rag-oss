from __future__ import annotations

import pytest

from app.worker.ingest.import_preview_service import ImportPreviewService, _normalize_warning


@pytest.mark.anyio
async def test_preview_empty_content_blocks_without_writing() -> None:
    service = ImportPreviewService()
    result = await service.preview(
        parse_mode="text",
        filename="empty.txt",
        raw_text="    ",
    )

    assert result["schemaVersion"] == "v1"
    assert result["decision"] == "block"
    assert result["chunks"]["estimatedCount"] == 0
    assert result["quality"]["errors"][0]["ruleId"] == "EMPTY_CONTENT"


@pytest.mark.anyio
async def test_preview_short_text_returns_chunk_sample_and_hash() -> None:
    service = ImportPreviewService()
    text = "这是第一段正文，用于测试真实解析预览，长度需要超过二十个字符以确保不会被空内容规则阻断。\n\n第二段继续补充内容。"
    result = await service.preview(
        parse_mode="text",
        filename="note.md",
        raw_text=text,
        runtime_config={"chunkStrategy": "paragraph", "chunkSize": 120, "overlapSize": 20},
    )

    assert result["decision"] in ("pass", "warn")
    assert result["contentHash"]
    assert result["chunks"]["estimatedCount"] >= 1
    assert result["chunks"]["samples"][0]["charCount"] > 0
    assert "text" in result["chunks"]["samples"][0]


@pytest.mark.anyio
async def test_preview_html_uses_sections_and_image_count() -> None:
    service = ImportPreviewService()
    html = (
        "<html><head><title>规则</title></head><body>"
        "<h1>兑换规则</h1><p>积分可以兑换礼品。</p>"
        "<h1>兑换规则二</h1><p>更多正文内容。</p>"
        "</body></html>"
    )
    result = await service.preview(parse_mode="html", filename="rules.html", raw_text=html)

    assert result["decision"] in ("pass", "warn")
    assert result["content"]["sectionCount"] >= 1
    assert result["content"]["charCount"] > 0


def test_normalize_warning_maps_known_rule_ids() -> None:
    assert _normalize_warning("分块过短", "warn")["ruleId"] == "CHUNK_TOO_SHORT"
    assert _normalize_warning("噪音占比偏高", "warn")["ruleId"] == "HIGH_NOISE_RATIO"
    assert _normalize_warning("未知问题", "warn")["ruleId"] == "QUALITY_WARNING"
