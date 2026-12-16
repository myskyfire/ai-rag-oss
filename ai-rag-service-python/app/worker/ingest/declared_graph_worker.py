"""声明式关系图同步：校验通用 manifest 并将其写入 Neo4j。

该 worker 只处理结构化来源已声明的实体、关系和正文证据引用；不会替代
GraphExtractWorker，也不会写入 Qdrant、OpenSearch 或正文数据。
"""

from __future__ import annotations

from collections import Counter
from dataclasses import dataclass
from typing import TYPE_CHECKING

from app.api.internal.schemas import RelationshipManifest

if TYPE_CHECKING:
    from app.infra.neo4j_client import Neo4jClient


class DeclaredGraphValidationError(ValueError):
    """manifest 未满足声明图同步契约。"""


@dataclass(frozen=True)
class DeclaredGraphSyncPlan:
    """已校验和规范化的单来源同步计划。"""

    kb_id: str
    source_namespace: str
    source_ref: str
    version: str
    entities: list[dict]
    relations: list[dict]
    anchors: list[dict]
    relation_counts: dict[str, int]


class DeclaredGraphWorker:
    """通用声明关系同步 worker，不包含任何特定业务领域类型。"""

    def __init__(
        self,
        neo4j_client: "Neo4jClient",
        *,
        entity_limit: int = 1000,
        relation_limit: int = 5000,
        batch_size: int = 200,
    ) -> None:
        self._neo4j = neo4j_client
        self._entity_limit = entity_limit
        self._relation_limit = relation_limit
        self._batch_size = batch_size

    def validate(
        self,
        manifest: RelationshipManifest,
        *,
        allowed_entity_types: set[str] | None = None,
        allowed_relation_types: set[str] | None = None,
    ) -> DeclaredGraphSyncPlan:
        """校验端点、来源白名单、批次边界并生成固定形状的写入计划。"""
        if len(manifest.entities) > self._entity_limit:
            raise DeclaredGraphValidationError(
                f"entity count exceeds limit: {self._entity_limit}"
            )
        if len(manifest.relations) > self._relation_limit:
            raise DeclaredGraphValidationError(
                f"relation count exceeds limit: {self._relation_limit}"
            )

        entity_by_id: dict[str, object] = {}
        external_types: dict[str, str] = {}
        entity_rows: list[dict] = []
        anchors: list[dict] = []
        for entity in manifest.entities:
            if entity.external_id in entity_by_id:
                raise DeclaredGraphValidationError(
                    f"duplicate externalId: {entity.external_id}"
                )
            if allowed_entity_types is not None and entity.external_type not in allowed_entity_types:
                raise DeclaredGraphValidationError(
                    f"entity type is not allowed: {entity.external_type}"
                )
            entity_by_id[entity.external_id] = entity
            external_types[entity.external_id] = entity.external_type
            entity_rows.append(
                {
                    "kb_id": manifest.kb_id,
                    "source_namespace": manifest.source_namespace,
                    "sync_source_ref": manifest.source_ref,
                    "external_id": entity.external_id,
                    "external_type": entity.external_type,
                    "name": entity.name,
                    "description": entity.description or "",
                    "status": entity.status or "",
                    "version": entity.version or manifest.version,
                    "content_hash": entity.content_hash or "",
                    "source_ref": entity.source_ref or "",
                }
            )
            if entity.source_ref:
                anchors.append(
                    {
                        "kb_id": manifest.kb_id,
                        "source_namespace": manifest.source_namespace,
                        "external_id": entity.external_id,
                        "external_type": entity.external_type,
                        "source_ref": entity.source_ref,
                        "evidence_ref": entity.source_ref,
                    }
                )

        relation_rows: list[dict] = []
        relation_counts: Counter[str] = Counter()
        for relation in manifest.relations:
            if relation.from_external_id not in entity_by_id:
                raise DeclaredGraphValidationError(
                    f"relation source does not exist: {relation.from_external_id}"
                )
            if relation.to_external_id not in entity_by_id:
                raise DeclaredGraphValidationError(
                    f"relation target does not exist: {relation.to_external_id}"
                )
            if allowed_relation_types is not None and relation.relation not in allowed_relation_types:
                raise DeclaredGraphValidationError(
                    f"relation type is not allowed: {relation.relation}"
                )
            relation_counts[relation.relation] += 1
            relation_rows.append(
                {
                    "kb_id": manifest.kb_id,
                    "source_namespace": manifest.source_namespace,
                    "sync_source_ref": manifest.source_ref,
                    "from_external_id": relation.from_external_id,
                    "from_external_type": external_types[relation.from_external_id],
                    "to_external_id": relation.to_external_id,
                    "to_external_type": external_types[relation.to_external_id],
                    "relation": relation.relation,
                    "impact_direction": relation.impact_direction,
                    "source_ref": relation.source_ref or manifest.source_ref,
                    "evidence_ref": relation.evidence_ref or "",
                    "evidence": relation.evidence or "",
                    "version": relation.version or manifest.version,
                }
            )

        return DeclaredGraphSyncPlan(
            kb_id=manifest.kb_id,
            source_namespace=manifest.source_namespace,
            source_ref=manifest.source_ref,
            version=manifest.version,
            entities=entity_rows,
            relations=relation_rows,
            anchors=anchors,
            relation_counts=dict(sorted(relation_counts.items())),
        )

    async def sync(self, plan: DeclaredGraphSyncPlan, *, dry_run: bool = False) -> dict:
        """执行来源范围的 replace-sync；dry-run 只返回计划统计。"""
        if dry_run:
            return self._report(plan, dry_run=True)

        # 先清除同一来源范围内的旧关系与失效实体，再写入新快照。该范围不
        # 包含 inferred 数据、其他 namespace、Chunk、Document 或检索索引。
        reconciliation = await self._neo4j.reconcile_declared_source(
            kb_id=plan.kb_id,
            source_namespace=plan.source_namespace,
            sync_source_ref=plan.source_ref,
            external_ids=[row["external_id"] for row in plan.entities],
        )
        written_entities = await self._write_batched(
            plan.entities, self._neo4j.upsert_declared_entities
        )
        written_relations = await self._write_batched(
            plan.relations, self._neo4j.upsert_declared_relations
        )
        anchored = await self._write_batched(
            plan.anchors, self._neo4j.link_declared_entities_to_chunks
        )
        report = self._report(plan, dry_run=False)
        report.update(
            {
                "written_entities": written_entities,
                "written_relations": written_relations,
                "anchored_entities": anchored,
                "unanchored_entities": max(0, len(plan.anchors) - anchored),
                **reconciliation,
            }
        )
        return report

    async def reanchor(self, plan: DeclaredGraphSyncPlan) -> dict:
        """按批重建当前声明实体至既有 Chunk 的锚点。

        仅处理带稳定 source_ref 的 anchor 候选，不执行实体或关系 reconciliation。尚未生成匹配
        Chunk 时以 ``unanchored_entities`` 受控报告；该结果不能被解释为完整来源同步。
        """
        anchored = await self._write_batched(
            plan.anchors, self._neo4j.reanchor_declared_entities_to_chunks
        )
        report = self._report(plan, dry_run=False)
        report.update(
            {
                "anchored_entities": anchored,
                "unanchored_entities": max(0, len(plan.anchors) - anchored),
            }
        )
        return report

    async def _write_batched(self, rows: list[dict], writer) -> int:
        """按受限批次调用图写入器，避免单次 manifest 超出 Neo4j 参数负载。"""
        total = 0
        for start in range(0, len(rows), self._batch_size):
            total += await writer(rows[start : start + self._batch_size])
        return total

    @staticmethod
    def _report(plan: DeclaredGraphSyncPlan, *, dry_run: bool) -> dict:
        return {
            "accepted": True,
            "dry_run": dry_run,
            "kb_id": plan.kb_id,
            "source_namespace": plan.source_namespace,
            "source_ref": plan.source_ref,
            "version": plan.version,
            "entity_count": len(plan.entities),
            "relation_count": len(plan.relations),
            "relation_counts": plan.relation_counts,
            "anchor_candidates": len(plan.anchors),
            "written_entities": 0,
            "written_relations": 0,
            "anchored_entities": 0,
            "unanchored_entities": len(plan.anchors),
            "deleted_relations": 0,
            "deleted_entities": 0,
            "errors": [],
        }
