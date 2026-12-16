from __future__ import annotations

from app.api.internal.schemas import GraphFullGraphRequest, GraphStatsRequest
from app.infra.neo4j_client import (
    _DECLARED_GRAPH_STATS,
    _FULL_GRAPH_DECLARED,
    _FULL_GRAPH_INFERRED,
    _LOOKUP_DECLARED_ENTITY_NAMES,
)


def test_graph_source_filters_default_to_existing_inferred_graph() -> None:
    assert GraphFullGraphRequest(kb_id="kb-1").source_kind == "inferred"
    assert GraphStatsRequest(kb_id="kb-1").source_kind == "inferred"


def test_graph_source_filters_bound_declared_namespace() -> None:
    request = GraphFullGraphRequest(
        kb_id="kb-1", source_kind="declared", source_namespace="points-prd"
    )

    assert request.source_namespace == "points-prd"
    assert "DeclaredEntity" in _FULL_GRAPH_DECLARED
    assert "source_namespace" in _FULL_GRAPH_DECLARED
    assert "source_kind: 'declared'" in _FULL_GRAPH_DECLARED


def test_declared_name_lookup_is_scoped_and_unambiguous() -> None:
    assert "MATCH (e:DeclaredEntity" in _LOOKUP_DECLARED_ENTITY_NAMES
    assert "kb_id: $kb_id" in _LOOKUP_DECLARED_ENTITY_NAMES
    assert "source_namespace: $source_namespace" in _LOOKUP_DECLARED_ENTITY_NAMES
    assert "e.external_id IN $external_ids" in _LOOKUP_DECLARED_ENTITY_NAMES
    assert "size(names) = 1" in _LOOKUP_DECLARED_ENTITY_NAMES
    assert "MATCH (e:Entity" not in _LOOKUP_DECLARED_ENTITY_NAMES

def test_graph_export_keeps_inferred_and_declared_semantics_separate() -> None:
    assert "MATCH (e:Entity" in _FULL_GRAPH_INFERRED
    assert "'inferred' AS source_kind" in _FULL_GRAPH_INFERRED
    assert "coalesce(r.relation, type(r))" in _FULL_GRAPH_INFERRED
    assert "MATCH (e:DeclaredEntity" in _DECLARED_GRAPH_STATS
    assert "r.relation" in _DECLARED_GRAPH_STATS
