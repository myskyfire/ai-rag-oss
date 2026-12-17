"""
评测指标计算（纯函数，无副作用）。

支持的指标：
- recall@k — 召回率@k
- mrr — Mean Reciprocal Rank
- ndcg@k — Normalized Discounted Cumulative Gain
- zero_result_rate — 检索零结果率
- recall_source_contribution — 各路召回贡献率
- aggregate_answer_metrics — 答案质量聚合（faithfulness/幻觉率/相关度，answer 模式）
"""

import json
import math
import logging

logger = logging.getLogger(__name__)


def recall_at_k(predicted_ids: list[str], expected_ids: list[str], k: int = 5) -> float:
    """计算 recall@k。

    recall@k = |predicted[:k] ∩ expected| / |expected|

    Args:
        predicted_ids: 系统召回的 chunk_id / doc_id 列表（按分数降序排列）
        expected_ids: 标注的相关 chunk_id / doc_id 列表
        k: 只看前 k 个结果

    Returns:
        recall@k 值，范围 [0, 1]；expected 为空时返回 0.0
    """
    if not expected_ids:
        return 0.0
    if not predicted_ids or k <= 0:
        return 0.0

    expected_set = {str(e) for e in expected_ids}
    top_k = [str(p) for p in predicted_ids[:k]]
    hits = sum(1 for pid in top_k if pid in expected_set)
    return hits / len(expected_set)


def mrr(predicted_ids: list[str], expected_ids: list[str]) -> float:
    """计算 MRR (Mean Reciprocal Rank)。

    MRR = 1 / rank_of_first_relevant_hit
    如果没有命中，返回 0。

    Args:
        predicted_ids: 系统召回的 chunk_id / doc_id 列表（按分数降序排列）
        expected_ids: 标注的相关 chunk_id / doc_id 列表

    Returns:
        MRR 值，范围 [0, 1]
    """
    if not predicted_ids or not expected_ids:
        return 0.0

    expected_set = {str(e) for e in expected_ids}
    for idx, pid in enumerate(predicted_ids, start=1):
        if str(pid) in expected_set:
            return 1.0 / idx
    return 0.0


def ndcg_at_k(predicted_ids: list[str], expected_ids: list[str], k: int = 10) -> float:
    """计算 nDCG@k (Normalized Discounted Cumulative Gain)。

    DCG@k = Σ(i=1..k) (rel_i / log2(i+1))
    其中 rel_i = 1 如果第 i 个结果在 expected 中，否则 0。
    iDCG 为 ideal DCG（前 k 个位置全是相关结果）。

    Args:
        predicted_ids: 系统召回的 chunk_id / doc_id 列表（按分数降序排列）
        expected_ids: 标注的相关 chunk_id / doc_id 列表
        k: 只看前 k 个结果

    Returns:
        nDCG@k 值，范围 [0, 1]；expected 为空时返回 0.0
    """
    if not expected_ids or not predicted_ids or k <= 0:
        return 0.0

    expected_set = {str(e) for e in expected_ids}
    top_k = predicted_ids[:k]

    # DCG
    dcg = 0.0
    for i, pid in enumerate(top_k, start=1):
        if str(pid) in expected_set:
            dcg += 1.0 / math.log2(i + 1)

    # iDCG — ideal: all |expected| relevant items at the top positions
    ideal_relevant = min(len(expected_set), k)
    idcg = 0.0
    for i in range(1, ideal_relevant + 1):
        idcg += 1.0 / math.log2(i + 1)

    if idcg == 0.0:
        return 0.0

    return dcg / idcg


def zero_result_rate(results: list[dict]) -> float:
    """计算检索零结果率。

    Args:
        results: 每个用例的检索结果列表，每项至少包含 "recalled_count" (int) 字段

    Returns:
        零结果率，范围 [0, 1]
    """
    if not results:
        return 0.0
    zero_count = sum(1 for r in results if r.get("recalled_count", 0) == 0)
    return zero_count / len(results)


def recall_source_contribution(results: list[dict]) -> dict[str, float]:
    """计算各路召回贡献率。

    遍历所有用例的命中 chunk，统计每个 recall_source 的贡献比例。

    Args:
        results: 每个用例的检索结果列表，每项至少包含 "hits" (list[dict]) 字段，
                 每个 hit 需有 "recall_sources" (list[str]) 字段

    Returns:
        {"vector": 0.45, "bm25": 0.30, "title": 0.15, "entity": 0.10, ...}
        各来源的贡献占比（总和为 1.0）
    """
    source_counts: dict[str, int] = {}
    total = 0

    for result in results:
        hits = result.get("hits", [])
        for hit in hits:
            sources = hit.get("recall_sources", [])
            if not sources:
                continue
            for src in sources:
                source_counts[src] = source_counts.get(src, 0) + 1
            total += 1

    if total == 0:
        return {}

    return {src: count / total for src, count in source_counts.items()}


def compute_aggregate_metrics(per_case_results: list[dict], k_values: list[int] | None = None) -> dict:
    """从逐用例结果计算聚合指标汇总。

    Args:
        per_case_results: 每个用例的评测结果列表，每项包含：
            - predicted_ids: list[str]
            - expected_ids: list[str]
            - hits: list[dict] (with recall_sources)
            - recalled_count: int
        k_values: 要计算的 k 值列表，默认 [5, 10]

    Returns:
        dict: 聚合指标（可序列化为 JSON）
    """
    if k_values is None:
        k_values = [5, 10]

    summary: dict = {
        "total_cases": len(per_case_results),
        "zero_result_rate": zero_result_rate(per_case_results),
        "recall_source_contribution": recall_source_contribution(per_case_results),
    }

    # recall@k 和 ndcg@k 的宏平均
    for k in k_values:
        recall_values = []
        ndcg_values = []
        mrr_values = []
        for r in per_case_results:
            predicted = r.get("predicted_ids", [])
            expected = r.get("expected_ids", [])
            recall_values.append(recall_at_k(predicted, expected, k))
            ndcg_values.append(ndcg_at_k(predicted, expected, k))

        summary[f"recall@{k}"] = _safe_mean(recall_values)
        summary[f"ndcg@{k}"] = _safe_mean(ndcg_values)

    # MRR 独立计算（与 k 无关）
    mrr_values = []
    for r in per_case_results:
        predicted = r.get("predicted_ids", [])
        expected = r.get("expected_ids", [])
        mrr_values.append(mrr(predicted, expected))
    summary["mrr"] = _safe_mean(mrr_values)

    # 延迟统计
    latencies = [r.get("latency_ms", 0) or 0 for r in per_case_results]
    if latencies:
        summary["avg_latency_ms"] = sum(latencies) / len(latencies)
        summary["p99_latency_ms"] = _percentile(latencies, 99)

    return summary


def _safe_mean(values: list[float]) -> float:
    """安全均值。"""
    if not values:
        return 0.0
    return sum(values) / len(values)


def _percentile(values: list[float], p: float) -> float:
    """计算百分位数（线性插值）。"""
    if not values:
        return 0.0
    sorted_vals = sorted(values)
    k = (p / 100.0) * (len(sorted_vals) - 1)
    f = int(k)
    c = k - f
    if f + 1 < len(sorted_vals):
        return sorted_vals[f] + c * (sorted_vals[f + 1] - sorted_vals[f])
    return sorted_vals[f]


def aggregate_answer_metrics(per_case_results: list[dict]) -> dict:
    """聚合答案质量指标（answer 模式）。

    只统计判官成功产出（answer_metrics_json 中 judge_found=true）且未报错的用例，
    避免把判官失败时的占位 0 值拉低均值。这些指标默认不进门禁阈值，
    仅作为上报信号（Java EvalGate 未配置对应键 → report_only）。
    """
    faith_values: list[float] = []
    hallucination_values: list[float] = []
    relevancy_values: list[float] = []
    judged = 0

    for r in per_case_results:
        if r.get("error"):
            continue
        detail = r.get("answer_metrics_json")
        obj: dict | None = None
        if isinstance(detail, str):
            try:
                obj = json.loads(detail)
            except (json.JSONDecodeError, TypeError):
                obj = None
        elif isinstance(detail, dict):
            obj = detail
        # judge_found 缺失时，退回看数值键是否显式存在（兼容直接传 dict 的调用方）
        found = (obj or {}).get("judge_found", None)
        if found is False:
            continue
        faith = r.get("faithfulness")
        rel = r.get("answer_relevancy")
        if faith is None or rel is None:
            continue
        try:
            f, h, rv = float(faith), float(r.get("hallucination_rate", 0.0)), float(rel)
        except (TypeError, ValueError):
            continue
        faith_values.append(f)
        hallucination_values.append(h)
        relevancy_values.append(rv)
        judged += 1

    return {
        "faithfulness": round(_safe_mean(faith_values), 6),
        "hallucination_rate": round(_safe_mean(hallucination_values), 6),
        "answer_relevancy": round(_safe_mean(relevancy_values), 6),
        "judged_cases": judged,
    }
