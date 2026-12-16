from __future__ import annotations

from unittest.mock import AsyncMock, MagicMock

import pytest

from app.core.config import KnowledgeBaseRuntimeConfig
from app.worker.ingest.ingest_dispatcher import IngestDispatcher


@pytest.mark.anyio
async def test_entity_vectors_use_task_frozen_embedding_config() -> None:
    dispatcher = IngestDispatcher.__new__(IngestDispatcher)
    dispatcher._embedding_client = MagicMock()
    dispatcher._embedding_client.embed = AsyncMock(return_value=[[0.1, 0.2]])
    dispatcher._qdrant_client = MagicMock()
    dispatcher._qdrant_client.upsert_entities = AsyncMock(return_value=1)

    runtime_config = KnowledgeBaseRuntimeConfig(
        embedding_model="text-embedding-v4",
        embedding_dimension=1024,
    )
    knowledge_base_config = runtime_config.model_dump()
    knowledge_base_config["embedding_api_key"] = "task-scoped-key"

    await dispatcher._upsert_entity_vectors(
        [{"name": "功能A", "type": "Feature", "description": "功能说明"}],
        "kb-1",
        "task-1",
        knowledge_base_config=knowledge_base_config,
    )

    dispatcher._embedding_client.embed.assert_awaited_once_with(
        ["功能A: 功能说明"],
        knowledge_base_config=knowledge_base_config,
    )
    dispatcher._qdrant_client.upsert_entities.assert_awaited_once_with([{
        "name": "功能A",
        "type": "Feature",
        "description": "功能说明",
        "kb_id": "kb-1",
        "embedding": [0.1, 0.2],
    }])
