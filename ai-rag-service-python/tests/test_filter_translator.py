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


# ===== F1：白名单已声明但此前未实现的字段，补齐后必须下推引擎 =====

def test_f1_qdrant_team_parent_and_time_range() -> None:
    result = FilterTranslator.to_qdrant_filter([
        {"field": "teamIds", "operator": "in", "value": [10, 20]},
        {"field": "parentId", "operator": "eq", "value": "folder-1"},
        {"field": "createdAtRange", "operator": "range", "value": {"from": "2026-01-01", "to": "2026-02-01"}},
        {"field": "updatedAtRange", "operator": "range", "value": {"from": "2026-03-01"}},
    ])
    assert result == {"must": [
        {"key": "team_id", "match": {"any": [10, 20]}},
        {"key": "parent_id", "match": {"value": "folder-1"}},
        {"key": "created_at", "range": {"gte": "2026-01-01", "lte": "2026-02-01"}},
        {"key": "updated_at", "range": {"gte": "2026-03-01"}},
    ]}


def test_f1_opensearch_team_parent_and_updated_range() -> None:
    result = FilterTranslator.to_opensearch_filter([
        {"field": "teamIds", "operator": "in", "value": [10, 20]},
        {"field": "parentId", "operator": "eq", "value": "folder-1"},
        {"field": "updatedAtRange", "operator": "range", "value": {"to": "2026-06-01"}},
    ])
    assert result == {"bool": {"must": [
        {"terms": {"team_id": [10, 20]}},
        {"term": {"parent_id": {"value": "folder-1"}}},
        {"range": {"updated_at": {"lte": "2026-06-01"}}},
    ]}}


# ===== F11：标签 AND / 布尔（下推为引擎精确过滤，非 Top-K 交集） =====

def test_f11_qdrant_tags_contains_and_all_and_bool() -> None:
    # contains 单值
    single = FilterTranslator.to_qdrant_filter([
        {"field": "tags", "operator": "contains", "value": "合同"},
    ])
    assert single == {"must": [{"key": "tags", "match": {"value": "合同"}}]}

    # all = AND（下推为嵌套 must，Qdrant 语义为“两个标签都命中”）
    together = FilterTranslator.to_qdrant_filter([
        {"field": "tags", "operator": "all", "value": ["合同", "采购"]},
    ])
    assert together == {"must": [
        {"must": [
            {"key": "tags", "match": {"value": "合同"}},
            {"key": "tags", "match": {"value": "采购"}},
        ]}
    ]}

    # 布尔：all + any + not
    bool_filter = FilterTranslator.to_qdrant_filter([
        {"field": "tags", "value": {"all": ["合同"], "any": ["采购", "法务"], "not": ["草稿"]}},
    ])
    assert bool_filter == {"must": [{
        "must": [{"key": "tags", "match": {"value": "合同"}}],
        "should": [
            {"key": "tags", "match": {"value": "采购"}},
            {"key": "tags", "match": {"value": "法务"}},
        ],
        "min_should": 1,
        "must_not": [{"key": "tags", "match": {"value": "草稿"}}],
    }]}


def test_f11_opensearch_tags_and_bool() -> None:
    together = FilterTranslator.to_opensearch_filter([
        {"field": "tags", "operator": "all", "value": ["合同", "采购"]},
    ])
    assert together == {"bool": {"must": [
        {"bool": {"must": [
            {"term": {"tags": {"value": "合同"}}},
            {"term": {"tags": {"value": "采购"}}},
        ]}}
    ]}}

    bool_filter = FilterTranslator.to_opensearch_filter([
        {"field": "tags", "value": {"all": ["合同"], "not": ["草稿"]}},
    ])
    assert bool_filter == {"bool": {"must": [
        {"bool": {
            "must": [{"term": {"tags": {"value": "合同"}}}],
            "must_not": [{"term": {"tags": {"value": "草稿"}}}],
        }}
    ]}}


def test_all_operator_is_whitelisted() -> None:
    # all 必须在白名单内，否则严格校验会拒绝 F11 的 AND 语义
    assert FilterTranslator.to_qdrant_filter([
        {"field": "tags", "operator": "all", "value": ["a", "b"]},
    ]) is not None
