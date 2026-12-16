import asyncio

import pytest
from fastapi import HTTPException
from pydantic import ValidationError

from app.api.internal.routes import declared_graph_query
from app.api.internal.schemas import DeclaredGraphQueryRequest
from app.infra.neo4j_client import (
    Neo4jClient,
    _build_declared_impact_summary,
    _respects_impact_direction,
    _DECLARED_GRAPH_EVIDENCE,
    _DECLARED_GRAPH_PATHS_1,
    _DECLARED_GRAPH_PATHS_2,
    _DECLARED_GRAPH_PATHS_3,
    _RESOLVE_DECLARED_GRAPH_ENTITIES,
)


def request(**overrides) -> DeclaredGraphQueryRequest:
    values = {
        "query": "story-1",
        "kb_id": "101",
        "source_namespace": "points-prd",
    }
    values.update(overrides)
    return DeclaredGraphQueryRequest.model_validate(values)


def test_declared_graph_query_request_accepts_only_legacy_scope_compatibility_field() -> None:
    assert request(scope="related_history").analysis_goal == "related_history"
    assert request(scope="related_history", analysis_goal="related_history").scope == "related_history"
    with pytest.raises(ValidationError):
        request(scope="related_history", analysis_goal="general_qa")
    with pytest.raises(ValidationError):
        request(cypher="MATCH (n) RETURN n")
    with pytest.raises(ValidationError):
        request(scope="arbitrary_scope")


def test_declared_graph_query_templates_are_fixed_and_scoped() -> None:
    assert "DeclaredEntity {kb_id: $kb_id, source_namespace: $source_namespace}" in _RESOLVE_DECLARED_GRAPH_ENTITIES
    assert "toLower($query) CONTAINS toLower(trim(e.name))" in _RESOLVE_DECLARED_GRAPH_ENTITIES
    assert "name_in_query" in _RESOLVE_DECLARED_GRAPH_ENTITIES
    for template, hop in [(_DECLARED_GRAPH_PATHS_1, "*1..1"), (_DECLARED_GRAPH_PATHS_2, "*1..2"), (_DECLARED_GRAPH_PATHS_3, "*1..3")]:
        assert hop in template
        assert "source_kind = 'declared'" in template
        assert "rel.relation IN $allowed_relations" in template
        assert "LIMIT $path_limit" in template
    assert "MENTIONED_IN {source_kind: 'declared', source_namespace: $source_namespace}" in _DECLARED_GRAPH_EVIDENCE
    assert "Chunk {kb_id: $kb_id}" in _DECLARED_GRAPH_EVIDENCE


@pytest.mark.anyio
async def test_declared_graph_query_binds_search_text_via_parameters_mapping(monkeypatch) -> None:
    class Settings:
        enabled = True
        url = "bolt://example.test:7687"
        username = "neo4j"
        password = "secret"
        database = "neo4j"

    class EmptyResult:
        def __aiter__(self):
            return self

        async def __anext__(self):
            raise StopAsyncIteration

    class Session:
        def __init__(self):
            self.calls = []

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc_value, traceback):
            return False

        async def run(self, query, parameters_=None, **kwargs):
            self.calls.append((query, parameters_, kwargs))
            return EmptyResult()

    class Driver:
        def __init__(self, session):
            self._session = session

        def session(self, *, database):
            assert database == "neo4j"
            return self._session

    session = Session()
    client = Neo4jClient(Settings())

    async def get_driver():
        return Driver(session)

    monkeypatch.setattr(client, "_get_driver", get_driver)

    result = await client.declared_graph_query(
        kb_id="101",
        source_namespace="points-prd",
        query=" story-1 ",
        max_hops=1,
        node_limit=20,
        edge_limit=20,
        path_limit=10,
        evidence_limit=10,
        allowed_relations=[],
        analysis_goal="general_qa",
    )

    assert result["unresolved_terms"] == ["story-1"]
    assert len(session.calls) == 1
    cypher, parameters, kwargs = session.calls[0]
    assert cypher == _RESOLVE_DECLARED_GRAPH_ENTITIES
    assert parameters is None
    assert kwargs == {
        "parameters": {
            "kb_id": "101",
            "source_namespace": "points-prd",
            "query": "story-1",
            "candidate_limit": 21,
        }
    }


@pytest.mark.anyio
async def test_declared_goal_controls_impact_summary_without_changing_fixed_traversal(monkeypatch) -> None:
    class Settings:
        enabled = True
        url = "bolt://example.test:7687"
        username = "neo4j"
        password = "secret"
        database = "neo4j"

    class Result:
        def __init__(self, rows):
            self._rows = iter(rows)

        def __aiter__(self):
            return self

        async def __anext__(self):
            try:
                return self._rows.__next__()
            except StopIteration as exc:
                raise StopAsyncIteration from exc

    class Session:
        def __init__(self):
            self.calls = []

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc_value, traceback):
            return False

        async def run(self, cypher, *args, **kwargs):
            self.calls.append(cypher)
            if cypher == _RESOLVE_DECLARED_GRAPH_ENTITIES:
                return Result([{
                    "external_id": "story-1", "external_type": "story", "name": "订单查询",
                    "match_method": "external_id_exact", "match_length": 0,
                }])
            if cypher == _DECLARED_GRAPH_PATHS_1:
                return Result([{
                    "nodes": [
                        {"external_id": "story-1", "external_type": "story", "name": "订单查询"},
                        {"external_id": "acceptance-1", "external_type": "acceptance", "name": "验收条件"},
                    ],
                    "edges": [{"from_external_id": "story-1", "to_external_id": "acceptance-1", "relation": "constrainedBy"}],
                }])
            if cypher == _DECLARED_GRAPH_EVIDENCE:
                return Result([])
            raise AssertionError(f"unexpected cypher: {cypher}")

    class Driver:
        def __init__(self, session):
            self._session = session

        def session(self, *, database):
            assert database == "neo4j"
            return self._session

    session = Session()
    client = Neo4jClient(Settings())

    async def get_driver():
        return Driver(session)

    monkeypatch.setattr(client, "_get_driver", get_driver)
    general = await client.declared_graph_query(
        kb_id="101", source_namespace="points-prd", query="story-1", analysis_goal="general_qa",
        max_hops=1, node_limit=20, edge_limit=20, path_limit=10, evidence_limit=0, allowed_relations=[],
    )
    impact = await client.declared_graph_query(
        kb_id="101", source_namespace="points-prd", query="story-1", analysis_goal="impact_range",
        max_hops=1, node_limit=20, edge_limit=20, path_limit=10, evidence_limit=0, allowed_relations=[],
    )

    assert "impact_summary" not in general
    assert general["selected_entity"]["source_kind"] == "declared"
    assert general["nodes"] == impact["nodes"]
    assert general["edges"] == impact["edges"]
    assert general["graph_text"] == "实体节点: 验收条件(acceptance), 订单查询(story)。 实体关系: 订单查询(story) -[constrainedBy]-> 验收条件(acceptance)。"
    assert impact["impact_summary"]["anchor_external_id"] == "story-1"
    assert _DECLARED_GRAPH_EVIDENCE not in session.calls


def test_declared_response_retains_graph_text_and_impact_schema_fields(monkeypatch) -> None:
    from app.api.internal.schemas import DeclaredGraphQueryResponse

    response = DeclaredGraphQueryResponse.model_validate({
        "graph_text": "订单查询 → 验收条件",
        "impact_summary": {"anchor_external_id": "story-1"},
    })

    assert response.graph_text == "订单查询 → 验收条件"
    assert response.impact_summary == {"anchor_external_id": "story-1"}

    class Settings:
        class Pipeline:
            enable_relationship_expansion = False
            enable_graph_rag = True

        class Neo4j:
            enabled = True

        pipeline = Pipeline()
        neo4j = Neo4j()

    monkeypatch.setattr("app.core.config.load_settings", lambda: Settings())

    response = asyncio.run(declared_graph_query(request()))

    assert response.errors == ["declared graph query is disabled"]
    assert response.nodes == []


def test_declared_impact_summary_deduplicates_reciprocal_paths_and_keeps_rationales() -> None:
    summary = _build_declared_impact_summary(
        anchor={"external_id": "story-6"},
        nodes=[
            {"external_id": "story-6", "name": "查看兑换订单", "external_type": "story"},
            {"external_id": "acceptance-08", "name": "验收条件", "external_type": "acceptance"},
            {"external_id": "field-01", "name": "订单号", "external_type": "field"},
            {"external_id": "story-5", "name": "取消订单", "external_type": "story"},
        ],
        paths=[
            {
                "entity_ids": ["story-6", "acceptance-08"],
                "edges": [{"relation": "constrainedBy"}],
            },
            {
                "entity_ids": ["story-6", "acceptance-08"],
                "edges": [{"relation": "constrainedBy"}],
            },
            {
                "entity_ids": ["story-6", "field-01"],
                "edges": [{"relation": "usesField"}],
            },
            {
                "entity_ids": ["story-6", "field-01", "story-5"],
                "edges": [{"relation": "usesField"}, {"relation": "usesField"}],
            },
            {
                "entity_ids": ["story-6", "acceptance-08", "story-5"],
                "edges": [{"relation": "constrainedBy"}, {"relation": "constrainedBy"}],
            },
            {
                "entity_ids": ["story-6", "acceptance-08", "story-6"],
                "edges": [{"relation": "constrainedBy"}, {"relation": "constrainedBy"}],
            },
        ],
        evidence=[{"external_id": "acceptance-08", "anchored": True}],
        partial=True,
    )

    assert summary["anchor_external_id"] == "story-6"
    assert summary["partial"] is True
    assert summary["total_review_count"] == 3
    assert [item["external_id"] for item in summary["direct_review_items"]] == ["acceptance-08"]
    assert summary["direct_review_items"][0]["anchored"] is True
    assert len(summary["direct_review_items"][0]["rationales"]) == 1
    assert [item["external_id"] for item in summary["indirect_review_items"]] == ["story-5"]
    assert summary["indirect_review_items"][0]["representative_path"] == ["story-6", "acceptance-08", "story-5"]
    assert [item["external_id"] for item in summary["context_items"]] == ["field-01"]


def test_impact_direction_filter_respects_reverse_and_follow_and_both() -> None:
    node = {"external_id": "from-id"}
    nxt = {"external_id": "to-id"}
    # both：任意方向均允许
    assert _respects_impact_direction({
        "nodes": [node, nxt],
        "edges": [{"from_external_id": "from-id", "to_external_id": "to-id", "impact_direction": "both"}],
    })
    # follow：仅沿 from→to 允许
    assert _respects_impact_direction({
        "nodes": [node, nxt],
        "edges": [{"from_external_id": "from-id", "to_external_id": "to-id", "impact_direction": "follow"}],
    })
    assert not _respects_impact_direction({
        "nodes": [nxt, node],
        "edges": [{"from_external_id": "from-id", "to_external_id": "to-id", "impact_direction": "follow"}],
    })
    # reverse：仅沿 to→from 允许
    assert _respects_impact_direction({
        "nodes": [nxt, node],
        "edges": [{"from_external_id": "from-id", "to_external_id": "to-id", "impact_direction": "reverse"}],
    })
    assert not _respects_impact_direction({
        "nodes": [node, nxt],
        "edges": [{"from_external_id": "from-id", "to_external_id": "to-id", "impact_direction": "reverse"}],
    })
    # 缺省方向视为 both
    assert _respects_impact_direction({
        "nodes": [node, nxt],
        "edges": [{"from_external_id": "from-id", "to_external_id": "to-id"}],
    })


@pytest.mark.anyio
async def test_declared_graph_query_selects_unique_title_found_in_question(monkeypatch) -> None:
    class Settings:
        enabled = True
        url = "bolt://example.test:7687"
        username = "neo4j"
        password = "secret"
        database = "neo4j"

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

    class Session:
        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc_value, traceback):
            return False

        async def run(self, query, parameters_=None, **kwargs):
            if query == _RESOLVE_DECLARED_GRAPH_ENTITIES:
                return Result([{
                    "external_id": "story-6", "external_type": "story", "name": "查看兑换订单并跟踪订单进度",
                    "status": "PUBLISHED", "version": "1", "source_ref": "points-prd:story-6",
                    "match_method": "name_in_query", "match_length": 11,
                }])
            if query == _DECLARED_GRAPH_PATHS_1:
                return Result([])
            if query == _DECLARED_GRAPH_EVIDENCE:
                return Result([])
            raise AssertionError("unexpected query")

    class Driver:
        def session(self, *, database):
            assert database == "neo4j"
            return Session()

    client = Neo4jClient(Settings())

    async def get_driver():
        return Driver()

    monkeypatch.setattr(client, "_get_driver", get_driver)
    result = await client.declared_graph_query(
        kb_id="101", source_namespace="points-prd",
        query="如果查看兑换订单并跟踪订单进度改了，会影响哪些故事？",
        max_hops=1, node_limit=20, edge_limit=20, path_limit=10, evidence_limit=10, allowed_relations=[],
        analysis_goal="impact_range",
    )

    assert result["selected_entity"]["external_id"] == "story-6"
    assert result["selected_entity"]["match_method"] == "name_in_query"
    assert result["unresolved_terms"] == []


@pytest.mark.anyio
async def test_declared_graph_query_keeps_tied_title_matches_ambiguous(monkeypatch) -> None:
    class Settings:
        enabled = True
        url = "bolt://example.test:7687"
        username = "neo4j"
        password = "secret"
        database = "neo4j"

    class Result:
        def __aiter__(self):
            return self

        async def __anext__(self):
            if not hasattr(self, "records"):
                self.records = iter([
                    {"external_id": "story-1", "name": "订单查询", "match_method": "name_in_query", "match_length": 4},
                    {"external_id": "story-2", "name": "订单查询", "match_method": "name_in_query", "match_length": 4},
                ])
            try:
                return next(self.records)
            except StopIteration as exc:
                raise StopAsyncIteration from exc

    class Session:
        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc_value, traceback):
            return False

        async def run(self, query, **kwargs):
            assert query == _RESOLVE_DECLARED_GRAPH_ENTITIES
            return Result()

    class Driver:
        def session(self, *, database):
            return Session()

    client = Neo4jClient(Settings())

    async def get_driver():
        return Driver()

    monkeypatch.setattr(client, "_get_driver", get_driver)
    result = await client.declared_graph_query(
        kb_id="101", source_namespace="points-prd", query="订单查询改了怎么办",
        max_hops=1, node_limit=20, edge_limit=20, path_limit=10, evidence_limit=10, allowed_relations=[],
        analysis_goal="impact_range",
    )

    assert result["selected_entity"] is None
    assert [item["external_id"] for item in result["candidates"]] == ["story-1", "story-2"]
    assert result["unresolved_terms"] == ["订单查询改了怎么办"]



@pytest.mark.anyio
async def test_declared_route_skips_evidence_query_when_not_requested(monkeypatch) -> None:
    class Settings:
        class Pipeline:
            enable_relationship_expansion = True
            enable_graph_rag = True

        class Neo4j:
            enabled = True

        pipeline = Pipeline()
        neo4j = Neo4j()

    class Client:
        def __init__(self, settings):
            assert settings.enabled is True

        async def declared_graph_query(self, **kwargs):
            assert kwargs["analysis_goal"] == "general_qa"
            assert kwargs["evidence_limit"] == 0
            return {
                "candidates": [], "selected_entity": None, "unresolved_terms": ["story-1"],
                "nodes": [], "edges": [], "paths": [], "evidence": [], "graph_text": "", "truncated": False,
            }

    monkeypatch.setattr("app.core.config.load_settings", lambda: Settings())
    monkeypatch.setattr("app.infra.neo4j_client.Neo4jClient", Client)

    response = await declared_graph_query(request(need_evidence=False))

    assert response.evidence == []
    assert response.unresolved_terms == ["story-1"]


def test_declared_graph_query_marks_no_path_without_treating_it_as_failure(monkeypatch) -> None:
    class Settings:
        class Pipeline:
            enable_relationship_expansion = True
            enable_graph_rag = True

        class Neo4j:
            enabled = True

        pipeline = Pipeline()
        neo4j = Neo4j()

    class Client:
        def __init__(self, settings):
            assert settings.enabled is True

        async def declared_graph_query(self, **kwargs):
            assert kwargs["kb_id"] == "101"
            assert kwargs["source_namespace"] == "points-prd"
            assert kwargs["analysis_goal"] == "general_qa"
            return {
                "candidates": [{"external_id": "story-1", "match_method": "external_id_exact"}],
                "selected_entity": {"external_id": "story-1"},
                "unresolved_terms": [],
                "nodes": [], "edges": [], "paths": [], "evidence": [], "truncated": False,
            }

    monkeypatch.setattr("app.core.config.load_settings", lambda: Settings())
    monkeypatch.setattr("app.infra.neo4j_client.Neo4jClient", Client)

    response = asyncio.run(declared_graph_query(request()))

    assert response.errors == []
    assert response.warnings == ["未发现与所选实体存在的声明式关系路径。"]


@pytest.mark.anyio
async def test_declared_route_accepts_deprecated_scope_without_forwarding_it(monkeypatch) -> None:
    class Settings:
        class Pipeline:
            enable_relationship_expansion = True
            enable_graph_rag = True

        class Neo4j:
            enabled = True

        pipeline = Pipeline()
        neo4j = Neo4j()

    class Client:
        def __init__(self, settings):
            pass

        async def declared_graph_query(self, **kwargs):
            assert "scope" not in kwargs
            assert kwargs["analysis_goal"] == "related_history"
            return {
                "candidates": [], "selected_entity": None, "unresolved_terms": ["story-1"],
                "nodes": [], "edges": [], "paths": [], "evidence": [], "graph_text": "", "truncated": False,
            }

    monkeypatch.setattr("app.core.config.load_settings", lambda: Settings())
    monkeypatch.setattr("app.infra.neo4j_client.Neo4jClient", Client)

    response = await declared_graph_query(request(scope="related_history"))

    assert response.unresolved_terms == ["story-1"]


def test_declared_graph_query_propagates_processing_failure_as_503(monkeypatch) -> None:
    class Settings:
        class Pipeline:
            enable_relationship_expansion = True
            enable_graph_rag = True

        class Neo4j:
            enabled = True

        pipeline = Pipeline()
        neo4j = Neo4j()

    class Client:
        def __init__(self, settings):
            pass

        async def declared_graph_query(self, **kwargs):
            raise RuntimeError("neo4j unavailable")

    monkeypatch.setattr("app.core.config.load_settings", lambda: Settings())
    monkeypatch.setattr("app.infra.neo4j_client.Neo4jClient", Client)

    error = pytest.raises(HTTPException, lambda: asyncio.run(declared_graph_query(request())))
    assert error.value.status_code == 503
    assert error.value.detail == "declared graph query processing failed"
