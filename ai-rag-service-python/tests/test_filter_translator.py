from __future__ import annotations

import pytest

from app.core.search.filter_translator import FilterTranslator


def test_qdrant_filter_translates_supported_fields_and_ext_attrs() -> None:
    result = FilterTranslator.to_qdrant_filter(
        [
            {"field": "knowledgeTypes", "operator": "in", "value": ["document", "faq"]},
            {"field": "kbIds", "operator": "in", "value": ["101", "102"]},
            {"field": "status", "value": "published"},
            {"field": "extAttrs", "value": {"severity": "P0", "modules": ["order", "points"]}},
        ]
    )

    assert result == {
        "must": [
            {"key": "knowledge_type", "match": {"any": ["document", "faq"]}},
            {"key": "kb_id", "match": {"any": ["101", "102"]}},
            {"key": "status", "match": {"value": "published"}},
            {
                "must": [
                    {"key": "ext_attrs.severity", "match": {"value": "P0"}},
                    {"key": "ext_attrs.modules", "match": {"any": ["order", "points"]}},
                ]
            },
        ]
    }


def test_opensearch_filter_translates_ranges_and_ext_attrs() -> None:
    result = FilterTranslator.to_opensearch_filter(
        [
            {"field": "kbIds", "operator": "eq", "value": "101"},
            {
                "field": "createdAtRange",
                "operator": "range",
                "value": {"from": "2026-01-01", "to": "2026-01-31"},
            },
            {"field": "extAttrs", "value": {"severity": "P1", "systems": ["rag"]}},
        ]
    )

    assert result == {
        "bool": {
            "must": [
                {"term": {"kb_id": {"value": "101"}}},
                {"range": {"created_at": {"gte": "2026-01-01", "lte": "2026-01-31"}}},
                {
                    "bool": {
                        "must": [
                            {"term": {"ext_attrs.severity": "P1"}},
                            {"terms": {"ext_attrs.systems": ["rag"]}},
                        ]
                    }
                },
            ]
        }
    }


def test_filters_reject_unknown_or_invalid_combinations_without_leaking_fields() -> None:
    filters = [
        {"field": "secretField", "operator": "eq", "value": "should-not-pass"},
        {"field": "tags", "operator": "eq", "value": "not-a-list"},
        {"field": "createdAtRange", "operator": "range", "value": {}},
        {"field": "extAttrs", "value": "not-an-object"},
    ]

    assert FilterTranslator.to_qdrant_filter([]) is None
    assert FilterTranslator.to_opensearch_filter(None) is None

    # 未知字段/操作符不再静默跳过，而是抛出 ValueError（P2.1 严格拒绝）。
    with pytest.raises(ValueError):
        FilterTranslator.to_qdrant_filter([{"field": "secretField", "operator": "eq", "value": "x"}])
    with pytest.raises(ValueError):
        FilterTranslator.to_qdrant_filter([{"field": "tags", "operator": "regex", "value": "x"}])
    with pytest.raises(ValueError):
        FilterTranslator.to_opensearch_filter([{"field": "secretField", "operator": "eq", "value": "x"}])
    with pytest.raises(ValueError):
        FilterTranslator.to_opensearch_filter([{"field": "tags", "operator": "regex", "value": "x"}])
