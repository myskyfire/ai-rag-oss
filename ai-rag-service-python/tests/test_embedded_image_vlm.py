"""PDF/PPT 内嵌图片可选 VLM 描述 / OCR 增强测试。"""

from types import SimpleNamespace
from unittest.mock import AsyncMock

import pytest

from app.core.config import AppSettings, KnowledgeBaseRuntimeConfig
from app.worker.ingest import vision_ocr
from app.worker.ingest.ingest_dispatcher import IngestDispatcher


VISION_CONFIG = {
    "enabled": True,
    "model": "qwen3-omni-flash",
    "apiUrl": "https://example.invalid/v1/chat/completions",
    "apiKey": "test-only-key",
}


def _dispatcher():
    dispatcher = IngestDispatcher.__new__(IngestDispatcher)
    dispatcher._settings = AppSettings()
    dispatcher._object_storage_client = SimpleNamespace(save_bytes=AsyncMock())
    return dispatcher


def _images(count):
    return [
        {"data": f"fake-image-{i}".encode(), "ext": "png", "page": i + 1}
        for i in range(count)
    ]


async def _call_dispatcher(dispatcher, *, enable_vlm=False, vision_config=None,
                           vlm_mode="describe", vlm_max_images=20, count=2):
    return await dispatcher._build_embedded_image_chunks(
        _images(count),
        item_id="item-1", kb_id="kb-1", file_id="file-1",
        doc_title="测试文档", item_title="测试文档",
        runtime_config=KnowledgeBaseRuntimeConfig(),
        source_type="upload", source_ref="ref-1", source_url="",
        knowledge_type="document", item_ext_attrs=None,
        task_code="TASK_TEST", content_version=1,
        vision_config=vision_config,
        enable_vlm=enable_vlm,
        vlm_mode=vlm_mode,
        vlm_max_images=vlm_max_images,
    )


@pytest.mark.asyncio
async def test_embedded_image_vlm_disabled_by_default(monkeypatch):
    calls = []

    async def fake_call_vision(*args, **kwargs):
        calls.append(kwargs)
        return "不应被调用"

    monkeypatch.setattr(vision_ocr, "call_vision", fake_call_vision)
    chunks = await _call_dispatcher(_dispatcher(), vision_config=VISION_CONFIG)
    assert len(chunks) == 2
    assert calls == []
    assert "图注占位" not in chunks[0]["chunk_text"]
    assert "[文档内图片 第1页]" in chunks[0]["chunk_text"]


@pytest.mark.asyncio
async def test_embedded_image_vlm_describe_enriches_chunk_text(monkeypatch):
    calls = []

    async def fake_call_vision(image_bytes, filename, **kwargs):
        calls.append((filename, kwargs))
        return "流程图展示了检索与问答主链路"

    monkeypatch.setattr(vision_ocr, "call_vision", fake_call_vision)
    chunks = await _call_dispatcher(
        _dispatcher(), enable_vlm=True, vision_config=VISION_CONFIG,
    )
    assert len(calls) == 2
    assert calls[0][1]["prompt"] == vision_ocr.DESCRIBE_PROMPT
    assert calls[0][1]["model"] == "qwen3-omni-flash"
    assert "流程图展示了检索与问答主链路" in chunks[0]["chunk_text"]
    assert chunks[0]["content"] == chunks[0]["chunk_text"]
    assert chunks[0]["image_object_key"].startswith("images/item-1/p1_")


@pytest.mark.asyncio
async def test_embedded_image_vlm_ocr_mode_uses_ocr_prompt(monkeypatch):
    calls = []

    async def fake_call_vision(image_bytes, filename, **kwargs):
        calls.append(kwargs)
        return "表格标题 数值 123"

    monkeypatch.setattr(vision_ocr, "call_vision", fake_call_vision)
    chunks = await _call_dispatcher(
        _dispatcher(), enable_vlm=True, vision_config=VISION_CONFIG,
        vlm_mode="ocr", count=1,
    )
    assert len(calls) == 1
    assert calls[0]["prompt"] == vision_ocr.OCR_PROMPT
    assert calls[0]["max_tokens"] == 1024
    assert "表格标题 数值 123" in chunks[0]["chunk_text"]


@pytest.mark.asyncio
async def test_embedded_image_vlm_respects_max_images(monkeypatch):
    calls = []

    async def fake_call_vision(image_bytes, filename, **kwargs):
        calls.append(filename)
        return "图片描述"

    monkeypatch.setattr(vision_ocr, "call_vision", fake_call_vision)
    chunks = await _call_dispatcher(
        _dispatcher(), enable_vlm=True, vision_config=VISION_CONFIG,
        vlm_max_images=2, count=4,
    )
    assert len(calls) == 2
    assert len(chunks) == 4
    assert "图片描述" in chunks[0]["chunk_text"]
    assert "图片描述" in chunks[1]["chunk_text"]
    assert "图片描述" not in chunks[2]["chunk_text"]
    assert "图片描述" not in chunks[3]["chunk_text"]


@pytest.mark.asyncio
async def test_embedded_image_vlm_single_failure_falls_back_to_caption(monkeypatch):
    calls = []

    async def fake_call_vision(image_bytes, filename, **kwargs):
        calls.append(filename)
        if filename == "p2.png":
            raise RuntimeError("upstream timeout")
        return "正常描述"

    monkeypatch.setattr(vision_ocr, "call_vision", fake_call_vision)
    chunks = await _call_dispatcher(
        _dispatcher(), enable_vlm=True, vision_config=VISION_CONFIG,
    )
    assert len(calls) == 2
    assert len(chunks) == 2
    assert "正常描述" in chunks[0]["chunk_text"]
    assert "正常描述" not in chunks[1]["chunk_text"]
    assert "[文档内图片 第2页]" in chunks[1]["chunk_text"]


@pytest.mark.asyncio
async def test_embedded_image_vlm_requires_vision_config(monkeypatch):
    calls = []

    async def fake_call_vision(image_bytes, filename, **kwargs):
        calls.append(filename)
        return "不应被调用"

    monkeypatch.setattr(vision_ocr, "call_vision", fake_call_vision)
    chunks = await _call_dispatcher(
        _dispatcher(), enable_vlm=True, vision_config={"enabled": False},
        count=1,
    )
    assert calls == []
    assert "[文档内图片 第1页]" in chunks[0]["chunk_text"]
