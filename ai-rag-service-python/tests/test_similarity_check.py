"""L3 影子模式单测：fail-soft、阈值过滤、自排除、同 item 去重。"""

import pytest
from fastapi.testclient import TestClient

from app.api.internal.routes import router as internal_router
from app.core.config import load_settings
from app.main import app
from app.worker.search_enhance.similarity_check_worker import SimilarityCheckWorker

client = TestClient(app)
SERVICE_PREFIX = f"/{load_settings().service_code}"


def test_empty_text_degrades_without_components():
    worker = SimilarityCheckWorker()
    result = _run(worker.check("", "1", None, 0.92, 3, None))
    assert result["degraded"] is True
    assert result["reason"] == "empty_text"
    assert result["matches"] == []


def test_embedding_failure_degrades_soft(monkeypatch):
    class FakeEmbedding:
        async def embed(self, texts, knowledge_base_config=None, trace_id=None):
            raise RuntimeError("upstream down")

    class FakeQdrant:
        async def search_chunks(self, *args, **kwargs):
            pytest.fail("should not be called when embedding fails")

    monkeypatch.setattr(SimilarityCheckWorker, "_embedding", FakeEmbedding())
    monkeypatch.setattr(SimilarityCheckWorker, "_qdrant", FakeQdrant())
    worker = SimilarityCheckWorker()
    result = _run(worker.check("some doc text", "1", None, 0.92, 3, None))
    assert result["degraded"] is True
    assert result["matches"] == []


def test_threshold_filter_self_exclude_and_dedup(monkeypatch):
    class FakeEmbedding:
        async def embed(self, texts, knowledge_base_config=None, trace_id=None):
            return [[0.1] * 8]

    hits = [
        {"item_id": 10, "title": "A", "chunk_id": "c1", "score": 0.97},
        {"item_id": 10, "title": "A", "chunk_id": "c2", "score": 0.95},
        {"item_id": 11, "title": "B", "chunk_id": "c3", "score": 0.93},
        {"item_id": 12, "title": "C", "chunk_id": "c4", "score": 0.80},  # below threshold
        {"item_id": 5, "title": "self", "chunk_id": "c5", "score": 0.99},  # excluded
    ]

    class FakeQdrant:
        async def search_chunks(self, *args, **kwargs):
            return hits

    monkeypatch.setattr(SimilarityCheckWorker, "_embedding", FakeEmbedding())
    monkeypatch.setattr(SimilarityCheckWorker, "_qdrant", FakeQdrant())
    worker = SimilarityCheckWorker()
    result = _run(worker.check("some doc text", "1", "5", 0.92, 3, None))
    assert result["degraded"] is False
    assert result["total"] == 2  # item 10 (max 0.97) + item 11 (0.93)
    ids = [m["item_id"] for m in result["matches"]]
    assert ids == [10, 11]
    assert result["matches"][0]["score"] == 0.97


def test_route_degrades_on_empty_text():
    response = client.post(
        f"{SERVICE_PREFIX}/internal/search/similarity-check",
        json={"text": "", "kb_id": "1"},
    )
    assert response.status_code == 200
    body = response.json()
    assert body["matches"] == []
    assert body["degraded"] is True


def _run(coro):
    import asyncio
    return asyncio.run(coro)
