from __future__ import annotations

import pytest
from pydantic import ValidationError

from app.api.internal.schemas import RelationshipManifest
from app.worker.ingest.declared_graph_worker import (
    DeclaredGraphValidationError,
    DeclaredGraphWorker,
)


class FakeNeo4jClient:
    def __init__(self) -> None:
        self.entities: list[dict] = []
        self.relations: list[dict] = []
        self.links: list[dict] = []
        self.reconciliation: dict | None = None

    async def reconcile_declared_source(self, **kwargs) -> dict:
        self.reconciliation = kwargs
        return {"deleted_relations": 2, "deleted_entities": 1}

    async def upsert_declared_entities(self, rows: list[dict]) -> int:
        self.entities.extend(rows)
        return len(rows)

    async def upsert_declared_relations(self, rows: list[dict]) -> int:
        self.relations.extend(rows)
        return len(rows)

    async def link_declared_entities_to_chunks(self, rows: list[dict]) -> int:
        self.links.extend(rows)
        return len(rows)

    async def reanchor_declared_entities_to_chunks(self, rows: list[dict]) -> int:
        self.links.extend(rows)
        return len(rows)


def manifest_data() -> dict:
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
            },
            {
                "externalId": "story-2",
                "externalType": "story",
                "name": "获得积分",
                "sourceRef": "points-prd:kb-1:story-2",
            },
        ],
        "relations": [
            {
                "fromExternalId": "story-2",
                "toExternalId": "story-1",
                "relation": "dependsOn",
                "evidenceRef": "points-prd:kb-1:story-2",
            }
        ],
    }


def test_manifest_preserves_camel_case_contract() -> None:
    manifest = RelationshipManifest.model_validate(manifest_data())

    assert manifest.kb_id == "kb-1"
    assert manifest.entities[0].external_id == "story-1"
    assert manifest.relations[0].from_external_id == "story-2"


def test_manifest_enforces_schema_bounds() -> None:
    data = manifest_data()
    data["sourceNamespace"] = "x" * 65

    with pytest.raises(ValidationError):
        RelationshipManifest.model_validate(data)


def test_worker_rejects_unknown_relation_endpoint() -> None:
    data = manifest_data()
    data["relations"][0]["toExternalId"] = "missing"
    worker = DeclaredGraphWorker(FakeNeo4jClient())

    with pytest.raises(DeclaredGraphValidationError, match="relation target"):
        worker.validate(RelationshipManifest.model_validate(data))


def test_worker_rejects_disallowed_types() -> None:
    worker = DeclaredGraphWorker(FakeNeo4jClient())

    with pytest.raises(DeclaredGraphValidationError, match="entity type is not allowed"):
        worker.validate(
            RelationshipManifest.model_validate(manifest_data()),
            allowed_entity_types={"service"},
        )


@pytest.mark.anyio
async def test_worker_dry_run_never_writes_graph() -> None:
    client = FakeNeo4jClient()
    worker = DeclaredGraphWorker(client)
    plan = worker.validate(RelationshipManifest.model_validate(manifest_data()))

    report = await worker.sync(plan, dry_run=True)

    assert report["accepted"] is True
    assert report["entity_count"] == 2
    assert report["relation_count"] == 1
    assert report["relation_counts"] == {"dependsOn": 1}
    assert client.reconciliation is None
    assert client.entities == []


@pytest.mark.anyio
async def test_worker_sync_is_source_scoped_and_preserves_identity() -> None:
    client = FakeNeo4jClient()
    worker = DeclaredGraphWorker(client, batch_size=1)
    plan = worker.validate(RelationshipManifest.model_validate(manifest_data()))

    report = await worker.sync(plan)

    assert client.reconciliation == {
        "kb_id": "kb-1",
        "source_namespace": "points-prd",
        "sync_source_ref": "points-prd:kb-1:graph:v1",
        "external_ids": ["story-1", "story-2"],
    }
    assert report["written_entities"] == 2
    assert report["written_relations"] == 1
    assert report["anchored_entities"] == 2
    assert report["deleted_relations"] == 2
    assert client.relations[0]["relation"] == "dependsOn"
    assert client.relations[0]["from_external_type"] == "story"
    assert client.relations[0]["impact_direction"] == "both"


@pytest.mark.anyio
async def test_worker_reanchor_replaces_only_chunk_links() -> None:
    client = FakeNeo4jClient()
    worker = DeclaredGraphWorker(client, batch_size=1)
    plan = worker.validate(RelationshipManifest.model_validate(manifest_data()))

    report = await worker.reanchor(plan)

    assert report["accepted"] is True
    assert report["written_entities"] == 0
    assert report["written_relations"] == 0
    assert report["deleted_entities"] == 0
    assert report["deleted_relations"] == 0
    assert report["anchored_entities"] == 2
    assert client.reconciliation is None
    assert client.entities == []
    assert client.relations == []
    assert len(client.links) == 2
