from __future__ import annotations

from unittest.mock import AsyncMock

import pytest

from app.worker.search_enhance.multi_recall_worker import MultiRecallWorker


def worker() -> MultiRecallWorker:
    instance = MultiRecallWorker.__new__(MultiRecallWorker)
    instance._neo4j_enabled = False
    instance._embedding = AsyncMock()
    instance._qdrant = AsyncMock()
    instance._opensearch = AsyncMock()
    instance._neo4j = AsyncMock()
    return instance


@pytest.mark.anyio
async def test_hybrid_recall_merges_channels_preserves_scores_and_forwards_filters() -> None:
    instance = worker()
    instance._embedding.embed.return_value = [[0.1, 0.2]]
    instance._qdrant.search_chunks.return_value = [
        {"chunk_id": "chunk-1", "item_id": "item-1", "kb_id": "101", "chunk_text": "vector hit", "score": 0.8},
        {"chunk_id": "chunk-2", "item_id": "item-2", "kb_id": "101", "chunk_text": "second vector", "score": 0.2},
    ]
    instance._opensearch.search_chunks.return_value = [
        {"chunk_id": "chunk-1", "item_id": "item-1", "kb_id": "101", "chunk_text": "bm25 hit", "score": 7.0},
    ]
    instance._opensearch.search_by_title.return_value = []

    results = await instance.recall(
        "积分规则",
        kb_ids=[101],
        search_mode="hybrid",
        top_k=1,
        filters=[{"field": "status", "value": "published"}],
    )

    assert len(results) == 1
    assert results[0]["chunk_id"] == "chunk-1"
    assert results[0]["recall_sources"] == ["vector", "bm25"]
    assert results[0]["raw_scores"] == {"vector": 1.0, "bm25": 1.0}
    assert results[0]["fused_score"] == pytest.approx(0.9)
    instance._qdrant.search_chunks.assert_awaited_once_with(
        [0.1, 0.2],
        ["101"],
        top_k=1,
        extra_filter={"must": [{"key": "status", "match": {"value": "published"}}]},
    )
    instance._opensearch.search_chunks.assert_awaited_once_with(
        "积分规则",
        ["101"],
        top_k=1,
        extra_filters=[{"term": {"status": {"value": "published"}}}],
    )
    instance._opensearch.search_by_title.assert_awaited_once_with(
        "积分规则",
        ["101"],
        top_k=1,
        extra_filters=[{"term": {"status": {"value": "published"}}}],
    )


@pytest.mark.anyio
async def test_hybrid_recall_survives_bm25_failure_with_vector_results() -> None:
    instance = worker()
    instance._embedding.embed.return_value = [[0.1, 0.2]]
    instance._qdrant.search_chunks.return_value = [
        {"chunk_id": "vector-1", "item_id": "item-3", "kb_id": "101", "chunk_text": "向量命中", "score": 0.9},
    ]
    instance._opensearch.search_chunks.side_effect = RuntimeError("OpenSearch unavailable")
    instance._opensearch.search_by_title.return_value = []

    results = await instance.recall("积分", kb_ids=[101], search_mode="hybrid", top_k=10)

    assert results == [
        {
            "chunk_id": "vector-1",
            "item_id": "item-3",
            "kb_id": "101",
            "title": None,
            "chunk_text": "向量命中",
            "chunk_type": None,
            "chunk_no": 0,
            "section_title": "",
            "knowledge_type": "",
            "source_type": None,
            "source_ref": None,
            "source_url": None,
            "recall_sources": ["vector"],
            "raw_scores": {"vector": 1.0},
            "fused_score": pytest.approx(0.50),
        }
    ]
    instance._embedding.embed.assert_awaited_once_with(["积分"], trace_id=None)
