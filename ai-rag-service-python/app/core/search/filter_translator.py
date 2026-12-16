"""
搜索过滤转换器：将白名单过滤条件转换为 Qdrant 和 OpenSearch DSL。

P1 功能：支持平台定义的白名单字段过滤。
P2.1 起：未知字段/未知操作符严格拒绝（抛 ValueError），不再静默跳过，
与 Java 侧 SearchFilterWhitelist 对齐。
"""

import logging
from typing import Any

logger = logging.getLogger(__name__)

# 过滤字段白名单（与 Java 侧保持一致）
FILTER_WHITELIST = {
    "knowledgeTypes",      # 知识库类型
    "kbIds",              # 知识库ID
    "teamIds",            # 团队ID
    "tags",               # 标签
    "createdAtRange",     # 创建时间范围
    "updatedAtRange",     # 更新时间范围
    "status",             # 状态
    "visibility",         # 可见性
    "parentId",           # 父文件夹ID
    "extAttrs",           # 扩展属性
}

# 过滤操作符白名单
FILTER_OPERATOR_WHITELIST = {
    "eq",                 # 等值匹配
    "in",                 # 列表匹配（OR 语义）
    "range",              # 范围匹配（仅时间范围字段）
    "contains",           # 包含匹配（仅 tags 数组字段）
    "all",                # 全部匹配（AND 语义，tags/teamIds 数组字段）
}

# 排序字段白名单
SORT_WHITELIST = {
    "score",              # 相关性分数
    "rerankScore",        # rerank分数
    "updatedAt",          # 更新时间
    "createdAt",          # 创建时间
    "verified",           # 验证标记
    "referenceCount",     # 引用计数
}


def _validate_filter_item(filter_item: dict) -> None:
    """校验单个过滤条件项，未知字段/操作符抛 ValueError。"""
    field = filter_item.get("field")
    operator = filter_item.get("operator", "eq")
    if field not in FILTER_WHITELIST:
        raise ValueError(f"Unknown filter field: {field}")
    if operator not in FILTER_OPERATOR_WHITELIST:
        raise ValueError(f"Unknown filter operator: {operator}")


class FilterTranslator:
    """将过滤条件转换为搜索引擎 DSL。"""

    @staticmethod
    def to_qdrant_filter(filters: list[dict]) -> dict | None:
        """
        将过滤条件转换为 Qdrant filter。

        Qdrant filter 结构：
        {
            "must": [...],
            "must_not": [...],
            "should": [...]
        }

        未知字段/操作符抛 ValueError。
        """
        if not filters:
            return None

        must_conditions = []

        for filter_item in filters:
            _validate_filter_item(filter_item)
            field = filter_item.get("field")
            operator = filter_item.get("operator", "eq")
            value = filter_item.get("value")

            condition = FilterTranslator._build_qdrant_condition(field, operator, value)
            if condition:
                must_conditions.append(condition)

        if not must_conditions:
            return None

        return {"must": must_conditions}

    @staticmethod
    def to_opensearch_filter(filters: list[dict]) -> dict | None:
        """
        将过滤条件转换为 OpenSearch query 中的 filter 段。

        OpenSearch bool query filter 结构：
        {
            "bool": {
                "must": [...],
                "must_not": [...],
                "filter": [...]
            }
        }

        未知字段/操作符抛 ValueError。
        """
        if not filters:
            return None

        must_conditions = []

        for filter_item in filters:
            _validate_filter_item(filter_item)
            field = filter_item.get("field")
            operator = filter_item.get("operator", "eq")
            value = filter_item.get("value")

            condition = FilterTranslator._build_opensearch_condition(field, operator, value)
            if condition:
                must_conditions.append(condition)

        if not must_conditions:
            return None

        return {"bool": {"must": must_conditions}}

    @staticmethod
    def _build_qdrant_condition(field: str, operator: str, value: Any) -> dict | None:
        """构建单个 Qdrant 过滤条件。"""
        
        if field == "knowledgeTypes":
            # 映射到 kb_item_chunk.knowledge_type
            if operator == "in" and isinstance(value, list):
                return {
                    "key": "knowledge_type",
                    "match": {"any": value}
                }
            elif operator == "eq":
                return {
                    "key": "knowledge_type",
                    "match": {"value": value}
                }

        elif field == "kbIds":
            # 映射到 kb_item_chunk.kb_id
            if operator == "in" and isinstance(value, list):
                return {
                    "key": "kb_id",
                    "match": {"any": value}
                }

        elif field == "teamIds":
            # 映射到 kb_item_chunk.team_id（F1：白名单已声明，补齐实现）
            if operator in ("in", "all") and isinstance(value, list):
                return {"key": "team_id", "match": {"any": value}}
            elif operator == "eq":
                return {"key": "team_id", "match": {"value": value}}

        elif field == "parentId":
            # 映射到 kb_item_chunk.parent_id（F1：文件夹范围过滤）
            if operator == "eq":
                return {"key": "parent_id", "match": {"value": value}}

        elif field == "tags":
            # 映射到 kb_item_chunk.tags（数组字段）
            if isinstance(value, dict):
                # 布尔组合（F11）：{all:[...], any:[...], not:[...]}（须先于 eq 判断）
                return FilterTranslator._build_qdrant_tags_bool(value)
            elif operator == "in" and isinstance(value, list):
                # OR 语义：命中任意标签
                return {"key": "tags", "match": {"any": value}}
            elif operator in ("contains", "eq"):
                # 单标签包含
                return {"key": "tags", "match": {"value": value}}
            elif operator == "all" and isinstance(value, list):
                # AND 语义（F11）：每个标签都必须命中 → 多个 must 条件
                return {"must": [{"key": "tags", "match": {"value": t}} for t in value]}

        elif field == "status":
            # 映射到 kb_item_chunk.status
            if operator == "eq":
                return {
                    "key": "status",
                    "match": {"value": value}
                }

        elif field == "visibility":
            # 映射到 kb_item_chunk.visibility
            if operator == "eq":
                return {
                    "key": "visibility",
                    "match": {"value": value}
                }

        elif field in ("createdAtRange", "updatedAtRange"):
            # F1：补齐时间范围过滤（Qdrant payload range）
            if operator == "range" and isinstance(value, dict):
                rng: dict = {}
                if "from" in value and value["from"] is not None:
                    rng["gte"] = value["from"]
                if "to" in value and value["to"] is not None:
                    rng["lte"] = value["to"]
                if rng:
                    key = "created_at" if field == "createdAtRange" else "updated_at"
                    return {"key": key, "range": rng}

        elif field == "extAttrs":
            return FilterTranslator._build_qdrant_ext_attrs_condition(value)

        logger.debug("【Qdrant过滤】暂不支持的字段组合 | field=%s | operator=%s", field, operator)
        return None

    @staticmethod
    def _build_qdrant_tags_bool(value: dict) -> dict | None:
        """F11：标签布尔组合 {all:[...], any:[...], not:[...]} → Qdrant must/should/must_not。"""
        must = [{"key": "tags", "match": {"value": t}} for t in (value.get("all") or [])]
        any_tags = value.get("any") or []
        not_tags = value.get("not") or []
        clause: dict = {}
        if must:
            clause["must"] = must
        if any_tags:
            clause["should"] = [{"key": "tags", "match": {"value": t}} for t in any_tags]
            clause["min_should"] = 1
        if not_tags:
            clause["must_not"] = [{"key": "tags", "match": {"value": t}} for t in not_tags]
        return clause if clause else None

    @staticmethod
    def _build_qdrant_ext_attrs_condition(value: Any) -> dict | None:
        """构建 ext_attrs 的 Qdrant 过滤条件。

        ext_attrs 在 Qdrant payload 中以独立字段存储，支持等值匹配和 in 列表匹配。
        示例: {"severity":"P0","module":"order"} → must match both fields in nested ext_attrs.
        """
        if not isinstance(value, dict):
            logger.warning("【Qdrant过滤】ext_attrs 值非 object，忽略 | value=%s", value)
            return None

        conditions = []
        for k, v in value.items():
            field_key = f"ext_attrs.{k}"
            if isinstance(v, list):
                conditions.append({"key": field_key, "match": {"any": v}})
            else:
                conditions.append({"key": field_key, "match": {"value": v}})

        if len(conditions) == 1:
            return conditions[0]
        return {"must": conditions}

    @staticmethod
    def _build_opensearch_ext_attrs_condition(value: Any) -> dict | None:
        """构建 ext_attrs 的 OpenSearch 过滤条件。

        示例: {"severity":"P0","module":"order"} → nested bool must.
        """
        if not isinstance(value, dict):
            logger.warning("【OpenSearch过滤】ext_attrs 值非 object，忽略 | value=%s", value)
            return None

        conditions = []
        for k, v in value.items():
            field_key = f"ext_attrs.{k}"
            if isinstance(v, list):
                conditions.append({"terms": {field_key: v}})
            else:
                conditions.append({"term": {field_key: v}})

        if len(conditions) == 1:
            return conditions[0]
        return {"bool": {"must": conditions}}

    @staticmethod
    def _build_opensearch_condition(field: str, operator: str, value: Any) -> dict | None:
        """构建单个 OpenSearch 过滤条件。"""
        
        if field == "knowledgeTypes":
            # 映射到 chunk_index 的 knowledge_type 字段
            if operator == "in" and isinstance(value, list):
                return {"terms": {"knowledge_type": value}}
            elif operator == "eq":
                return {"term": {"knowledge_type": {"value": value}}}

        elif field == "kbIds":
            # 映射到 kb_id 字段
            if operator == "in" and isinstance(value, list):
                return {"terms": {"kb_id": value}}
            elif operator == "eq":
                return {"term": {"kb_id": {"value": value}}}

        elif field == "teamIds":
            # F1：补齐 team_id 过滤
            if operator in ("in", "all") and isinstance(value, list):
                return {"terms": {"team_id": value}}
            elif operator == "eq":
                return {"term": {"team_id": {"value": value}}}

        elif field == "parentId":
            # F1：文件夹范围过滤
            if operator == "eq":
                return {"term": {"parent_id": {"value": value}}}

        elif field == "tags":
            # 映射到 tags 字段（keyword 数组）
            if isinstance(value, dict):
                return FilterTranslator._build_opensearch_tags_bool(value)
            elif operator == "in" and isinstance(value, list):
                return {"terms": {"tags": value}}
            elif operator in ("contains", "eq"):
                return {"term": {"tags": {"value": value}}}
            elif operator == "all" and isinstance(value, list):
                # AND 语义（F11）：每个标签 term 都必须命中
                return {"bool": {"must": [{"term": {"tags": {"value": t}}} for t in value]}}

        elif field == "status":
            # 映射到 status 字段
            if operator == "eq":
                return {"term": {"status": {"value": value}}}

        elif field == "visibility":
            # 映射到 visibility 字段
            if operator == "eq":
                return {"term": {"visibility": {"value": value}}}

        elif field in ("createdAtRange", "updatedAtRange"):
            # 时间范围过滤（F1：补齐 updatedAtRange）
            if operator == "range" and isinstance(value, dict):
                range_filter = {}
                if "from" in value and value["from"] is not None:
                    range_filter["gte"] = value["from"]
                if "to" in value and value["to"] is not None:
                    range_filter["lte"] = value["to"]
                if range_filter:
                    key = "created_at" if field == "createdAtRange" else "updated_at"
                    return {"range": {key: range_filter}}

        elif field == "extAttrs":
            return FilterTranslator._build_opensearch_ext_attrs_condition(value)

        logger.debug("【OpenSearch过滤】暂不支持的字段组合 | field=%s | operator=%s", field, operator)
        return None

    @staticmethod
    def _build_opensearch_tags_bool(value: dict) -> dict | None:
        """F11：标签布尔组合 → OpenSearch bool 子句。"""
        must = [{"term": {"tags": {"value": t}}} for t in (value.get("all") or [])]
        any_tags = value.get("any") or []
        not_tags = value.get("not") or []
        clause: dict = {"must": must} if must else {}
        if any_tags:
            clause["should"] = [{"term": {"tags": {"value": t}}} for t in any_tags]
            clause["minimum_should_match"] = 1
        if not_tags:
            clause["must_not"] = [{"term": {"tags": {"value": t}}} for t in not_tags]
        return {"bool": clause} if clause else None
