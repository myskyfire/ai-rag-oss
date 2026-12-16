import asyncio

from app.api.internal.routes import (
    reanchor_relationship_source,
    relationship_expand,
    validate_relationship_source,
)
from app.api.internal.schemas import (
    RelationshipExpandRequest,
    RelationshipManifestRequest,
    RelationshipReanchorRequest,
)



def manifest() -> dict:
    return {
        "schemaVersion": "1.0",
        "kbId": "kb-1",
        "sourceNamespace": "points-prd",
        "sourceRef": "points-prd:kb-1:graph:v1",
        "version": "1",
        "entities": [
            {
                "externalId": "story-1",
                "externalType": "story",
                "name": "领取任务",
                "sourceRef": "points-prd:kb-1:story-1",
            }
        ],
        "relations": [],
    }


def test_relationship_manifest_validation_returns_plan_without_writing() -> None:
    request = RelationshipManifestRequest.model_validate(
        {"manifest": manifest(), "allowed_entity_types": ["story"]}
    )

    response = asyncio.run(validate_relationship_source(request))

    assert response.accepted is True
    assert response.dry_run is True
    assert response.entity_count == 1


def test_relationship_manifest_validation_returns_controlled_error() -> None:
    bad = manifest()
    bad["entities"][0]["externalType"] = "page"
    request = RelationshipManifestRequest.model_validate(
        {"manifest": bad, "allowed_entity_types": ["story"]}
    )

    response = asyncio.run(validate_relationship_source(request))

    assert response.accepted is False
    assert "entity type is not allowed" in response.errors[0]


def test_reanchor_returns_controlled_disabled_response(monkeypatch) -> None:
    class Settings:
        class Pipeline:
            enable_relationship_expansion = False
            enable_graph_rag = True
            relationship_sync_batch_size = 100

        class Neo4j:
            enabled = True

        pipeline = Pipeline()
        neo4j = Neo4j()

    class Worker:
        pass

    monkeypatch.setattr("app.api.internal.routes._relationship_worker", lambda: (Settings(), Worker()))
    request = RelationshipReanchorRequest.model_validate({"manifest": manifest()})

    response = asyncio.run(reanchor_relationship_source(request))

    assert response.accepted is False
    assert response.kb_id == "kb-1"
    assert response.errors == ["relationship expansion is disabled"]


def test_reanchor_only_invokes_worker_reanchor(monkeypatch) -> None:
    class Settings:
        class Pipeline:
            enable_relationship_expansion = True
            enable_graph_rag = True
            relationship_sync_batch_size = 100

        class Neo4j:
            enabled = True

        pipeline = Pipeline()
        neo4j = Neo4j()

    class Worker:
        def validate(self, relationship_manifest, **kwargs):
            assert relationship_manifest.kb_id == "kb-1"
            return "validated-plan"

        async def reanchor(self, plan):
            assert plan == "validated-plan"
            return {
                "accepted": True,
                "kb_id": "kb-1",
                "source_namespace": "points-prd",
                "source_ref": "points-prd:kb-1:graph:v1",
                "version": "1",
                "anchor_candidates": 1,
                "anchored_entities": 1,
                "unanchored_entities": 0,
            }

    monkeypatch.setattr("app.api.internal.routes._relationship_worker", lambda: (Settings(), Worker()))
    request = RelationshipReanchorRequest.model_validate({"manifest": manifest()})

    response = asyncio.run(reanchor_relationship_source(request))

    assert response.accepted is True
    assert response.anchored_entities == 1
    assert response.written_entities == 0
    assert response.written_relations == 0


def test_relationship_expand_is_empty_when_feature_is_disabled(monkeypatch) -> None:
    class Settings:
        class Pipeline:
            enable_relationship_expansion = False
            enable_graph_rag = True
            relationship_max_hops = 2
            relationship_neighbor_limit = 50
            relationship_chunk_limit = 50

        class Neo4j:
            enabled = True

        pipeline = Pipeline()
        neo4j = Neo4j()

    monkeypatch.setattr("app.core.config.load_settings", lambda: Settings())
    response = asyncio.run(
        relationship_expand(
            RelationshipExpandRequest.model_validate(
                {
                    "kb_ids": ["kb-1"],
                    "source_namespace": "points-prd",
                    "anchor_entity_ids": ["story-1"],
                }
            )
        )
    )

    assert response.candidates == []
    assert response.truncated is False
