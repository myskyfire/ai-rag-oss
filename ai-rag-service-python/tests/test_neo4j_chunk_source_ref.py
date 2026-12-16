from __future__ import annotations

from app.infra.neo4j_client import _LINK_ENTITY_CHUNK


def test_entity_chunk_link_persists_source_ref_when_available() -> None:
    assert "SET c.source_ref = CASE" in _LINK_ENTITY_CHUNK
    assert "WHEN link.source_ref IS NOT NULL" in _LINK_ENTITY_CHUNK
    assert "ELSE c.source_ref" in _LINK_ENTITY_CHUNK


def test_entity_chunk_link_remains_compatible_without_source_ref() -> None:
    assert "MERGE (c:Chunk {chunk_id: link.chunk_id})" in _LINK_ENTITY_CHUNK
    assert "ON CREATE SET c.text = link.chunk_text, c.kb_id = link.kb_id, c.item_id = link.item_id" in _LINK_ENTITY_CHUNK
