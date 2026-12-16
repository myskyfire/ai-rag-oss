from __future__ import annotations

import pytest

from app.worker.ingest.ingest_dispatcher import IngestDispatcher


def test_仅接受显式启用且完整的声明名称解析配置() -> None:
    config = {
        "canonicalNameResolution": {
            "enabled": True,
            "sourceNamespace": "structured-source",
            "externalIds": [" external-2 ", "external-1", "external-1", ""],
        }
    }

    assert IngestDispatcher._declared_name_resolution_config(config) == (
        "structured-source", ["external-1", "external-2"]
    )


@pytest.mark.parametrize("config", [
    None,
    {},
    {"canonicalNameResolution": {"enabled": False, "sourceNamespace": "source", "externalIds": ["id"]}},
    {"canonicalNameResolution": {"enabled": True, "externalIds": ["id"]}},
    {"canonicalNameResolution": {"enabled": True, "sourceNamespace": "source"}},
    {"canonicalNameResolution": {"enabled": True, "sourceNamespace": " ", "externalIds": ["id"]}},
    {"canonicalNameResolution": {"enabled": True, "sourceNamespace": "source", "externalIds": []}},
])
def test_不完整或未启用配置不触发解析(config: dict | None) -> None:
    assert IngestDispatcher._declared_name_resolution_config(config) is None


def test_声明名称映射应一致改写实体边和链接() -> None:
    entities = [{"name": "external-2", "type": "Feature", "description": "保留"}]
    relations = [{
        "from_name": "external-2", "from_type": "Feature",
        "to_name": "external-1", "to_type": "Feature",
        "relation": "ASSOCIATED_WITH", "evidence": "保留", "confidence": 0.8,
    }]
    links = [{"entity_name": "external-1", "entity_type": "Feature", "chunk_id": "c-1"}]

    replacements = IngestDispatcher._apply_declared_name_mapping(
        entities,
        relations,
        links,
        {"external-2": "规范名称二", "external-1": "规范名称一"},
    )

    assert replacements == 4
    assert entities[0] == {
        "name": "规范名称二", "type": "Feature", "description": "保留",
    }
    assert relations[0]["from_name"] == "规范名称二"
    assert relations[0]["to_name"] == "规范名称一"
    assert relations[0]["evidence"] == "保留"
    assert relations[0]["confidence"] == 0.8
    assert links[0]["entity_name"] == "规范名称一"


@pytest.mark.anyio
async def test_解析按调用方指定来源和候选值限定() -> None:
    dispatcher = IngestDispatcher.__new__(IngestDispatcher)

    class Neo4j:
        async def resolve_declared_entity_names(self, **kwargs):
            assert kwargs == {
                "kb_id": "kb-1",
                "source_namespace": "structured-source",
                "external_ids": ["external-1"],
            }
            return {"external-1": "规范名称一"}

    dispatcher._neo4j_client = Neo4j()
    entities = [{"name": "external-1", "type": "Feature"}]
    relations = []
    links = [{"entity_name": "external-1", "chunk_id": "c-1"}]

    await dispatcher._resolve_declared_inferred_names(
        kb_id="kb-1",
        entities=entities,
        relations=relations,
        links=links,
        task_code="task-1",
        graph_config={"canonicalNameResolution": {
            "enabled": True,
            "sourceNamespace": "structured-source",
            "externalIds": ["external-1"],
        }},
    )

    assert entities[0]["name"] == "规范名称一"
    assert links[0]["entity_name"] == "规范名称一"


@pytest.mark.anyio
async def test_声明名称查询失败不阻断图谱增强() -> None:
    dispatcher = IngestDispatcher.__new__(IngestDispatcher)

    class Neo4j:
        async def resolve_declared_entity_names(self, **kwargs):
            raise RuntimeError("neo4j unavailable")

    dispatcher._neo4j_client = Neo4j()
    entities = [{"name": "external-1", "type": "Feature"}]

    await dispatcher._resolve_declared_inferred_names(
        kb_id="kb-1",
        entities=entities,
        relations=[],
        links=[],
        task_code="task-1",
        graph_config={"canonicalNameResolution": {
            "enabled": True,
            "sourceNamespace": "structured-source",
            "externalIds": ["external-1"],
        }},
    )

    assert entities[0]["name"] == "external-1"
