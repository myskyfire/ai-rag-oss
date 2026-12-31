"""三端副本集合级一致性对比（纯函数，无基础设施依赖）。

背景：`/reconcile/single` 原先只比较 MySQL / OpenSearch / 向量库三端「数量」。
数量相等但 chunk 集合不同（同数不同块，例如删 A 漏删、写 B 漏写）时计数法
完全看不出漂移。本模块以 MySQL active `chunk_id` 集合为真相，给出与 ES、
向量库的集合差集样本，供 Java 一致性巡检调度器判断是否需要重建索引。

约定：
- 任一端传入 ``None`` 表示「该端无法列举」（不支持列 ID / 超过上限 / 调用异常），
  此时 ``set_comparable=False``，``consistent=True`` —— 不把不可判定误报成漂移，
  调用方回退为计数对比结论。
- 返回的差异 ID 列表排序后截断到 ``sample_limit``，仅用于诊断日志，不追求全量。
"""

from __future__ import annotations

from collections.abc import Iterable

DEFAULT_SAMPLE_LIMIT = 10


def _to_set(ids: Iterable[str] | None) -> set[str] | None:
    if ids is None:
        return None
    return {str(chunk_id) for chunk_id in ids if chunk_id}


def diff_replica_sets(
    mysql_ids: Iterable[str] | None,
    es_ids: Iterable[str] | None,
    vector_ids: Iterable[str] | None,
    *,
    sample_limit: int = DEFAULT_SAMPLE_LIMIT,
) -> dict:
    """对比 MySQL / OpenSearch / 向量库三端 chunk_id 集合。

    Args:
        mysql_ids: MySQL active 分块的 chunk_id 列表（真相源）。
        es_ids: OpenSearch 中该 item 的 chunk_id 列表。
        vector_ids: 向量库中该 item 的 chunk_id 列表。
        sample_limit: 每类差异最多返回的样本数（非负）。

    Returns:
        字典，键：
        - ``set_comparable``: 三端是否都成功列举
        - ``consistent``: 集合是否完全一致（不可判定时恒为 True）
        - ``missing_in_es`` / ``extra_in_es``: 相对 MySQL 缺失 / 多余的 ES 侧 chunk_id
        - ``missing_in_vector`` / ``extra_in_vector``: 向量库侧缺失 / 多余
    """
    mysql_set = _to_set(mysql_ids)
    es_set = _to_set(es_ids)
    vector_set = _to_set(vector_ids)

    if mysql_set is None or es_set is None or vector_set is None:
        return {
            "set_comparable": False,
            "consistent": True,
            "missing_in_es": [],
            "extra_in_es": [],
            "missing_in_vector": [],
            "extra_in_vector": [],
        }

    limit = max(int(sample_limit), 0)
    missing_in_es = sorted(mysql_set - es_set)[:limit]
    extra_in_es = sorted(es_set - mysql_set)[:limit]
    missing_in_vector = sorted(mysql_set - vector_set)[:limit]
    extra_in_vector = sorted(vector_set - mysql_set)[:limit]

    consistent = not (missing_in_es or extra_in_es or missing_in_vector or extra_in_vector)
    return {
        "set_comparable": True,
        "consistent": consistent,
        "missing_in_es": missing_in_es,
        "extra_in_es": extra_in_es,
        "missing_in_vector": missing_in_vector,
        "extra_in_vector": extra_in_vector,
    }