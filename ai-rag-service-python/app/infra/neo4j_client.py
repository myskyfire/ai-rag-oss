"""
Neo4j 图数据库客户端（GraphRAG 知识图谱存储与检索）。

设计依据：
- RAG能力矩阵与分期落地清单.md §22 Graph RAG — 知识图谱构建与检索
- 实体类型：Service, API, Database, Middleware, ConfigItem, Product, Feature,
  Version, Pipeline, UpstreamSystem, DownstreamSystem
- 关系类型：CALLS, DEPENDS_ON, CONTAINS, UPSTREAM_OF, DOWNSTREAM_OF,
  ASSOCIATED_WITH, BELONGS_TO

数据模型：
  (:Entity {name, type, description, kb_id})
  (:Chunk {chunk_id, text, kb_id, item_id})
  (:Document {item_id, title, kb_id})
  (:Entity)-[:MENTIONED_IN {confidence}]->(:Chunk)
  (:Entity)-[:RELATES_TO {relation, confidence, evidence}]->(:Entity)
  (:Chunk)-[:BELONGS_TO]->(:Document)
"""

import logging
from typing import TYPE_CHECKING

from app.core.config import Neo4jSettings

if TYPE_CHECKING:
    from app.infra.model_clients import EmbeddingClient
    from app.infra.vector_store import VectorStore

logger = logging.getLogger(__name__)

# ── Cypher 模板 ───────────────────────────────────────────────────────────

_CREATE_CONSTRAINTS = [
    "CREATE CONSTRAINT entity_name_type_kb IF NOT EXISTS "
    "FOR (e:Entity) REQUIRE (e.name, e.type, e.kb_id) IS UNIQUE",
    "CREATE CONSTRAINT declared_entity_identity IF NOT EXISTS "
    "FOR (e:DeclaredEntity) REQUIRE "
    "(e.kb_id, e.source_namespace, e.external_id, e.external_type) IS UNIQUE",
    "CREATE CONSTRAINT chunk_id_unique IF NOT EXISTS "
    "FOR (c:Chunk) REQUIRE c.chunk_id IS UNIQUE",
    "CREATE CONSTRAINT doc_item_kb IF NOT EXISTS "
    "FOR (d:Document) REQUIRE (d.item_id, d.kb_id) IS UNIQUE",
]

_CREATE_INDEXES = [
    "CREATE INDEX entity_type_idx IF NOT EXISTS FOR (e:Entity) ON (e.type)",
    "CREATE INDEX entity_name_idx IF NOT EXISTS FOR (e:Entity) ON (e.name)",
    "CREATE INDEX declared_entity_source_ref_idx IF NOT EXISTS "
    "FOR (e:DeclaredEntity) ON (e.kb_id, e.source_namespace, e.source_ref)",
    "CREATE INDEX chunk_kb_idx IF NOT EXISTS FOR (c:Chunk) ON (c.kb_id)",
    "CREATE INDEX chunk_item_idx IF NOT EXISTS FOR (c:Chunk) ON (c.item_id)",
]

# Neo4j 全文索引 — 使用 cjk 分析器支持中/日/韩文 n-gram 匹配
_CREATE_FULLTEXT_INDEX = (
    "CREATE FULLTEXT INDEX entityNameFt IF NOT EXISTS "
    "FOR (e:Entity) ON EACH [e.name] "
    "OPTIONS {indexConfig: {`fulltext.analyzer`: 'cjk'}}"
)

# 批量 upsert 实体（UNWIND + MERGE）
_UPSERT_ENTITIES = """
UNWIND $entities AS ent
MERGE (e:Entity {name: ent.name, type: ent.type, kb_id: ent.kb_id})
ON CREATE SET e.description = ent.description, e.created_at = timestamp()
ON MATCH SET e.description = ent.description, e.updated_at = timestamp()
RETURN e.name, e.type, e.kb_id
"""

# 批量 upsert 实体间关系
_UPSERT_RELATIONS = """
UNWIND $relations AS rel
MATCH (src:Entity {name: rel.from_name, type: rel.from_type, kb_id: rel.kb_id})
MATCH (dst:Entity {name: rel.to_name, type: rel.to_type, kb_id: rel.kb_id})
MERGE (src)-[r:RELATES_TO {relation: rel.relation}]->(dst)
ON CREATE SET r.confidence = rel.confidence, r.evidence = rel.evidence, r.created_at = timestamp()
ON MATCH SET r.confidence = rel.confidence, r.evidence = rel.evidence, r.updated_at = timestamp()
RETURN src.name, type(r), dst.name
"""

# 声明式实体使用独立 DeclaredEntity 标签，避免与历史自动抽取 Entity 的
# (name, type, kb_id) 唯一性约束发生身份冲突。
_UPSERT_DECLARED_ENTITIES = """
UNWIND $entities AS ent
MERGE (e:DeclaredEntity {
    kb_id: ent.kb_id,
    source_namespace: ent.source_namespace,
    external_id: ent.external_id,
    external_type: ent.external_type
})
ON CREATE SET e.created_at = timestamp()
SET e.name = ent.name,
    e.type = ent.external_type,
    e.description = ent.description,
    e.status = ent.status,
    e.version = ent.version,
    e.content_hash = ent.content_hash,
    e.source_ref = ent.source_ref,
    e.sync_source_ref = ent.sync_source_ref,
    e.source_kind = 'declared',
    e.updated_at = timestamp()
RETURN e.external_id AS external_id
"""

# 从单一、已同步的声明来源中解析稳定外部 ID 的展示名称。查询严格限制
# kb / namespace / candidate IDs；同一 external_id 出现多个不同名称时不返回，调用方
# 必须保留自动抽取的原值，不能猜测或跨来源合并。
_LOOKUP_DECLARED_ENTITY_NAMES = """
MATCH (e:DeclaredEntity {
    kb_id: $kb_id,
    source_namespace: $source_namespace
})
WHERE e.external_id IN $external_ids
  AND e.name IS NOT NULL
  AND trim(e.name) <> ''
WITH e.external_id AS external_id, collect(DISTINCT trim(e.name)) AS names
WHERE size(names) = 1
RETURN external_id, names[0] AS name
"""

_UPSERT_DECLARED_RELATIONS = """
UNWIND $relations AS rel
MATCH (src:DeclaredEntity {
    kb_id: rel.kb_id,
    source_namespace: rel.source_namespace,
    external_id: rel.from_external_id,
    external_type: rel.from_external_type
})
MATCH (dst:DeclaredEntity {
    kb_id: rel.kb_id,
    source_namespace: rel.source_namespace,
    external_id: rel.to_external_id,
    external_type: rel.to_external_type
})
MERGE (src)-[r:RELATES_TO {
    source_kind: 'declared',
    source_namespace: rel.source_namespace,
    sync_source_ref: rel.sync_source_ref,
    from_external_id: rel.from_external_id,
    to_external_id: rel.to_external_id,
    relation: rel.relation
}]->(dst)
ON CREATE SET r.created_at = timestamp()
SET r.source_ref = rel.source_ref,
    r.evidence_ref = rel.evidence_ref,
    r.evidence = rel.evidence,
    r.version = rel.version,
    r.confidence = 1.0,
    r.impact_direction = rel.impact_direction,
    r.updated_at = timestamp()
RETURN count(r) AS relation_count
"""

_DELETE_DECLARED_ENTITY_CHUNK_LINKS = """
UNWIND $links AS link
MATCH (e:DeclaredEntity {
    kb_id: link.kb_id,
    source_namespace: link.source_namespace,
    external_id: link.external_id,
    external_type: link.external_type
})-[m:MENTIONED_IN {
    source_kind: 'declared', source_namespace: link.source_namespace,
    source_ref: link.source_ref
}]->(:Chunk)
DELETE m
"""

_LINK_DECLARED_ENTITY_CHUNK = """
UNWIND $links AS link
MATCH (e:DeclaredEntity {
    kb_id: link.kb_id,
    source_namespace: link.source_namespace,
    external_id: link.external_id,
    external_type: link.external_type
})
MATCH (c:Chunk {kb_id: link.kb_id, source_ref: link.source_ref})
WITH e, head(collect(c)) AS c, link
WHERE c IS NOT NULL
MERGE (e)-[m:MENTIONED_IN {
    source_kind: 'declared', source_namespace: link.source_namespace,
    source_ref: link.source_ref
}]->(c)
ON CREATE SET m.created_at = timestamp()
SET m.evidence_ref = link.evidence_ref, m.updated_at = timestamp()
RETURN count(m) AS linked_count
"""

_DELETE_DECLARED_RELATIONS_FOR_SOURCE = """
MATCH (:DeclaredEntity {
    kb_id: $kb_id, source_namespace: $source_namespace
})-[r:RELATES_TO {
    source_kind: 'declared', sync_source_ref: $sync_source_ref
}]->(:Entity:DeclaredEntity {
    kb_id: $kb_id, source_namespace: $source_namespace
})
DELETE r
RETURN count(r) AS deleted_count
"""

_DELETE_STALE_DECLARED_ENTITIES = """
MATCH (e:DeclaredEntity {
    kb_id: $kb_id, source_namespace: $source_namespace,
    sync_source_ref: $sync_source_ref
})
WHERE NOT e.external_id IN $external_ids
DETACH DELETE e
RETURN count(e) AS deleted_count
"""

_DECLARED_RELATIONSHIP_EXPAND = """
MATCH (anchor:Entity:DeclaredEntity)
WHERE anchor.kb_id IN $kb_ids
  AND anchor.source_namespace = $source_namespace
  AND anchor.external_id IN $anchor_external_ids
CALL {
    WITH anchor
    MATCH path = (anchor)-[rels:RELATES_TO*1..2]-(target:Entity:DeclaredEntity)
    WHERE ALL(rel IN rels WHERE rel.source_kind = 'declared'
          AND rel.source_namespace = $source_namespace
          AND ($allowed_relations = [] OR rel.relation IN $allowed_relations))
      AND ALL(node IN nodes(path) WHERE node.kb_id IN $kb_ids
          AND node.source_namespace = $source_namespace)
      AND length(path) <= $max_hops
    RETURN path, target
    LIMIT $neighbor_limit
}
WITH anchor, path, target, relationships(path) AS rels
OPTIONAL MATCH (target)-[:MENTIONED_IN {source_kind: 'declared'}]->(c:Chunk)
WHERE c.kb_id IN $kb_ids
WITH anchor, target, rels, collect(DISTINCT {
    chunk_id: c.chunk_id, chunk_text: c.text, item_id: c.item_id, kb_id: c.kb_id
})[0..$chunk_limit] AS chunks
RETURN anchor.external_id AS anchor_external_id,
       anchor.name AS anchor_name,
       target.external_id AS target_external_id,
       target.name AS target_name,
       [rel IN rels | coalesce(rel.relation, type(rel))] AS relations,
       length(rels) AS hop,
       chunks
LIMIT $neighbor_limit
"""

# 声明图问答只使用以下固定只读模板。调用方不能提供 Cypher、标签、属性名、方向或可变长度表达式。
_RESOLVE_DECLARED_GRAPH_ENTITIES = """
MATCH (e:DeclaredEntity {kb_id: $kb_id, source_namespace: $source_namespace})
WITH e,
     CASE
       WHEN e.external_id = $query THEN 0
       WHEN toLower(trim(coalesce(e.name, ''))) = toLower($query) THEN 1
       WHEN trim(coalesce(e.name, '')) <> '' AND toLower($query) CONTAINS toLower(trim(e.name)) THEN 2
       WHEN toLower(coalesce(e.name, '')) CONTAINS toLower($query) THEN 3
       ELSE 4
     END AS rank
WHERE rank < 4
RETURN e.external_id AS external_id,
       e.external_type AS external_type,
       e.name AS name,
       e.status AS status,
       e.version AS version,
       e.source_ref AS source_ref,
       CASE rank
         WHEN 0 THEN 'external_id_exact'
         WHEN 1 THEN 'name_exact'
         WHEN 2 THEN 'name_in_query'
         ELSE 'name_contains'
       END AS match_method,
       CASE rank WHEN 2 THEN size(trim(coalesce(e.name, ''))) ELSE 0 END AS match_length
ORDER BY rank ASC, match_length DESC, coalesce(e.name, ''), e.external_id
LIMIT $candidate_limit
"""

_DECLARED_GRAPH_PATHS_1 = """
MATCH path = (anchor:DeclaredEntity {kb_id: $kb_id, source_namespace: $source_namespace, external_id: $anchor_external_id})
             -[rels:RELATES_TO*1..1]-(target:DeclaredEntity {kb_id: $kb_id, source_namespace: $source_namespace})
WHERE ALL(rel IN rels WHERE rel.source_kind = 'declared'
      AND rel.source_namespace = $source_namespace
      AND ($allowed_relations = [] OR rel.relation IN $allowed_relations))
RETURN [node IN nodes(path) | {
           external_id: node.external_id, external_type: node.external_type, name: node.name,
           status: node.status, version: node.version, source_ref: node.source_ref,
           source_kind: 'declared', source_namespace: node.source_namespace
       }] AS nodes,
       [rel IN rels | {
           from_external_id: startNode(rel).external_id, to_external_id: endNode(rel).external_id,
           relation: rel.relation, impact_direction: coalesce(rel.impact_direction, 'both'),
           source_kind: rel.source_kind, source_namespace: rel.source_namespace,
           version: rel.version, source_ref: rel.source_ref, evidence_ref: rel.evidence_ref
       }] AS edges
ORDER BY [node IN nodes(path) | node.external_id]
LIMIT $path_limit
"""

_DECLARED_GRAPH_PATHS_2 = _DECLARED_GRAPH_PATHS_1.replace("*1..1", "*1..2")
_DECLARED_GRAPH_PATHS_3 = _DECLARED_GRAPH_PATHS_1.replace("*1..1", "*1..3")

_DECLARED_GRAPH_EVIDENCE = """
MATCH (e:DeclaredEntity {kb_id: $kb_id, source_namespace: $source_namespace})
WHERE e.external_id IN $external_ids
OPTIONAL MATCH (e)-[:MENTIONED_IN {source_kind: 'declared', source_namespace: $source_namespace}]->(c:Chunk {kb_id: $kb_id})
OPTIONAL MATCH (c)-[:BELONGS_TO]->(d:Document {kb_id: $kb_id})
RETURN e.external_id AS external_id,
       e.status AS status,
       e.version AS version,
       CASE WHEN c IS NULL THEN false ELSE true END AS anchored,
       c.chunk_id AS chunk_id,
       c.item_id AS item_id,
       c.text AS snippet,
       c.source_ref AS source_ref,
       d.title AS title
ORDER BY e.external_id, c.chunk_id
LIMIT $evidence_limit
"""

# 自动抽取图问答使用独立的固定模板。候选解析不会调用全文或向量索引，
# 只有唯一精确/完整标题匹配才能成为图遍历锚点。
_RESOLVE_INFERRED_GRAPH_ENTITIES = """
MATCH (e:Entity {kb_id: $kb_id})
WITH e,
     CASE
       WHEN toLower(trim(coalesce(e.name, ''))) = toLower($query) THEN 0
       WHEN trim(coalesce(e.name, '')) <> '' AND toLower($query) CONTAINS toLower(trim(e.name)) THEN 1
       WHEN toLower(coalesce(e.name, '')) CONTAINS toLower($query) THEN 2
       ELSE 3
     END AS rank
WHERE rank < 3
RETURN e.name AS name,
       e.type AS entity_type,
       e.description AS description,
       CASE rank
         WHEN 0 THEN 'name_exact'
         WHEN 1 THEN 'name_in_query'
         ELSE 'name_contains'
       END AS match_method,
       CASE rank WHEN 1 THEN size(trim(coalesce(e.name, ''))) ELSE 0 END AS match_length
ORDER BY rank ASC, match_length DESC, coalesce(e.name, ''), coalesce(e.type, '')
LIMIT $candidate_limit
"""

_INFERRED_GRAPH_PATHS_1 = """
MATCH path = (anchor:Entity {kb_id: $kb_id, name: $anchor_name, type: $anchor_type})
             -[rels:RELATES_TO*1..1]-(target:Entity {kb_id: $kb_id})
WHERE ALL(node IN nodes(path) WHERE node.kb_id = $kb_id)
RETURN [node IN nodes(path) | {
           name: node.name, entity_type: node.type, description: node.description,
           source_kind: 'inferred'
       }] AS nodes,
       [rel IN rels | {
           from_name: startNode(rel).name, from_type: startNode(rel).type,
           to_name: endNode(rel).name, to_type: endNode(rel).type,
           relation: coalesce(rel.relation, type(rel)), source_kind: 'inferred'
       }] AS edges
ORDER BY [node IN nodes(path) | coalesce(node.name, '')], [node IN nodes(path) | coalesce(node.type, '')]
LIMIT $path_limit
"""
_INFERRED_GRAPH_PATHS_2 = _INFERRED_GRAPH_PATHS_1.replace("*1..1", "*1..2")
_INFERRED_GRAPH_PATHS_3 = _INFERRED_GRAPH_PATHS_1.replace("*1..1", "*1..3")

_INFERRED_GRAPH_EVIDENCE = """
UNWIND $entities AS entity
MATCH (e:Entity {kb_id: $kb_id, name: entity.name, type: entity.entity_type})
OPTIONAL MATCH (e)-[:MENTIONED_IN]->(c:Chunk {kb_id: $kb_id})
OPTIONAL MATCH (c)-[:BELONGS_TO]->(d:Document {kb_id: $kb_id})
RETURN e.name AS entity_name,
       e.type AS entity_type,
       CASE WHEN c IS NULL THEN false ELSE true END AS anchored,
       c.chunk_id AS chunk_id,
       c.item_id AS item_id,
       c.text AS snippet,
       c.source_ref AS source_ref,
       d.title AS title,
       'inferred' AS source_kind
ORDER BY e.name, e.type, c.chunk_id
LIMIT $evidence_limit
"""

# 将实体链接到分块 (Entity)-[:MENTIONED_IN]->(Chunk)
_LINK_ENTITY_CHUNK = """
UNWIND $links AS link
MATCH (e:Entity {name: link.entity_name, type: link.entity_type, kb_id: link.kb_id})
MERGE (c:Chunk {chunk_id: link.chunk_id})
ON CREATE SET c.text = link.chunk_text, c.kb_id = link.kb_id, c.item_id = link.item_id
SET c.source_ref = CASE
    WHEN link.source_ref IS NOT NULL AND trim(link.source_ref) <> '' THEN link.source_ref
    ELSE c.source_ref
END
MERGE (e)-[m:MENTIONED_IN]->(c)
ON CREATE SET m.confidence = link.confidence, m.created_at = timestamp()
ON MATCH SET m.confidence = link.confidence, m.updated_at = timestamp()
RETURN count(*) AS linked_count
"""

# 分块归属文档 (Chunk)-[:BELONGS_TO]->(Document)
_LINK_CHUNK_DOC = """
UNWIND $docs AS doc
MERGE (d:Document {item_id: doc.item_id, kb_id: doc.kb_id})
ON CREATE SET d.title = doc.title, d.created_at = timestamp()
ON MATCH SET d.title = doc.title, d.updated_at = timestamp()
WITH doc, d
MATCH (c:Chunk {chunk_id: doc.chunk_id})
MERGE (c)-[:BELONGS_TO]->(d)
RETURN count(*) AS linked_count
"""

# 按实体名查找关联分块（GraphRAG 实体锚定检索）— 精确匹配
_SEARCH_ENTITY_CHUNKS = """
MATCH (e:Entity)-[:MENTIONED_IN]->(c:Chunk)
WHERE e.kb_id IN $kb_ids AND e.name IN $entity_names
RETURN c.chunk_id AS chunk_id, c.text AS chunk_text, c.item_id AS item_id,
       c.kb_id AS kb_id, e.name AS entity_name, e.type AS entity_type,
       1.0 AS match_score
LIMIT $limit
"""

# 全文索引模糊匹配实体 → 分块检索（两级回退策略的第二级）
_SEARCH_ENTITY_CHUNKS_FUZZY = """
CALL db.index.fulltext.queryNodes('entityNameFt', $query_string)
YIELD node AS e, score
WHERE e.kb_id IN $kb_ids
WITH e, score
ORDER BY score DESC
LIMIT $entity_limit
MATCH (e)-[:MENTIONED_IN]->(c:Chunk)
RETURN c.chunk_id AS chunk_id, c.text AS chunk_text, c.item_id AS item_id,
       c.kb_id AS kb_id, e.name AS entity_name, e.type AS entity_type,
       score AS match_score
LIMIT $limit
"""

# 向量回退第三级：用向量检索找到的实体名再精确匹配回 Neo4j
_SEARCH_ENTITY_CHUNKS_BY_NAME = """
MATCH (e:Entity)-[:MENTIONED_IN]->(c:Chunk)
WHERE e.kb_id IN $kb_ids AND e.name IN $entity_names
RETURN c.chunk_id AS chunk_id, c.text AS chunk_text, c.item_id AS item_id,
       c.kb_id AS kb_id, e.name AS entity_name, e.type AS entity_type,
       1.0 AS match_score
LIMIT $limit
"""

# 按实体名做 1-hop 邻居扩展
_EXPAND_1_HOP = """
MATCH (e:Entity {name: $entity_name, kb_id: $kb_id})
OPTIONAL MATCH (e)-[r:RELATES_TO]-(neighbor:Entity)
WHERE neighbor.kb_id = $kb_id
RETURN e.name AS source_entity, e.type AS source_type,
       coalesce(r.relation, type(r)) AS relation, neighbor.name AS neighbor_name,
       neighbor.type AS neighbor_type, neighbor.description AS neighbor_description
"""

# 按实体名做 2-hop 邻居扩展（含中间节点）
_EXPAND_2_HOP = """
MATCH (e:Entity {name: $entity_name, kb_id: $kb_id})
OPTIONAL MATCH (e)-[r1:RELATES_TO]-(mid:Entity)-[r2:RELATES_TO]-(neighbor:Entity)
WHERE mid.kb_id = $kb_id AND neighbor.kb_id = $kb_id
RETURN e.name AS source_entity, e.type AS source_type,
       coalesce(r1.relation, type(r1)) AS hop1_relation, mid.name AS mid_entity, mid.type AS mid_type,
       coalesce(r2.relation, type(r2)) AS hop2_relation, neighbor.name AS neighbor_name,
       neighbor.type AS neighbor_type, neighbor.description AS neighbor_description
"""

# 扩展后的实体再去检索关联分块
_EXPANDED_ENTITY_CHUNKS = """
MATCH (e:Entity)-[:MENTIONED_IN]->(c:Chunk)
WHERE e.kb_id IN $kb_ids AND e.name IN $entity_names
RETURN c.chunk_id AS chunk_id, c.text AS chunk_text, c.item_id AS item_id,
       c.kb_id AS kb_id, e.name AS entity_name, e.type AS entity_type,
       c.kb_id AS kb_id
ORDER BY c.chunk_id
LIMIT $limit
"""

# 多起点 N-hop 局部子图：返回子图内的关系边（去重）
_SUBRAPH_EDGES = """
UNWIND $entity_names AS start_name
MATCH (s:Entity {kb_id: $kb_id, name: start_name})
OPTIONAL MATCH p = (s)-[r:RELATES_TO*1..$hops]-(n:Entity)
WHERE all(x IN nodes(p) WHERE x.kb_id = $kb_id)
WITH p
UNWIND relationships(p) AS rel
RETURN DISTINCT
  startNode(rel).name AS from_name, startNode(rel).type AS from_type,
  endNode(rel).name AS to_name, endNode(rel).type AS to_type,
  coalesce(rel.relation, type(rel)) AS relation
"""

# 清理指定 document 的图数据，返回删除的分块数与孤儿实体（供同步清理实体向量）
_DELETE_BY_ITEM_ID = """
MATCH (d:Document {item_id: $item_id})
OPTIONAL MATCH (d)<-[:BELONGS_TO]-(c:Chunk)
OPTIONAL MATCH (c)<-[m:MENTIONED_IN]-(e:Entity)
WITH collect(DISTINCT d) AS docs,
     collect(DISTINCT c) AS chunks,
     collect(DISTINCT e) AS candidates
WITH docs, chunks, candidates, size(chunks) AS deleted_chunks
FOREACH (c IN chunks | DETACH DELETE c)
WITH docs, deleted_chunks,
     [e IN candidates WHERE e IS NOT NULL AND NOT EXISTS { (e)-[:MENTIONED_IN]->(:Chunk) } | e] AS orphans,
     [e IN candidates WHERE e IS NOT NULL AND NOT EXISTS { (e)-[:MENTIONED_IN]->(:Chunk) }
        | {name: e.name, type: e.type, kb_id: e.kb_id}] AS orphan_entities
FOREACH (e IN orphans | DETACH DELETE e)
FOREACH (d IN docs | DETACH DELETE d)
RETURN deleted_chunks, orphan_entities
"""

# 清理指定分块及其孤儿实体（单条切片删除时同步清理图）
_DELETE_BY_CHUNK_IDS = """
UNWIND $chunk_ids AS chunk_id
MATCH (c:Chunk {chunk_id: chunk_id})
OPTIONAL MATCH (c)<-[m:MENTIONED_IN]-(e:Entity)
WITH collect(DISTINCT c) AS chunks, collect(DISTINCT e) AS candidates
WITH chunks, candidates, size(chunks) AS deleted_chunks
FOREACH (c IN chunks | DETACH DELETE c)
WITH deleted_chunks,
     [e IN candidates WHERE e IS NOT NULL AND NOT EXISTS { (e)-[:MENTIONED_IN]->(:Chunk) } | e] AS orphans,
     [e IN candidates WHERE e IS NOT NULL AND NOT EXISTS { (e)-[:MENTIONED_IN]->(:Chunk) }
        | {name: e.name, type: e.type, kb_id: e.kb_id}] AS orphan_entities
FOREACH (e IN orphans | DETACH DELETE e)
RETURN deleted_chunks, orphan_entities
"""

# 按 kb_id 统计图谱规模。关系语义兼容历史物理边类型和 declared relation 属性。
_GRAPH_STATS = """
MATCH (e:Entity {kb_id: $kb_id})
OPTIONAL MATCH (e)-[r:RELATES_TO]->(e2:Entity)
RETURN count(DISTINCT e) AS entity_count,
       count(r) AS relation_count,
       collect(DISTINCT coalesce(r.relation, type(r))) AS relation_types
"""

_DECLARED_GRAPH_STATS = """
MATCH (e:DeclaredEntity {kb_id: $kb_id})
WHERE $source_namespace IS NULL OR e.source_namespace = $source_namespace
OPTIONAL MATCH (e)-[r:RELATES_TO {source_kind: 'declared'}]->(e2:DeclaredEntity {kb_id: $kb_id})
WHERE r IS NULL OR $source_namespace IS NULL
   OR (r.source_namespace = $source_namespace AND e2.source_namespace = $source_namespace)
RETURN count(DISTINCT e) AS entity_count,
       count(r) AS relation_count,
       collect(DISTINCT r.relation) AS relation_types
"""

_FULL_GRAPH_INFERRED = """
MATCH (e:Entity {kb_id: $kb_id})
OPTIONAL MATCH (e)-[r:RELATES_TO]->(target:Entity {kb_id: $kb_id})
RETURN e.name AS source_name, e.type AS source_type,
       e.description AS source_description,
       'inferred' AS source_kind, '' AS source_namespace,
       coalesce(r.relation, type(r)) AS relation,
       target.name AS target_name, target.type AS target_type,
       target.description AS target_description,
       'inferred' AS target_source_kind, '' AS target_source_namespace,
       '' AS source_external_id, '' AS target_external_id
"""

_FULL_GRAPH_DECLARED = """
MATCH (e:DeclaredEntity {kb_id: $kb_id})
WHERE $source_namespace IS NULL OR e.source_namespace = $source_namespace
OPTIONAL MATCH (e)-[r:RELATES_TO {source_kind: 'declared'}]->(target:DeclaredEntity {kb_id: $kb_id})
WHERE r IS NULL OR $source_namespace IS NULL
   OR (r.source_namespace = $source_namespace AND target.source_namespace = $source_namespace)
RETURN e.name AS source_name, e.external_type AS source_type,
       e.description AS source_description,
       'declared' AS source_kind, e.source_namespace AS source_namespace,
       r.relation AS relation,
       target.name AS target_name, target.external_type AS target_type,
       target.description AS target_description,
       'declared' AS target_source_kind, target.source_namespace AS target_source_namespace,
       e.external_id AS source_external_id, target.external_id AS target_external_id
"""


def _empty_declared_impact_summary() -> dict:
    return {
        "anchor_external_id": None,
        "partial": False,
        "direct_review_items": [],
        "indirect_review_items": [],
        "context_items": [],
        "total_review_count": 0,
    }


def _declared_impact_tier(path_edges: list[dict]) -> tuple[str, str] | None:
    """Return conservative review guidance for one declared path, never a change verdict."""
    relations = [str(edge.get("relation") or "") for edge in path_edges]
    if not relations:
        return None
    if len(relations) > 1 and "usesField" in relations:
        return None
    if len(relations) == 1 and relations[0] == "usesField":
        return "CONTEXT", "字段引用关系，仅作关联上下文参考。"
    if len(relations) == 1:
        return "DIRECT", "存在直接声明式关系，相关对象需优先复核。"
    return "INDIRECT", "存在多跳声明式关联，相关对象需结合变更内容复核。"


def _edge_allows_impact_traversal(edge: dict, current_id: str, next_id: str) -> bool:
    """按边的 impact_direction 判断影响是否可从 current 传播到 next。

    ``impact_direction`` 相对物理边 from→to 定义；unknown/缺失按 ``both`` 处理，
    只可能偏保守，绝不错误收窄影响范围。
    """
    direction = str(edge.get("impact_direction") or "both")
    if direction == "both":
        return True
    src = str(edge.get("from_external_id") or "")
    dst = str(edge.get("to_external_id") or "")
    if direction == "follow":
        return src == current_id and dst == next_id
    if direction == "reverse":
        return src == next_id and dst == current_id
    return True


def _respects_impact_direction(record: dict) -> bool:
    """判断一条从 anchor 出发的路径是否沿影响方向合法（供 impact_range 过滤）。

    节点列表按 Cypher ``nodes(path)`` 顺序（首元素为 anchor），边列表按路径顺序，
    因此第 k 条边连接 nodes[k] 与 nodes[k+1]。
    """
    nodes = record.get("nodes") or []
    edges = record.get("edges") or []
    if len(nodes) < 2 or len(edges) != len(nodes) - 1:
        return False
    for index, edge in enumerate(edges):
        current_id = str((nodes[index] or {}).get("external_id") or "")
        next_id = str((nodes[index + 1] or {}).get("external_id") or "")
        if not _edge_allows_impact_traversal(edge, current_id, next_id):
            return False
    return True


def _build_declared_impact_summary(
    *,
    anchor: dict,
    nodes: list[dict],
    paths: list[dict],
    evidence: list[dict],
    partial: bool,
) -> dict:
    """Aggregate retained declared paths into deterministic review guidance."""
    summary = _empty_declared_impact_summary()
    anchor_id = str(anchor.get("external_id") or "")
    summary["anchor_external_id"] = anchor_id or None
    summary["partial"] = partial
    if not anchor_id:
        return summary

    nodes_by_id = {
        str(node.get("external_id")): node
        for node in nodes
        if node.get("external_id")
    }
    anchored_ids = {
        str(record.get("external_id"))
        for record in evidence
        if record.get("external_id") and record.get("anchored") is True
    }
    items_by_key: dict[tuple[str, str], dict] = {}
    for path in paths:
        entity_ids = [str(entity_id) for entity_id in path.get("entity_ids", []) if entity_id]
        path_edges = [edge for edge in path.get("edges", []) if isinstance(edge, dict)]
        if (
            len(entity_ids) < 2
            or entity_ids[0] != anchor_id
            or len(entity_ids) != len(set(entity_ids))
            or len(path_edges) != len(entity_ids) - 1
        ):
            continue
        tier = _declared_impact_tier(path_edges)
        if tier is None:
            continue
        tier_code, reason = tier
        target_id = entity_ids[-1]
        target = nodes_by_id.get(target_id, {"external_id": target_id})
        key = (target_id, tier_code)
        rationale = {
            "relations": [str(edge.get("relation") or "") for edge in path_edges],
            "path_entity_ids": entity_ids,
        }
        item = items_by_key.get(key)
        if item is None:
            item = {
                "external_id": target_id,
                "external_type": target.get("external_type") or target.get("type") or "",
                "name": target.get("name") or target_id,
                "tier": tier_code,
                "depth": len(path_edges),
                "reason": reason,
                "rationales": [],
                "representative_path": entity_ids,
                "anchored": target_id in anchored_ids,
            }
            items_by_key[key] = item
        if rationale not in item["rationales"]:
            item["rationales"].append(rationale)
        if (len(entity_ids), entity_ids) < (len(item["representative_path"]), item["representative_path"]):
            item["representative_path"] = entity_ids
            item["depth"] = len(path_edges)

    grouped = {
        "DIRECT": "direct_review_items",
        "INDIRECT": "indirect_review_items",
        "CONTEXT": "context_items",
    }
    for tier_code, key in grouped.items():
        summary[key] = sorted(
            (item for item in items_by_key.values() if item["tier"] == tier_code),
            key=lambda item: (item["depth"], item["name"], item["external_id"]),
        )
    summary["total_review_count"] = (
        len(summary["direct_review_items"])
        + len(summary["indirect_review_items"])
        + len(summary["context_items"])
    )
    return summary


def _retain_inferred_subgraph(
    *,
    anchor_key: str,
    nodes: list[dict],
    edges: list[dict],
    paths: list[dict],
    node_limit: int,
    edge_limit: int,
) -> tuple[list[dict], list[dict], list[dict], bool]:
    """Keep a bounded, internally consistent inferred subgraph rooted at the selected anchor.

    Paths are retained as complete units so a lexical node cutoff cannot remove the anchor and
    subsequently turn a resolvable reference graph into an empty result. Limits remain strict:
    an anchor alone is returned when no complete path fits.
    """
    nodes_by_id = {str(node.get("id") or ""): node for node in nodes if node.get("id")}
    edges_by_id = {str(edge.get("id") or ""): edge for edge in edges if edge.get("id")}
    original_node_ids = set(nodes_by_id)
    original_edge_ids = set(edges_by_id)
    original_path_keys = {
        (tuple(str(value) for value in path.get("entity_ids", [])),
         tuple(str(edge.get("id") or "") for edge in path.get("edges", [])))
        for path in paths
    }
    original_paths_complete = all(
        set(str(value) for value in path.get("entity_ids", [])).issubset(original_node_ids)
        and all(str(edge.get("id") or "") in original_edge_ids for edge in path.get("edges", []))
        for path in paths
    )

    def path_key(path: dict) -> tuple[int, tuple[str, ...], tuple[str, ...]]:
        entity_ids = tuple(str(value) for value in path.get("entity_ids", []) if value)
        edge_ids = tuple(str(edge.get("id") or "") for edge in path.get("edges", []))
        return int(path.get("hop") or len(edge_ids)), entity_ids, edge_ids

    candidate_paths = sorted(
        (
            path for path in paths
            if path.get("entity_ids")
            and str(path["entity_ids"][0]) == anchor_key
            and set(str(value) for value in path.get("entity_ids", [])).issubset(original_node_ids)
            and all(str(edge.get("id") or "") in original_edge_ids for edge in path.get("edges", []))
        ),
        key=path_key,
    )
    retained_node_ids = {anchor_key} if anchor_key in original_node_ids else set()
    retained_edge_ids: set[str] = set()
    retained_paths: list[dict] = []
    for path in candidate_paths:
        path_node_ids = {str(value) for value in path.get("entity_ids", []) if value}
        path_edge_ids = {str(edge.get("id") or "") for edge in path.get("edges", [])}
        if len(retained_node_ids | path_node_ids) > node_limit:
            continue
        if len(retained_edge_ids | path_edge_ids) > edge_limit:
            continue
        retained_node_ids.update(path_node_ids)
        retained_edge_ids.update(path_edge_ids)
        retained_paths.append(path)

    for node_id in sorted(original_node_ids - retained_node_ids):
        if len(retained_node_ids) >= node_limit:
            break
        retained_node_ids.add(node_id)
    for edge_id in sorted(original_edge_ids - retained_edge_ids):
        edge = edges_by_id[edge_id]
        from_id = f"{edge.get('from_name') or ''}|{edge.get('from_type') or ''}"
        to_id = f"{edge.get('to_name') or ''}|{edge.get('to_type') or ''}"
        if len(retained_edge_ids) >= edge_limit:
            break
        if from_id in retained_node_ids and to_id in retained_node_ids:
            retained_edge_ids.add(edge_id)

    retained_paths = [
        path for path in retained_paths
        if set(str(value) for value in path.get("entity_ids", [])).issubset(retained_node_ids)
        and all(str(edge.get("id") or "") in retained_edge_ids for edge in path.get("edges", []))
    ]
    retained_nodes = sorted((nodes_by_id[node_id] for node_id in retained_node_ids), key=lambda item: str(item.get("id") or ""))
    retained_edges = sorted((edges_by_id[edge_id] for edge_id in retained_edge_ids), key=lambda item: str(item.get("id") or ""))
    retained_path_keys = {
        (tuple(str(value) for value in path.get("entity_ids", [])),
         tuple(str(edge.get("id") or "") for edge in path.get("edges", [])))
        for path in retained_paths
    }
    truncated = (
        retained_node_ids != original_node_ids
        or retained_edge_ids != original_edge_ids
        or retained_path_keys != original_path_keys
        or not original_paths_complete
    )
    return retained_nodes, retained_edges, retained_paths, truncated


class Neo4jClient:
    """Neo4j 异步客户端，封装知识图谱的写入、查询和清理操作。"""

    def __init__(
        self,
        settings: Neo4jSettings,
        embedding_client: "EmbeddingClient | None" = None,
        qdrant_client: "VectorStore | None" = None,
    ) -> None:
        self._settings = settings
        self._driver = None
        self._initialized = False
        self._embedding = embedding_client
        self._qdrant = qdrant_client
        if settings.enabled:
            logger.info(
                "【Neo4j】客户端初始化 | url=%s | database=%s | enabled=%s",
                settings.url, settings.database, settings.enabled,
            )

    async def _get_driver(self):
        """延迟导入 neo4j，避免未安装时阻断启动。"""
        if self._driver is None:
            from neo4j import AsyncGraphDatabase
            self._driver = AsyncGraphDatabase.driver(
                self._settings.url,
                auth=(self._settings.username, self._settings.password),
            )
        return self._driver

    async def ensure_constraints(self) -> None:
        """创建唯一性约束和索引（幂等）。"""
        if not self._settings.enabled:
            return
        logger.info("【Neo4j】开始创建约束与索引 | database=%s", self._settings.database)
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            for stmt in _CREATE_CONSTRAINTS:
                try:
                    await session.run(stmt)
                    logger.info("【Neo4j】约束创建/确认 | %s", stmt[:80])
                except Exception as exc:
                    logger.warning("【Neo4j】约束创建异常（可能已存在）| %s", str(exc)[:120])
            for stmt in _CREATE_INDEXES:
                try:
                    await session.run(stmt)
                    logger.info("【Neo4j】索引创建/确认 | %s", stmt[:80])
                except Exception as exc:
                    logger.warning("【Neo4j】索引创建异常（可能已存在）| %s", str(exc)[:120])
            # 全文索引（cjk 分析器，支持中/日/韩文 n-gram 模糊匹配）
            try:
                await session.run(_CREATE_FULLTEXT_INDEX)
                logger.info("【Neo4j】全文索引创建/确认 | entityNameFt (cjk)")
            except Exception as exc:
                logger.warning("【Neo4j】全文索引创建异常（可能已存在）| %s", str(exc)[:120])
        self._initialized = True
        logger.info("【Neo4j】约束与索引初始化完成")

    async def resolve_declared_entity_names(
        self,
        *,
        kb_id: str,
        source_namespace: str,
        external_ids: list[str],
    ) -> dict[str, str]:
        """返回指定声明来源中唯一、非空的 external_id 到展示名称映射。"""
        if not self._settings.enabled or not kb_id or not source_namespace or not external_ids:
            return {}
        candidate_ids = sorted({str(value).strip() for value in external_ids if str(value).strip()})
        if not candidate_ids:
            return {}
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            result = await session.run(
                _LOOKUP_DECLARED_ENTITY_NAMES,
                kb_id=kb_id,
                source_namespace=source_namespace,
                external_ids=candidate_ids,
            )
            records = [dict(record) async for record in result]
        return {
            str(record["external_id"]): str(record["name"])
            for record in records
            if record.get("external_id") and record.get("name")
        }

    async def upsert_declared_entities(self, entities: list[dict]) -> int:
        """写入来源声明的实体，不与自动抽取实体共用身份。"""
        if not self._settings.enabled or not entities:
            return 0
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            result = await session.run(_UPSERT_DECLARED_ENTITIES, entities=entities)
            records = [record async for record in result]
        logger.info("【Neo4j】声明实体同步完成 | count=%d", len(records))
        return len(records)

    async def upsert_declared_relations(self, relations: list[dict]) -> int:
        """写入来源声明的语义关系，物理边固定为 RELATES_TO。"""
        if not self._settings.enabled or not relations:
            return 0
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            result = await session.run(_UPSERT_DECLARED_RELATIONS, relations=relations)
            record = await result.single()
        count = record["relation_count"] if record else 0
        logger.info("【Neo4j】声明关系同步完成 | count=%d", count)
        return count

    async def link_declared_entities_to_chunks(self, links: list[dict]) -> int:
        """根据稳定 sourceRef 将声明实体锚定到既有 RAG Chunk。"""
        if not self._settings.enabled or not links:
            return 0
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            result = await session.run(_LINK_DECLARED_ENTITY_CHUNK, links=links)
            record = await result.single()
        return record["linked_count"] if record else 0

    async def reanchor_declared_entities_to_chunks(self, links: list[dict]) -> int:
        """按精确来源范围删除后重建 declared ``MENTIONED_IN`` 锚点。

        每个批次仅以 kb、namespace、external ID/type 与稳定 sourceRef 限定删除范围；不修改
        declared 实体节点、``RELATES_TO`` 关系、inferred 图或其他来源。多批次请求不是单个原子事务。
        """
        if not self._settings.enabled or not links:
            return 0
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            delete_result = await session.run(_DELETE_DECLARED_ENTITY_CHUNK_LINKS, links=links)
            await delete_result.consume()
            result = await session.run(_LINK_DECLARED_ENTITY_CHUNK, links=links)
            record = await result.single()
        return record["linked_count"] if record else 0

    async def reconcile_declared_source(
        self,
        *,
        kb_id: str,
        source_namespace: str,
        sync_source_ref: str,
        external_ids: list[str],
    ) -> dict[str, int]:
        """仅清理当前同步来源范围内的过期 declared 数据。"""
        if not self._settings.enabled:
            return {"deleted_relations": 0, "deleted_entities": 0}
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            relation_result = await session.run(
                _DELETE_DECLARED_RELATIONS_FOR_SOURCE,
                kb_id=kb_id,
                source_namespace=source_namespace,
                sync_source_ref=sync_source_ref,
            )
            relation_record = await relation_result.single()
            entity_result = await session.run(
                _DELETE_STALE_DECLARED_ENTITIES,
                kb_id=kb_id,
                source_namespace=source_namespace,
                sync_source_ref=sync_source_ref,
                external_ids=external_ids,
            )
            entity_record = await entity_result.single()
        return {
            "deleted_relations": relation_record["deleted_count"] if relation_record else 0,
            "deleted_entities": entity_record["deleted_count"] if entity_record else 0,
        }

    async def relationship_expand(
        self,
        *,
        kb_ids: list[str],
        source_namespace: str,
        anchor_external_ids: list[str],
        max_hops: int,
        neighbor_limit: int,
        chunk_limit: int,
        allowed_relations: list[str],
    ) -> list[dict]:
        """受限查询 declared 图，并返回继续走既有检索链路的正文 Chunk。"""
        if not self._settings.enabled or not kb_ids or not anchor_external_ids:
            return []
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            result = await session.run(
                _DECLARED_RELATIONSHIP_EXPAND,
                kb_ids=kb_ids,
                source_namespace=source_namespace,
                anchor_external_ids=anchor_external_ids,
                max_hops=max_hops,
                neighbor_limit=neighbor_limit,
                chunk_limit=chunk_limit,
                allowed_relations=allowed_relations,
            )
            return [dict(record) async for record in result]

    async def declared_graph_query(
        self,
        *,
        kb_id: str,
        source_namespace: str,
        query: str,
        max_hops: int,
        node_limit: int,
        edge_limit: int,
        path_limit: int,
        evidence_limit: int,
        allowed_relations: list[str],
        analysis_goal: str = "general_qa",
    ) -> dict:
        """按固定模板查询单一 declared 来源，不接受或拼接任何 Cypher 片段。

        ``analysis_goal`` 仅决定是否返回声明式影响复核清单；它不会改变候选解析、
        固定路径模板、证据范围或任何 Cypher 参数。
        """
        empty = {
            "candidates": [], "selected_entity": None, "unresolved_terms": [],
            "nodes": [], "edges": [], "paths": [], "evidence": [],
            "graph_text": "", "truncated": False,
        }
        if analysis_goal == "impact_range":
            empty["impact_summary"] = _empty_declared_impact_summary()
        if not self._settings.enabled:
            return empty

        normalized_query = query.strip()
        logger.info(
            "【Neo4j】声明图查询开始 | kb_id=%s | namespace=%s | analysis_goal=%s | max_hops=%d | "
            "node_limit=%d | edge_limit=%d | path_limit=%d | evidence_limit=%d | allowed_relations=%s",
            kb_id, source_namespace, analysis_goal, max_hops, node_limit, edge_limit, path_limit,
            evidence_limit, allowed_relations,
        )
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            candidate_result = await session.run(
                _RESOLVE_DECLARED_GRAPH_ENTITIES,
                parameters={
                    "kb_id": kb_id,
                    "source_namespace": source_namespace,
                    "query": normalized_query,
                    "candidate_limit": 21,
                },
            )
            candidates = [dict(record) async for record in candidate_result]
            logger.info(
                "【Neo4j】声明式实体候选解析 | kb_id=%s | candidates=%d | 候选方法=%s",
                kb_id, len(candidates), [c.get("match_method") for c in candidates],
            )
            if not candidates:
                logger.warning("【Neo4j】声明式实体候选为空 | kb_id=%s | query=%.80s", kb_id, normalized_query)
                return {**empty, "unresolved_terms": [normalized_query]}
            for candidate in candidates:
                candidate.setdefault("source_kind", "declared")

            exact_candidates = [
                item for item in candidates
                if item.get("match_method") in {"external_id_exact", "name_exact"}
            ]
            title_candidates = [item for item in candidates if item.get("match_method") == "name_in_query"]
            selected = None
            if len(exact_candidates) == 1:
                selected = exact_candidates[0]
            elif not exact_candidates and title_candidates:
                best_length = max(int(item.get("match_length") or 0) for item in title_candidates)
                best_title_candidates = [
                    item for item in title_candidates
                    if int(item.get("match_length") or 0) == best_length
                ]
                if len(best_title_candidates) == 1:
                    selected = best_title_candidates[0]
            if selected is None:
                logger.warning(
                    "【Neo4j】声明式实体未唯一解析 | kb_id=%s | candidates=%d", kb_id, len(candidates),
                )
                return {**empty, "candidates": candidates[:20], "unresolved_terms": [normalized_query]}

            logger.info(
                "【Neo4j】声明式实体已选定 | kb_id=%s | external_id=%s | match_method=%s",
                kb_id, selected.get("external_id"), selected.get("match_method"),
            )
            path_template = {1: _DECLARED_GRAPH_PATHS_1, 2: _DECLARED_GRAPH_PATHS_2, 3: _DECLARED_GRAPH_PATHS_3}[max_hops]
            path_result = await session.run(
                path_template,
                kb_id=kb_id,
                source_namespace=source_namespace,
                anchor_external_id=selected["external_id"],
                allowed_relations=allowed_relations,
                path_limit=path_limit + 1,
            )
            raw_paths = [dict(record) async for record in path_result]
            if analysis_goal == "impact_range":
                retained = [record for record in raw_paths if _respects_impact_direction(record)]
                logger.info(
                    "【Neo4j】声明式影响方向过滤 | kb_id=%s | before=%d | after=%d",
                    kb_id, len(raw_paths), len(retained),
                )
                raw_paths = retained
            logger.info("【Neo4j】声明式路径遍历 | kb_id=%s | raw_paths=%d | path_limit=%d", kb_id, len(raw_paths), path_limit)

            nodes_by_id: dict[str, dict] = {}
            edges_by_id: dict[str, dict] = {}
            paths: list[dict] = []
            truncated = len(raw_paths) > path_limit
            for record in raw_paths[:path_limit]:
                path_node_ids: list[str] = []
                for node in record.get("nodes", []):
                    external_id = str(node.get("external_id") or "")
                    if external_id:
                        nodes_by_id.setdefault(external_id, node)
                        path_node_ids.append(external_id)
                path_edges: list[dict] = []
                for edge in record.get("edges", []):
                    edge_id = "|".join([
                        str(edge.get("from_external_id") or ""), str(edge.get("relation") or ""),
                        str(edge.get("to_external_id") or ""), str(edge.get("source_ref") or ""),
                    ])
                    edge_with_id = {**edge, "id": edge_id}
                    edges_by_id.setdefault(edge_id, edge_with_id)
                    path_edges.append(edge_with_id)
                paths.append({"entity_ids": path_node_ids, "edges": path_edges, "hop": len(path_edges)})

            ordered_nodes = sorted(nodes_by_id.values(), key=lambda item: str(item.get("external_id") or ""))
            ordered_edges = sorted(edges_by_id.values(), key=lambda item: str(item.get("id") or ""))
            if len(ordered_nodes) > node_limit:
                allowed_node_ids = {str(item.get("external_id")) for item in ordered_nodes[:node_limit]}
                ordered_nodes = ordered_nodes[:node_limit]
                ordered_edges = [edge for edge in ordered_edges if str(edge.get("from_external_id")) in allowed_node_ids and str(edge.get("to_external_id")) in allowed_node_ids]
                paths = [path for path in paths if set(path["entity_ids"]).issubset(allowed_node_ids)]
                truncated = True
            if len(ordered_edges) > edge_limit:
                allowed_edge_ids = {str(item.get("id")) for item in ordered_edges[:edge_limit]}
                ordered_edges = ordered_edges[:edge_limit]
                paths = [path for path in paths if all(str(edge.get("id")) in allowed_edge_ids for edge in path["edges"])]
                truncated = True

            entity_ids = [str(item.get("external_id")) for item in ordered_nodes]
            evidence: list[dict] = []
            if evidence_limit > 0 and entity_ids:
                evidence_result = await session.run(
                    _DECLARED_GRAPH_EVIDENCE,
                    kb_id=kb_id,
                    source_namespace=source_namespace,
                    external_ids=entity_ids,
                    evidence_limit=evidence_limit + 1,
                )
                evidence = [dict(record) async for record in evidence_result]
                logger.info("【Neo4j】声明式证据查询 | kb_id=%s | evidence=%d", kb_id, len(evidence))
                if len(evidence) > evidence_limit:
                    evidence = evidence[:evidence_limit]
                    truncated = True

        impact_summary: dict | None = None
        if analysis_goal == "impact_range":
            impact_summary = _build_declared_impact_summary(
                anchor=selected,
                nodes=ordered_nodes,
                paths=paths,
                evidence=evidence,
                partial=truncated,
            )
        entity_labels = {
            str(node.get("external_id") or ""): (node.get("name"), node.get("external_type"))
            for node in ordered_nodes
        }
        graph_text = self._subgraph_to_text(
            [{"name": node.get("name"), "type": node.get("external_type")} for node in ordered_nodes],
            [
                {
                    "from_name": entity_labels.get(str(edge.get("from_external_id") or ""), (edge.get("from_external_id"), ""))[0],
                    "from_type": entity_labels.get(str(edge.get("from_external_id") or ""), ("", ""))[1],
                    "to_name": entity_labels.get(str(edge.get("to_external_id") or ""), (edge.get("to_external_id"), ""))[0],
                    "to_type": entity_labels.get(str(edge.get("to_external_id") or ""), ("", ""))[1],
                    "relation": edge.get("relation"),
                }
                for edge in ordered_edges
            ],
        )
        response = {
            "candidates": candidates[:20],
            "selected_entity": selected,
            "unresolved_terms": [],
            "nodes": ordered_nodes,
            "edges": ordered_edges,
            "paths": paths,
            "evidence": evidence,
            "graph_text": graph_text,
            "truncated": truncated,
        }
        if impact_summary is not None:
            response["impact_summary"] = impact_summary
        logger.info(
            "【Neo4j】声明图查询完成 | kb_id=%s | nodes=%d | edges=%d | paths=%d | evidence=%d | truncated=%s",
            kb_id, len(ordered_nodes), len(ordered_edges), len(paths), len(evidence), truncated,
        )
        return response

    async def inferred_graph_query(
        self,
        *,
        kb_id: str,
        query: str,
        analysis_goal: str,
        max_hops: int,
        node_limit: int,
        edge_limit: int,
        path_limit: int,
        evidence_limit: int,
    ) -> dict:
        """用固定模板查询自动抽取图，返回明确标记的参考线索。

        图遍历仅允许唯一的精确名称或问题中的唯一最长完整名称匹配。模糊候选
        只用于展示和消歧，不会触发路径、正文或影响等级查询。
        """
        empty = {
            "candidates": [], "selected_entity": None, "unresolved_terms": [],
            "nodes": [], "edges": [], "paths": [], "evidence": [],
            "reference_impact": {}, "graph_text": "", "truncated": False,
            "reference_only": True,
        }
        if not self._settings.enabled:
            return empty

        normalized_query = query.strip()
        logger.info(
            "【Neo4j】自动抽取图查询开始 | kb_id=%s | analysis_goal=%s | max_hops=%d | node_limit=%d | "
            "edge_limit=%d | path_limit=%d | evidence_limit=%d",
            kb_id, analysis_goal, max_hops, node_limit, edge_limit, path_limit, evidence_limit,
        )
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            candidate_result = await session.run(
                _RESOLVE_INFERRED_GRAPH_ENTITIES,
                parameters={"kb_id": kb_id, "query": normalized_query, "candidate_limit": 21},
            )
            candidates = [dict(record) async for record in candidate_result]
            logger.info(
                "【Neo4j】自动抽取实体候选解析 | kb_id=%s | candidates=%d | 候选方法=%s",
                kb_id, len(candidates), [c.get("match_method") for c in candidates],
            )
            if not candidates:
                logger.warning("【Neo4j】自动抽取实体候选为空 | kb_id=%s | query=%.80s", kb_id, normalized_query)
                return {**empty, "unresolved_terms": [normalized_query]}
            for candidate in candidates:
                candidate.setdefault("source_kind", "inferred")

            exact_candidates = [item for item in candidates if item.get("match_method") == "name_exact"]
            title_candidates = [item for item in candidates if item.get("match_method") == "name_in_query"]
            selected = None
            if len(exact_candidates) == 1:
                selected = exact_candidates[0]
            elif not exact_candidates and title_candidates:
                best_length = max(int(item.get("match_length") or 0) for item in title_candidates)
                best_title_candidates = [
                    item for item in title_candidates
                    if int(item.get("match_length") or 0) == best_length
                ]
                if len(best_title_candidates) == 1:
                    selected = best_title_candidates[0]
            if selected is None:
                logger.warning(
                    "【Neo4j】自动抽取实体未唯一解析 | kb_id=%s | candidates=%d", kb_id, len(candidates),
                )
                return {**empty, "candidates": candidates[:20], "unresolved_terms": [normalized_query]}

            logger.info(
                "【Neo4j】自动抽取实体已选定 | kb_id=%s | name=%s | entity_type=%s",
                kb_id, selected.get("name"), selected.get("entity_type"),
            )
            path_template = {1: _INFERRED_GRAPH_PATHS_1, 2: _INFERRED_GRAPH_PATHS_2, 3: _INFERRED_GRAPH_PATHS_3}[max_hops]
            path_result = await session.run(
                path_template,
                kb_id=kb_id,
                anchor_name=selected["name"],
                anchor_type=selected["entity_type"],
                path_limit=path_limit + 1,
            )
            raw_paths = [dict(record) async for record in path_result]
            logger.info("【Neo4j】自动抽取路径遍历 | kb_id=%s | raw_paths=%d | path_limit=%d", kb_id, len(raw_paths), path_limit)

            nodes_by_key: dict[str, dict] = {}
            edges_by_key: dict[str, dict] = {}
            paths: list[dict] = []
            truncated = len(raw_paths) > path_limit
            for record in raw_paths[:path_limit]:
                path_node_keys: list[str] = []
                for node in record.get("nodes", []):
                    node_name = str(node.get("name") or "")
                    node_type = str(node.get("entity_type") or "")
                    node_key = f"{node_name}|{node_type}"
                    if node_name:
                        node_with_id = {**node, "id": node_key, "source_kind": "inferred"}
                        nodes_by_key.setdefault(node_key, node_with_id)
                        path_node_keys.append(node_key)
                path_edges: list[dict] = []
                for edge in record.get("edges", []):
                    edge_key = "|".join([
                        str(edge.get("from_name") or ""), str(edge.get("from_type") or ""),
                        str(edge.get("relation") or ""), str(edge.get("to_name") or ""),
                        str(edge.get("to_type") or ""),
                    ])
                    edge_with_id = {**edge, "id": edge_key, "source_kind": "inferred"}
                    edges_by_key.setdefault(edge_key, edge_with_id)
                    path_edges.append(edge_with_id)
                paths.append({"entity_ids": path_node_keys, "edges": path_edges, "hop": len(path_edges), "source_kind": "inferred"})

            anchor_key = f"{selected.get('name') or ''}|{selected.get('entity_type') or ''}"
            ordered_nodes, ordered_edges, paths, retention_truncated = _retain_inferred_subgraph(
                anchor_key=anchor_key,
                nodes=list(nodes_by_key.values()),
                edges=list(edges_by_key.values()),
                paths=paths,
                node_limit=node_limit,
                edge_limit=edge_limit,
            )
            truncated = truncated or retention_truncated

            evidence: list[dict] = []
            if evidence_limit > 0 and ordered_nodes:
                evidence_result = await session.run(
                    _INFERRED_GRAPH_EVIDENCE,
                    kb_id=kb_id,
                    entities=[{"name": node["name"], "entity_type": node["entity_type"]} for node in ordered_nodes],
                    evidence_limit=evidence_limit + 1,
                )
                evidence = [dict(record) async for record in evidence_result]
                logger.info("【Neo4j】自动抽取证据查询 | kb_id=%s | evidence=%d", kb_id, len(evidence))
                if len(evidence) > evidence_limit:
                    evidence = evidence[:evidence_limit]
                    truncated = True

        reference_impact: dict = {}
        if analysis_goal == "impact_range":
            reference_impact = self._build_inferred_reference_impact(selected, paths, truncated)
        graph_text = self._subgraph_to_text(
            [{"name": node.get("name"), "type": node.get("entity_type")} for node in ordered_nodes],
            [
                {
                    "from_name": edge.get("from_name"), "from_type": edge.get("from_type"),
                    "to_name": edge.get("to_name"), "to_type": edge.get("to_type"),
                    "relation": edge.get("relation"),
                }
                for edge in ordered_edges
            ],
        )
        logger.info(
            "【Neo4j】自动抽取图查询完成 | kb_id=%s | nodes=%d | edges=%d | paths=%d | evidence=%d | truncated=%s",
            kb_id, len(ordered_nodes), len(ordered_edges), len(paths), len(evidence), truncated,
        )
        return {
            "candidates": candidates[:20], "selected_entity": {**selected, "source_kind": "inferred"},
            "unresolved_terms": [], "nodes": ordered_nodes, "edges": ordered_edges, "paths": paths,
            "evidence": evidence, "reference_impact": reference_impact, "graph_text": graph_text,
            "truncated": truncated, "reference_only": True,
        }

    @staticmethod
    def _build_inferred_reference_impact(anchor: dict, paths: list[dict], partial: bool) -> dict:
        """将自动抽取路径整理为参考线索，绝不输出确认影响等级。"""
        items_by_key: dict[str, dict] = {}
        anchor_key = f"{anchor.get('name') or ''}|{anchor.get('entity_type') or ''}"
        for path in paths:
            entity_ids = [str(value) for value in path.get("entity_ids", []) if value]
            if len(entity_ids) < 2 or entity_ids[0] != anchor_key or len(entity_ids) != len(set(entity_ids)):
                continue
            target_key = entity_ids[-1]
            if target_key not in items_by_key:
                name, _, entity_type = target_key.partition("|")
                items_by_key[target_key] = {
                    "name": name, "entity_type": entity_type, "depth": int(path.get("hop") or 0),
                    "representative_path": entity_ids, "reason": "自动抽取图中的关联参考线索，需结合原始正文复核。",
                }
        return {
            "anchor_name": anchor.get("name"), "partial": partial,
            "reference_items": sorted(items_by_key.values(), key=lambda item: (item["depth"], item["name"], item["entity_type"])),
        }

    async def upsert_entities(self, entities: list[dict]) -> int:
        """批量 upsert 实体节点。

        entities: [{"name": "OrderService", "type": "Service",
                     "description": "...", "kb_id": "kb-1"}, ...]
        返回：实际写入的实体数。
        """
        if not self._settings.enabled:
            return 0
        if not entities:
            logger.debug("【Neo4j】实体 upsert 跳过（无输入）")
            return 0
        logger.info("【Neo4j】实体 upsert 开始 | input_count=%d", len(entities))
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            result = await session.run(_UPSERT_ENTITIES, entities=entities)
            records = [r async for r in result]
            count = len(records)
            logger.info("【Neo4j】实体 upsert 完成 | input=%d | written=%d", len(entities), count)
            return count

    async def upsert_relations(self, relations: list[dict]) -> int:
        """批量 upsert 实体间关系。

        relations: [{"from_name": "OrderService", "from_type": "Service",
                      "to_name": "MySQL-OrderDB", "to_type": "Database",
                      "relation": "DEPENDS_ON", "confidence": 0.9,
                      "evidence": "...", "kb_id": "kb-1"}, ...]
        """
        if not self._settings.enabled:
            return 0
        if not relations:
            logger.debug("【Neo4j】关系 upsert 跳过（无输入）")
            return 0
        logger.info("【Neo4j】关系 upsert 开始 | input_count=%d", len(relations))
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            result = await session.run(_UPSERT_RELATIONS, relations=relations)
            records = [r async for r in result]
            count = len(records)
            logger.info("【Neo4j】关系 upsert 完成 | input=%d | written=%d", len(relations), count)
            return count

    async def link_entities_to_chunks(self, links: list[dict]) -> int:
        """将实体链接到分块（Entity)-[:MENTIONED_IN]->(Chunk）。

        links: [{"entity_name": "OrderService", "entity_type": "Service",
                  "chunk_id": "task-1-3", "chunk_text": "...",
                  "confidence": 0.85, "kb_id": "kb-1", "item_id": "item-1",
                  "source_ref": "external-system:kb-1:order-service"}, ...]

        source_ref is optional for backward compatibility. When present, it is persisted
        on the Chunk so declared relationship sources can anchor to ordinary RAG bodies.
        """
        if not self._settings.enabled:
            return 0
        if not links:
            logger.debug("【Neo4j】实体→分块 链接跳过（无输入）")
            return 0
        logger.info("【Neo4j】实体→分块 链接开始 | input_count=%d", len(links))
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            result = await session.run(_LINK_ENTITY_CHUNK, links=links)
            record = await result.single()
            count = record["linked_count"] if record else 0
            logger.info("【Neo4j】实体→分块 链接完成 | input=%d | linked=%d", len(links), count)
            return count

    async def link_chunks_to_document(self, docs: list[dict]) -> int:
        """将分块链接到文档（Chunk)-[:BELONGS_TO]->(Document)。

        docs: [{"chunk_id": "task-1-1", "item_id": "item-1",
                 "title": "微服务架构设计", "kb_id": "kb-1"}, ...]
        """
        if not self._settings.enabled:
            return 0
        if not docs:
            logger.debug("【Neo4j】分块→文档 链接跳过（无输入）")
            return 0
        logger.info("【Neo4j】分块→文档 链接开始 | input_count=%d", len(docs))
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            result = await session.run(_LINK_CHUNK_DOC, docs=docs)
            record = await result.single()
            count = record["linked_count"] if record else 0
            logger.info("【Neo4j】分块→文档 链接完成 | input=%d | linked=%d", len(docs), count)
            return count

    async def search_entity_chunks(
        self, kb_ids: list[str], entity_names: list[str], top_k: int = 50,
    ) -> list[dict]:
        """实体锚定检索：按实体名查找关联的分块。

        三级回退策略：
        1. 精确匹配（e.name IN entity_names）
        2. 全文索引模糊匹配（cjk n-gram 分析器）
        3. 向量嵌入检索（embedding semantic match → entity → Chunk）

        返回：[{"chunk_id", "chunk_text", "item_id", "kb_id",
                "entity_name", "entity_type", "match_score"}, ...]
        """
        if not self._settings.enabled or not entity_names or not kb_ids:
            logger.debug(
                "【Neo4j】实体锚定检索跳过 | enabled=%s | entities=%d | kb_ids=%s",
                self._settings.enabled, len(entity_names) if entity_names else 0, kb_ids,
            )
            return []
        logger.info(
            "【Neo4j】实体锚定检索开始 | entities=%d | kb_ids=%s | top_k=%d",
            len(entity_names), kb_ids, top_k,
        )
        driver = await self._get_driver()

        # 第一级：精确匹配
        exact_records = []
        async with driver.session(database=self._settings.database) as session:
            result = await session.run(
                _SEARCH_ENTITY_CHUNKS,
                kb_ids=kb_ids, entity_names=entity_names, limit=top_k,
            )
            exact_records = [dict(r) async for r in result]

        if exact_records:
            logger.info(
                "【Neo4j】实体锚定检索（精确匹配）| entities=%d | kb_ids=%s | hits=%d",
                len(entity_names), kb_ids, len(exact_records),
            )
            return exact_records

        # 第二级：全文索引模糊匹配
        query_terms = [t for t in entity_names if t and len(t) >= 2]
        if query_terms:
            query_string = " OR ".join(f'"{t}"' for t in query_terms[:20])
            logger.info(
                "【Neo4j】实体锚定检索回退 fulltext | query_string=%.200s | kb_ids=%s",
                query_string, kb_ids,
            )
            try:
                async with driver.session(database=self._settings.database) as session:
                    result = await session.run(
                        _SEARCH_ENTITY_CHUNKS_FUZZY,
                        kb_ids=kb_ids, query_string=query_string,
                        entity_limit=top_k, limit=top_k,
                    )
                    fuzzy_records = [dict(r) async for r in result]
                    logger.info(
                        "【Neo4j】实体锚定检索（fulltext 回退）| terms=%d | kb_ids=%s | hits=%d",
                        len(query_terms), kb_ids, len(fuzzy_records),
                    )
                    if fuzzy_records:
                        return fuzzy_records
            except Exception as exc:
                logger.warning(
                    "【Neo4j】全文索引查询失败 | kb_ids=%s | error=%s",
                    kb_ids, str(exc)[:200],
                )

        # 第三级：向量嵌入检索（embedding fallback）
        return await self._search_entity_chunks_by_vector(kb_ids, entity_names, top_k)

    async def _search_entity_chunks_by_vector(
        self, kb_ids: list[str], entity_names: list[str], top_k: int,
    ) -> list[dict]:
        """第三级回退：用 query 实体名做向量相似检索，找到实体后再取关联 Chunk。

        流程：entity_names → embed → Qdrant search_entities → 实体名 → Neo4j Chunk
        """
        if not self._embedding or not self._qdrant:
            logger.warning(
                "【Neo4j】向量回退跳过（无 EmbeddingClient/QdrantClient）| kb_ids=%s", kb_ids,
            )
            return []

        try:
            # 1. 对候选实体名做向量化（只取有意义的词）
            texts = [t for t in entity_names if t and len(t) >= 1]
            if not texts:
                return []
            vectors = await self._embedding.embed(texts)
            if not vectors or all(len(v) == 0 for v in vectors):
                logger.warning("【Neo4j】向量回退 — embedding 返回空向量 | kb_ids=%s", kb_ids)
                return []

            # 2. 对每个候选词分别向量检索（取 top_k=5 每词，聚合去重）
            all_entity_names: set[str] = set()
            for i, vec in enumerate(vectors):
                if not vec:
                    continue
                hits = await self._qdrant.search_entities(
                    query_vector=vec,
                    kb_ids=kb_ids,
                    top_k=5,
                )
                for h in hits:
                    if h.get("entity_name"):
                        all_entity_names.add(h["entity_name"])

            if not all_entity_names:
                logger.info(
                    "【Neo4j】向量回退 — Qdrant 实体检索 hits=0 | candidates=%d | kb_ids=%s",
                    len(entity_names), kb_ids,
                )
                return []

            logger.info(
                "【Neo4j】向量回退 — 找到实体名 | candidates=%d → entities=%d | kb_ids=%s",
                len(entity_names), len(all_entity_names), kb_ids,
            )

            # 3. 用向量检索到的实体名回 Neo4j 查 Chunk
            driver = await self._get_driver()
            async with driver.session(database=self._settings.database) as session:
                result = await session.run(
                    _SEARCH_ENTITY_CHUNKS_BY_NAME,
                    kb_ids=kb_ids,
                    entity_names=list(all_entity_names)[:top_k],
                    limit=top_k,
                )
                records = [dict(r) async for r in result]
                logger.info(
                    "【Neo4j】向量回退（第三级）| kb_ids=%s | entities=%d | hits=%d",
                    kb_ids, len(all_entity_names), len(records),
                )
                return records
        except Exception as exc:
            logger.warning(
                "【Neo4j】向量回退异常 | kb_ids=%s | error=%s",
                kb_ids, str(exc)[:200],
            )
            return []

    async def expand_neighbors(
        self, entity_name: str, kb_id: str, hops: int = 1,
    ) -> list[dict]:
        """图遍历邻居扩展：从给定实体出发做 N-hop 扩展。

        返回：[{"source_entity", "source_type", "relation" (或 hop1_relation),
                "mid_entity" (仅 2-hop), "mid_type", "neighbor_name",
                "neighbor_type", "neighbor_description"}, ...]
        """
        if not self._settings.enabled:
            logger.debug("【Neo4j】邻居扩展跳过（未启用）")
            return []
        logger.info(
            "【Neo4j】邻居扩展开始 | entity=%s | kb_id=%s | hops=%d",
            entity_name, kb_id, hops,
        )
        driver = await self._get_driver()
        stmt = _EXPAND_2_HOP if hops >= 2 else _EXPAND_1_HOP
        async with driver.session(database=self._settings.database) as session:
            result = await session.run(
                stmt, entity_name=entity_name, kb_id=kb_id,
            )
            records = [dict(r) async for r in result]
            logger.info(
                "【Neo4j】邻居扩展 | entity=%s | hops=%d | neighbors=%d",
                entity_name, hops, len(records),
            )
            return records

    async def get_expanded_chunks(
        self, kb_ids: list[str], entity_names: list[str], top_k: int = 50,
    ) -> list[dict]:
        """扩展后实体 → 分块检索（与 search_entity_chunks 同一语义，命名更清晰）。"""
        return await self.search_entity_chunks(kb_ids, entity_names, top_k)

    async def subgraph(
        self, kb_id: str, entity_names: list[str], hops: int = 2, top_k: int = 50,
    ) -> dict:
        """局部子图检索：从多个实体出发做 N-hop 扩展，返回结构化子图。

        返回 {"nodes": [{name, type}], "edges": [{from_name, from_type,
               to_name, to_type, relation}], "chunks": [...]}。
        失败或空图返回空结构，不抛异常。
        """
        if not self._settings.enabled or not entity_names:
            logger.debug("【Neo4j】子图检索跳过（未启用或无输入）")
            return {"nodes": [], "edges": [], "chunks": [], "graph_text": ""}
        logger.info(
            "【Neo4j】子图检索开始 | kb_id=%s | entities=%s | hops=%d",
            kb_id, entity_names, hops,
        )
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            result = await session.run(
                _SUBRAPH_EDGES, entity_names=entity_names, kb_id=kb_id, hops=hops,
            )
            edges = [dict(r) async for r in result]

        node_map: dict[tuple[str, str], dict] = {}
        for e in edges:
            node_map[(e["from_name"], e["from_type"])] = {"name": e["from_name"], "type": e["from_type"]}
            node_map[(e["to_name"], e["to_type"])] = {"name": e["to_name"], "type": e["to_type"]}
        nodes = list(node_map.values())

        all_names = list({n["name"] for n in nodes})
        chunks = await self.search_entity_chunks([kb_id], all_names, top_k) if all_names else []

        graph_text = self._subgraph_to_text(nodes, edges)

        logger.info(
            "【Neo4j】子图检索完成 | nodes=%d | edges=%d | chunks=%d",
            len(nodes), len(edges), len(chunks),
        )
        return {"nodes": nodes, "edges": edges, "chunks": chunks, "graph_text": graph_text}

    @staticmethod
    def _subgraph_to_text(nodes: list[dict], edges: list[dict]) -> str:
        """Graph-to-Text：将子图序列化为自然语言描述，供注入 LLM prompt。

        纯确定性序列化，不调用 LLM。空图返回空字符串。
        """
        if not nodes and not edges:
            return ""
        lines = []
        if nodes:
            names = [f"{n.get('name')}({n.get('type')})" for n in nodes if n.get("name")]
            lines.append("实体节点: " + ", ".join(names) + "。")
        if edges:
            rel_lines = []
            for e in edges:
                frm = f"{e.get('from_name')}({e.get('from_type')})"
                to = f"{e.get('to_name')}({e.get('to_type')})"
                rel = e.get("relation") or "RELATES_TO"
                rel_lines.append(f"{frm} -[{rel}]-> {to}")
            lines.append("实体关系: " + "; ".join(rel_lines) + "。")
        return " ".join(lines)

    async def delete_by_item_id(self, item_id: str) -> dict:
        """删除指定文档的所有图数据（Document + Chunk + 孤儿 Entity）。

        返回 {"deleted_chunks": int, "orphan_entities": [{name, type, kb_id}]}，
        供调用方同步清理 Qdrant 中的孤儿实体向量。
        """
        if not self._settings.enabled:
            logger.debug("【Neo4j】文档图数据清理跳过（未启用）| item_id=%s", item_id)
            return {"deleted_chunks": 0, "orphan_entities": []}
        logger.info("【Neo4j】文档图数据清理开始 | item_id=%s", item_id)
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            result = await session.run(_DELETE_BY_ITEM_ID, item_id=item_id)
            record = await result.single()
        if not record:
            logger.info("【Neo4j】文档图数据已清理（无匹配）| item_id=%s", item_id)
            return {"deleted_chunks": 0, "orphan_entities": []}
        orphan_entities = list(record["orphan_entities"] or [])
        deleted_chunks = int(record["deleted_chunks"] or 0)
        logger.info(
            "【Neo4j】文档图数据已清理 | item_id=%s | deleted_chunks=%d | orphan_entities=%d",
            item_id, deleted_chunks, len(orphan_entities),
        )
        return {"deleted_chunks": deleted_chunks, "orphan_entities": orphan_entities}

    async def delete_by_chunk_ids(self, chunk_ids: list[str]) -> dict:
        """按 chunk_id 删除分块及其孤儿实体（单条切片删除时同步清理图）。

        返回 {"deleted_chunks": int, "orphan_entities": [{name, type, kb_id}]}。
        """
        if not self._settings.enabled or not chunk_ids:
            logger.debug("【Neo4j】分块图数据清理跳过（未启用或无输入）| chunk_ids=%s", chunk_ids)
            return {"deleted_chunks": 0, "orphan_entities": []}
        logger.info("【Neo4j】分块图数据清理开始 | chunk_ids=%s", chunk_ids)
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            result = await session.run(_DELETE_BY_CHUNK_IDS, chunk_ids=chunk_ids)
            record = await result.single()
        if not record:
            logger.info("【Neo4j】分块图数据已清理（无匹配）| chunk_ids=%s", chunk_ids)
            return {"deleted_chunks": 0, "orphan_entities": []}
        orphan_entities = list(record["orphan_entities"] or [])
        deleted_chunks = int(record["deleted_chunks"] or 0)
        logger.info(
            "【Neo4j】分块图数据已清理 | deleted_chunks=%d | orphan_entities=%d",
            deleted_chunks, len(orphan_entities),
        )
        return {"deleted_chunks": deleted_chunks, "orphan_entities": orphan_entities}

    async def impact_analysis(
        self,
        entity_name: str,
        kb_id: str,
        impact_rules: list[dict] | None = None,
        max_depth: int = 2,
    ) -> dict:
        """影响分析：从给定实体出发做 BFS 图遍历，按影响等级分类返回。

        Args:
            entity_name: 变更的实体名
            kb_id: 知识库 ID
            impact_rules: 关系 → 影响等级映射列表，每项格式：
                {"relation": "dependsOn", "sourceType": "story",
                 "targetType": "story", "impactLevel": "HIGH"}
                未匹配的关系默认：一阶 MEDIUM，二阶 LOW
            max_depth: BFS 扩展深度（默认 2）

        Returns:
            {
                "direct": [{"name", "type", "description"}],
                "high":   [{"name", "type", "description", "relation", "depth", "via_entity"}],
                "medium": [...],
                "low":    [...]
            }
        """
        if not self._settings.enabled:
            logger.debug("【Neo4j】影响分析跳过（未启用）| entity=%s", entity_name)
            return {"direct": [], "high": [], "medium": [], "low": []}

        logger.info(
            "【Neo4j】影响分析开始 | entity=%s | kb_id=%s | max_depth=%d | rules_count=%d",
            entity_name, kb_id, max_depth, len(impact_rules or []),
        )

        # ── 构建关系 → 影响等级快速查找表 ──
        # Key: (relation, sourceType, targetType) 或 (relation, *, *) 通配
        rule_map: dict[tuple[str, str, str], str] = {}
        rule_wildcard: dict[str, str] = {}  # relation → impactLevel（sourceType/targetType 都为空或 * 时）
        if impact_rules:
            for rule in impact_rules:
                rel = rule.get("relation", "")
                src = rule.get("sourceType", "*") or "*"
                tgt = rule.get("targetType", "*") or "*"
                level = rule.get("impactLevel", "MEDIUM")
                if src == "*" and tgt == "*":
                    rule_wildcard[rel] = level
                else:
                    rule_map[(rel, src, tgt)] = level

        def _match_impact(relation: str, source_type: str, target_type: str) -> str:
            """匹配影响等级：精确 → 通配 → 默认。"""
            key = (relation, source_type, target_type)
            if key in rule_map:
                return rule_map[key]
            if relation in rule_wildcard:
                return rule_wildcard[relation]
            return "MEDIUM"  # 默认一阶 MEDIUM

        # 深度衰减映射
        _DEPTH_DECAY = {"HIGH": "MEDIUM", "MEDIUM": "LOW", "LOW": "LOW"}

        driver = await self._get_driver()

        # ── 第 0 层: 查询起始实体 ──
        direct_result: list[dict] = []
        async with driver.session(database=self._settings.database) as session:
            result = await session.run(
                "MATCH (e:Entity {name: $name, kb_id: $kb_id}) "
                "RETURN e.name AS name, e.type AS type, e.description AS description",
                name=entity_name, kb_id=kb_id,
            )
            records = [dict(r) async for r in result]
            direct_result = records

        if not direct_result:
            logger.warning("【Neo4j】影响分析 — 起始实体不存在 | entity=%s", entity_name)
            return {"direct": [], "high": [], "medium": [], "low": []}

        # ── BFS 遍历 ──
        visited: set[tuple[str, str]] = {(entity_name, direct_result[0]["type"])}
        high: list[dict] = []
        medium: list[dict] = []
        low: list[dict] = []

        # 当前层 frontier: [(name, type), ...]
        frontier: list[tuple[str, str, str, str]] = [
            (entity_name, direct_result[0]["type"], "", "")
        ]

        for depth in range(1, max_depth + 1):
            next_frontier: list[tuple[str, str, str, str]] = []
            for src_name, src_type, _prev_rel, _via in frontier:
                async with driver.session(database=self._settings.database) as session:
                    result = await session.run(
                        "MATCH (e:Entity {name: $name, kb_id: $kb_id})-[r:RELATES_TO]-"
                        "(neighbor:Entity) "
                        "WHERE neighbor.kb_id = $kb_id "
                        "RETURN coalesce(r.relation, type(r)) AS relation, neighbor.name AS name, "
                        "neighbor.type AS type, neighbor.description AS description, "
                        "e.name AS source_name, e.type AS source_type",
                        name=src_name, kb_id=kb_id,
                    )
                    for record in [dict(r) async for r in result]:
                        # 确定方向：如果是双向关系，record 中的 source 可能不是我们的 src
                        rel_actual = record["relation"]
                        neighbor_name = record["name"]
                        neighbor_type = record["type"]
                        neighbor_desc = (record.get("description") or "")[:500]
                        actual_source = record["source_name"]
                        actual_source_type = record["source_type"]

                        key = (neighbor_name, neighbor_type)
                        if key in visited:
                            continue
                        visited.add(key)

                        # 匹配影响等级（注意：关系的方向影响 sourceType/targetType 匹配）
                        if actual_source == src_name:
                            # src → neighbor 方向
                            impact = _match_impact(rel_actual, src_type, neighbor_type)
                        else:
                            # neighbor → src 方向（反向关系）
                            impact = _match_impact(rel_actual, neighbor_type, src_type)

                        # 深度衰减
                        if depth >= 2:
                            impact = _DEPTH_DECAY.get(impact, impact)

                        entry = {
                            "name": neighbor_name,
                            "type": neighbor_type,
                            "description": neighbor_desc,
                            "relation": rel_actual,
                            "depth": depth,
                            "via_entity": src_name,
                        }

                        if impact == "HIGH":
                            high.append(entry)
                        elif impact == "MEDIUM":
                            medium.append(entry)
                        else:
                            low.append(entry)

                        next_frontier.append(
                            (neighbor_name, neighbor_type, rel_actual, src_name)
                        )

            frontier = next_frontier
            if not frontier:
                break

        logger.info(
            "【Neo4j】影响分析完成 | entity=%s | depth=%d | direct=%d | "
            "high=%d | medium=%d | low=%d",
            entity_name, max_depth,
            len(direct_result), len(high), len(medium), len(low),
        )
        return {
            "direct": direct_result,
            "high": high,
            "medium": medium,
            "low": low,
        }

    async def graph_stats(
        self,
        kb_id: str,
        *,
        source_kind: str = "inferred",
        source_namespace: str | None = None,
    ) -> dict:
        """查询来源可选的图谱统计；默认值严格保持既有 inferred 图语义。"""
        if not self._settings.enabled:
            logger.debug("【Neo4j】图谱统计跳过（未启用）| kb_id=%s", kb_id)
            return {"entity_count": 0, "relation_type_count": 0, "relation_count": 0}
        queries = []
        if source_kind in {"inferred", "all"}:
            queries.append(_GRAPH_STATS)
        if source_kind in {"declared", "all"}:
            queries.append(_DECLARED_GRAPH_STATS)
        driver = await self._get_driver()
        entity_count = relation_count = 0
        relation_types: set[str] = set()
        async with driver.session(database=self._settings.database) as session:
            for query in queries:
                result = await session.run(query, kb_id=kb_id, source_namespace=source_namespace)
                record = await result.single()
                stats = dict(record) if record else {}
                entity_count += int(stats.get("entity_count", 0) or 0)
                relation_count += int(stats.get("relation_count", 0) or 0)
                relation_types.update(value for value in stats.get("relation_types", []) if value)
        result = {
            "entity_count": entity_count,
            "relation_count": relation_count,
            "relation_type_count": len(relation_types),
        }
        logger.info(
            "【Neo4j】图谱统计结果 | kb_id=%s | source_kind=%s | namespace=%s | entities=%d | relations=%d",
            kb_id, source_kind, source_namespace or "-", entity_count, relation_count,
        )
        return result

    async def list_entity_names(
        self, kb_id: str, *, keyword: str = "", limit: int = 50,
    ) -> list[dict]:
        """列出知识库中的实体名（自动抽取 + 声明式），供前端预设问法补全。"""
        if not self._settings.enabled:
            return []
        term = (keyword or "").strip().lower()
        statements = [
            ("inferred", "MATCH (e:Entity {kb_id: $kb_id}) "
                         "WHERE $term = '' OR toLower(coalesce(e.name, '')) CONTAINS $term "
                         "RETURN DISTINCT e.name AS name, e.type AS type LIMIT $limit"),
            ("declared", "MATCH (e:DeclaredEntity {kb_id: $kb_id}) "
                         "WHERE $term = '' OR toLower(coalesce(e.name, '')) CONTAINS $term "
                         "RETURN DISTINCT e.name AS name, e.external_type AS type LIMIT $limit"),
        ]
        merged: dict[str, dict] = {}
        driver = await self._get_driver()
        async with driver.session(database=self._settings.database) as session:
            for source_kind, stmt in statements:
                result = await session.run(stmt, kb_id=kb_id, term=term, limit=limit)
                async for record in result:
                    name = record.get("name")
                    if not name:
                        continue
                    if name not in merged:
                        merged[name] = {
                            "name": name,
                            "type": record.get("type") or "",
                            "sourceKind": source_kind,
                        }
        return sorted(merged.values(), key=lambda item: item["name"])[:limit]

    async def full_graph(
        self,
        kb_id: str,
        *,
        source_kind: str = "inferred",
        source_namespace: str | None = None,
    ) -> dict:
        """导出来源可选的图谱数据，节点和边均标识 inferred/declared 来源。"""
        if not self._settings.enabled:
            logger.debug("【Neo4j】全量图谱导出跳过（未启用）| kb_id=%s", kb_id)
            return {"nodes": [], "edges": []}
        queries = []
        if source_kind in {"inferred", "all"}:
            queries.append(_FULL_GRAPH_INFERRED)
        if source_kind in {"declared", "all"}:
            queries.append(_FULL_GRAPH_DECLARED)
        driver = await self._get_driver()
        records: list[dict] = []
        async with driver.session(database=self._settings.database) as session:
            for query in queries:
                result = await session.run(query, kb_id=kb_id, source_namespace=source_namespace)
                records.extend([dict(record) async for record in result])

        nodes_map: dict[str, dict] = {}
        edges_set: set[tuple[str, str, str]] = set()
        edges_list: list[dict] = []

        def node_key(record: dict, prefix: str = "source") -> str:
            kind = record.get(f"{prefix}_source_kind") or record.get("source_kind") or "inferred"
            namespace = record.get(f"{prefix}_source_namespace") or record.get("source_namespace") or ""
            external_id = record.get(f"{prefix}_external_id") or ""
            name = record.get(f"{prefix}_name") or ""
            node_type = record.get(f"{prefix}_type") or ""
            identity = external_id or f"{name}|{node_type}"
            return f"{kind}|{namespace}|{identity}"

        def add_node(record: dict, prefix: str = "source") -> str:
            key = node_key(record, prefix)
            if key not in nodes_map:
                kind = record.get(f"{prefix}_source_kind") or record.get("source_kind") or "inferred"
                namespace = record.get(f"{prefix}_source_namespace") or record.get("source_namespace") or ""
                nodes_map[key] = {
                    "id": key,
                    "name": record.get(f"{prefix}_name") or "",
                    "type": record.get(f"{prefix}_type") or "",
                    "description": (record.get(f"{prefix}_description") or "")[:200],
                    "source_kind": kind,
                    "source_namespace": namespace or None,
                    "external_id": record.get(f"{prefix}_external_id") or None,
                }
            return key

        for record in records:
            source_key = add_node(record)
            relation = record.get("relation")
            if relation and record.get("target_name"):
                target_key = add_node(record, "target")
                edge_key = (source_key, str(relation), target_key)
                if edge_key not in edges_set:
                    edges_set.add(edge_key)
                    edges_list.append({
                        "source": source_key,
                        "target": target_key,
                        "relation": relation,
                        "source_kind": record.get("source_kind") or "inferred",
                        "source_namespace": record.get("source_namespace") or None,
                    })
        nodes_list = list(nodes_map.values())
        logger.info(
            "【Neo4j】全量图谱导出完成 | kb_id=%s | source_kind=%s | namespace=%s | nodes=%d | edges=%d",
            kb_id, source_kind, source_namespace or "-", len(nodes_list), len(edges_list),
        )
        return {"nodes": nodes_list, "edges": edges_list}

    async def close(self) -> None:
        if self._driver is not None:
            await self._driver.close()
            self._driver = None
            logger.info("【Neo4j】连接已关闭")
