"""语义分块接线测试：KB 级模型配置 → payload → ChunkService → LLM 边界判定。"""

import json as json_module

import httpx
import pytest

from app.worker.ingest.chunk_service import ChunkService
from app.worker.ingest.import_preview_service import ImportPreviewService
from app.worker.ingest.ingest_dispatcher import IngestDispatcher
from app.worker.ingest.semantic_splitter import SemanticSplitter


class _FakeResponse:
    status_code = 200
    text = ""

    def __init__(self, body):
        self._body = body

    def json(self):
        return self._body


class _FakeAsyncClient:
    def __init__(self, captured, decisions, *, timeout=None):
        self._captured = captured
        self._decisions = decisions

    async def __aenter__(self):
        return self

    async def __aexit__(self, *args):
        return None

    async def post(self, url, *, headers=None, json=None):
        self._captured.append({"url": url, "headers": headers, "body": json})
        content = json_module.dumps(self._decisions)
        return _FakeResponse({"choices": [{"message": {"content": content}}]})


@pytest.mark.asyncio
async def test_semantic_chunk_success_with_llm_endpoint(monkeypatch):
    """模拟 OpenAI 兼容 LLM 成功返回边界，验证 URL 归一化与语义分块产出。"""
    captured = []
    decisions = [
        {"boundary_id": 0, "is_semantic_boundary": True, "confidence": 0.9, "reason": "话题切换"},
        {"boundary_id": 1, "is_semantic_boundary": False, "confidence": 0.2, "reason": "同主题"},
    ]
    monkeypatch.setattr(
        httpx, "AsyncClient", lambda **kwargs: _FakeAsyncClient(captured, decisions, **kwargs)
    )

    splitter = SemanticSplitter(
        llm_endpoint="https://example.invalid/v1",
        llm_model="test-chunk-model",
        llm_api_key="test-only-key",
    )
    result = await splitter.detect_boundaries(["第一段" * 30, "第二段" * 30, "第三段" * 30])
    assert result.degraded is False
    assert result.boundaries == [0]
    assert len(captured) == 1
    assert captured[0]["url"] == "https://example.invalid/v1/chat/completions"
    assert captured[0]["headers"].get("Authorization") == "Bearer test-only-key"
    assert captured[0]["body"]["model"] == "test-chunk-model"

    doc = {"cleaned_text": "\n\n".join(["第一段" * 30, "第二段" * 30, "第三段" * 30]), "title": "测试"}
    chunks = await ChunkService().chunk_text(
        doc,
        chunk_strategy="semantic",
        llm_endpoint="https://example.invalid/v1",
        llm_model="test-chunk-model",
        llm_api_key="test-only-key",
    )
    assert len(chunks) == 2
    assert all(c["chunk_type"] == "semantic" for c in chunks)


@pytest.mark.parametrize(
    "payload,expected",
    [
        ({}, ("", "", "")),
        ({"semanticChunkConfig": {"enabled": False, "apiUrl": "http://x", "model": "m"}}, ("", "", "")),
        ({"semanticChunkConfig": {"enabled": True, "model": "m"}}, ("", "m", "")),
        (
            {
                "semanticChunkConfig": {
                    "enabled": True,
                    "model": "m",
                    "apiUrl": "https://example.invalid/v1",
                    "apiKey": "k",
                }
            },
            ("https://example.invalid/v1", "m", "k"),
        ),
    ],
)
def test_resolve_semantic_llm_config(payload, expected):
    assert IngestDispatcher._resolve_semantic_llm_config(payload) == expected


@pytest.mark.asyncio
async def test_import_preview_passes_semantic_chunk_config(monkeypatch):
    """导入预览从 runtime_config 读取 semanticChunkConfig 并传给 chunk_text。"""
    captured = {}
    service = ImportPreviewService()

    long_text = "段落一" * 30 + "\n\n" + "段落二" * 30 + "\n\n" + "段落三" * 30

    async def fake_clean_document(*args, **kwargs):
        return {"cleaned_text": long_text, "title": "测试"}

    async def fake_chunk_text(*args, **kwargs):
        captured.update(kwargs)
        raise RuntimeError("STOP_AFTER_CAPTURE")

    monkeypatch.setattr(service._cleaner_service, "clean_document", fake_clean_document)
    monkeypatch.setattr(service._chunk_service, "chunk_text", fake_chunk_text)

    with pytest.raises(RuntimeError, match="STOP_AFTER_CAPTURE"):
        await service.preview(
            parse_mode="text",
            filename="demo.txt",
            raw_text=long_text,
            runtime_config={
                "chunkStrategy": "semantic",
                "semanticChunkConfig": {
                    "enabled": True,
                    "model": "test-chunk-model",
                    "apiUrl": "https://example.invalid/v1",
                    "apiKey": "test-only-key",
                },
            },
        )
    assert captured["chunk_strategy"] == "semantic"
    assert captured["llm_endpoint"] == "https://example.invalid/v1"
    assert captured["llm_model"] == "test-chunk-model"
    assert captured["llm_api_key"] == "test-only-key"
