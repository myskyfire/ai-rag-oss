import asyncio

import pytest
from fastapi import HTTPException
from pydantic import ValidationError

from app.api.internal.routes import inferred_graph_query
from app.api.internal.schemas import InferredGraphQueryRequest
from app.infra.neo4j_client import (
    Neo4jClient,
    _INFERRED_GRAPH_EVIDENCE,
    _INFERRED_GRAPH_PATHS_1,
    _INFERRED_GRAPH_PATHS_2,
    _INFERRED_GRAPH_PATHS_3,
    _RESOLVE_INFERRED_GRAPH_ENTITIES,
)


def request(**overrides) -> InferredGraphQueryRequest:
    values = {"query": "订单查询", "kb_id": "101"}
    values.update(overrides)
    return InferredGraphQueryRequest.model_validate(values)


def test_inferred_graph_request_is_strict_and_uses_closed_goal_values() -> None:
    assert request(analysis_goal="impact_range").analysis_goal == "impact_range"
    with pytest.raises(ValidationError):
        request(cypher="MATCH (n) RETURN n")
    with pytest.raises(ValidationError):
        request(analysis_goal="anything")
    with pytest.raises(ValidationError):
        request(source_namespace="cannot-be-supplied")


def test_inferred_templates_are_fixed_scoped_and_bounded() -> None:
    assert "Entity {kb_id: $kb_id}" in _RESOLVE_INFERRED_GRAPH_ENTITIES
    assert "name_contains" in _RESOLVE_INFERRED_GRAPH_ENTITIES
    assert "FULLTEXT" not in _RESOLVE_INFERRED_GRAPH_ENTITIES
    for template, hop in [
        (_INFERRED_GRAPH_PATHS_1, "*1..1"),
        (_INFERRED_GRAPH_PATHS_2, "*1..2"),
        (_INFERRED_GRAPH_PATHS_3, "*1..3"),
    ]:
        assert hop in template
        assert "kb_id: $kb_id" in template
        assert "LIMIT $path_limit" in template
    assert "UNWIND $entities" in _INFERRED_GRAPH_EVIDENCE
    assert "Chunk {kb_id: $kb_id}" in _INFERRED_GRAPH_EVIDENCE


class Result:
    def __init__(self, records):
        self.records = records

    def __aiter__(self):
        self.iterator = iter(self.records)
        return self

    async def __anext__(self):
        try:
            return next(self.iterator)
        except StopIteration as exc:
            raise StopAsyncIteration from exc


class Settings:
    enabled = True
    url = "bolt://example.test:7687"
    username = "neo4j"
    password = "secret"
    database = "neo4j"


@pytest.mark.anyio
async def test_inferred_query_keeps_ambiguous_candidates_without_traversal(monkeypatch) -> None:
    class Session:
        def __init__(self):
            self.calls = []

        async def __aenter__(self):
            return self

        async def __aexit__(self, *args):
            return False

        async def run(self, query, parameters_=None, **kwargs):
            self.calls.append(query)
            assert query == _RESOLVE_INFERRED_GRAPH_ENTITIES
            return Result([
                {"name": "订单查询", "entity_type": "story", "match_method": "name_in_query", "match_length": 4},
                {"name": "订单查询", "entity_type": "page", "match_method": "name_in_query", "match_length": 4},
            ])

    class Driver:
        def __init__(self, session):
            self.session_value = session

        def session(self, *, database):
            assert database == "neo4j"
            return self.session_value

    session = Session()
    client = Neo4jClient(Settings())

    async def get_driver():
        return Driver(session)

    monkeypatch.setattr(client, "_get_driver", get_driver)
    result = await client.inferred_graph_query(
        kb_id="101", query="订单查询改了怎么办", analysis_goal="impact_range",
        max_hops=1, node_limit=20, edge_limit=20, path_limit=10, evidence_limit=10,
    )

    assert result["reference_only"] is True
    assert result["selected_entity"] is None
    assert result["unresolved_terms"] == ["订单查询改了怎么办"]
    assert result["nodes"] == []
    assert session.calls == [_RESOLVE_INFERRED_GRAPH_ENTITIES]


@pytest.mark.anyio
async def test_inferred_query_uses_unique_title_and_skips_evidence_when_disabled(monkeypatch) -> None:
    class Session:
        def __init__(self):
            self.calls = []

        async def __aenter__(self):
            return self

        async def __aexit__(self, *args):
            return False

        async def run(self, query, parameters_=None, **kwargs):
            self.calls.append(query)
            if query == _RESOLVE_INFERRED_GRAPH_ENTITIES:
                return Result([{
                    "name": "查看兑换订单", "entity_type": "story", "description": "", "match_method": "name_in_query", "match_length": 6,
                }])
            if query == _INFERRED_GRAPH_PATHS_1:
                return Result([{
                    "nodes": [
                        {"name": "查看兑换订单", "entity_type": "story"},
                        {"name": "订单详情", "entity_type": "page"},
                    ],
                    "edges": [{"from_name": "查看兑换订单", "from_type": "story", "to_name": "订单详情", "to_type": "page", "relation": "USES"}],
                }])
            raise AssertionError(f"unexpected query: {query}")

    class Driver:
        def __init__(self, session):
            self.session_value = session

        def session(self, *, database):
            return self.session_value

    session = Session()
    client = Neo4jClient(Settings())

    async def get_driver():
        return Driver(session)

    monkeypatch.setattr(client, "_get_driver", get_driver)
    result = await client.inferred_graph_query(
        kb_id="101", query="查看兑换订单改了会影响什么", analysis_goal="impact_range",
        max_hops=1, node_limit=20, edge_limit=20, path_limit=10, evidence_limit=0,
    )

    assert result["selected_entity"]["name"] == "查看兑换订单"
    assert result["selected_entity"]["source_kind"] == "inferred"
    assert result["evidence"] == []
    assert result["reference_impact"]["reference_items"][0]["name"] == "订单详情"
    assert result["reference_impact"]["reference_items"][0]["reason"].startswith("自动抽取图")
    assert _INFERRED_GRAPH_EVIDENCE not in session.calls


def test_inferred_route_distinguishes_disabled_empty_path_and_failure(monkeypatch) -> None:
    class DisabledSettings:
        class Pipeline:
            enable_graph_rag = False

        class Neo4j:
            enabled = True

        pipeline = Pipeline()
        neo4j = Neo4j()

    monkeypatch.setattr("app.core.config.load_settings", lambda: DisabledSettings())
    disabled = asyncio.run(inferred_graph_query(request()))
    assert disabled.errors == ["inferred graph query is disabled"]

    class EnabledSettings:
        class Pipeline:
            enable_graph_rag = True

        class Neo4j:
            enabled = True

        pipeline = Pipeline()
        neo4j = Neo4j()

    class EmptyClient:
        def __init__(self, settings):
            pass

        async def inferred_graph_query(self, **kwargs):
            assert kwargs["evidence_limit"] == 20
            return {"candidates": [], "selected_entity": {"name": "订单查询"}, "unresolved_terms": [],
                    "nodes": [], "edges": [], "paths": [], "evidence": [], "reference_impact": {},
                    "graph_text": "", "truncated": False, "reference_only": True}

    monkeypatch.setattr("app.core.config.load_settings", lambda: EnabledSettings())
    monkeypatch.setattr("app.infra.neo4j_client.Neo4jClient", EmptyClient)
    empty = asyncio.run(inferred_graph_query(request()))
    assert empty.errors == []
    assert empty.warnings == ["未发现与所选实体存在的自动抽取图关联路径。"]

    class FailingClient:
        def __init__(self, settings):
            pass

        async def inferred_graph_query(self, **kwargs):
            raise RuntimeError("neo4j unavailable")

    monkeypatch.setattr("app.infra.neo4j_client.Neo4jClient", FailingClient)
    error = pytest.raises(HTTPException, lambda: asyncio.run(inferred_graph_query(request())))
    assert error.value.status_code == 503


@pytest.mark.anyio
async def test_inferred_node_truncation_preserves_anchor_and_highest_priority_complete_path(monkeypatch) -> None:
    class Session:
        async def __aenter__(self):
            return self

        async def __aexit__(self, *args):
            return False

        async def run(self, query, parameters_=None, **kwargs):
            if query == _RESOLVE_INFERRED_GRAPH_ENTITIES:
                return Result([{
                    "name": "Z锚点", "entity_type": "story", "match_method": "name_exact",
                }])
            if query == _INFERRED_GRAPH_PATHS_1:
                return Result([
                    {
                        "nodes": [
                            {"name": "Z锚点", "entity_type": "story"},
                            {"name": "A优先目标", "entity_type": "page"},
                        ],
                        "edges": [{
                            "from_name": "Z锚点", "from_type": "story", "relation": "USES",
                            "to_name": "A优先目标", "to_type": "page",
                        }],
                    },
                    {
                        "nodes": [
                            {"name": "Z锚点", "entity_type": "story"},
                            {"name": "B次要目标", "entity_type": "page"},
                        ],
                        "edges": [{
                            "from_name": "Z锚点", "from_type": "story", "relation": "USES",
                            "to_name": "B次要目标", "to_type": "page",
                        }],
                    },
                ])
            raise AssertionError(f"unexpected query: {query}")

    class Driver:
        def session(self, *, database):
            return Session()

    client = Neo4jClient(Settings())

    async def get_driver():
        return Driver()

    monkeypatch.setattr(client, "_get_driver", get_driver)
    result = await client.inferred_graph_query(
        kb_id="101", query="Z锚点", analysis_goal="impact_range",
        max_hops=1, node_limit=2, edge_limit=1, path_limit=10, evidence_limit=0,
    )

    assert [node["id"] for node in result["nodes"]] == ["A优先目标|page", "Z锚点|story"]
    assert len(result["paths"]) == 1
    assert result["paths"][0]["entity_ids"] == ["Z锚点|story", "A优先目标|page"]
    assert result["reference_impact"]["reference_items"][0]["name"] == "A优先目标"
    assert result["truncated"] is True


@pytest.mark.anyio
async def test_inferred_tight_limits_keep_anchor_without_dangling_path(monkeypatch) -> None:
    class Session:
        async def __aenter__(self):
            return self

        async def __aexit__(self, *args):
            return False

        async def run(self, query, parameters_=None, **kwargs):
            if query == _RESOLVE_INFERRED_GRAPH_ENTITIES:
                return Result([{
                    "name": "Z锚点", "entity_type": "story", "match_method": "name_exact",
                }])
            if query == _INFERRED_GRAPH_PATHS_1:
                return Result([{
                    "nodes": [
                        {"name": "Z锚点", "entity_type": "story"},
                        {"name": "A目标", "entity_type": "page"},
                    ],
                    "edges": [{
                        "from_name": "Z锚点", "from_type": "story", "relation": "USES",
                        "to_name": "A目标", "to_type": "page",
                    }],
                }])
            raise AssertionError(f"unexpected query: {query}")

    class Driver:
        def session(self, *, database):
            return Session()

    client = Neo4jClient(Settings())

    async def get_driver():
        return Driver()

    monkeypatch.setattr(client, "_get_driver", get_driver)
    result = await client.inferred_graph_query(
        kb_id="101", query="Z锚点", analysis_goal="impact_range",
        max_hops=1, node_limit=1, edge_limit=1, path_limit=10, evidence_limit=0,
    )

    assert [node["id"] for node in result["nodes"]] == ["Z锚点|story"]
    assert result["edges"] == []
    assert result["paths"] == []
    assert result["reference_impact"]["reference_items"] == []
    assert result["truncated"] is True
