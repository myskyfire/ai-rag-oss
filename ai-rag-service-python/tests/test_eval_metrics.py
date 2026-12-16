from __future__ import annotations

import pytest

from app.worker.eval.metrics import (
    _percentile,
    compute_aggregate_metrics,
    mrr,
    ndcg_at_k,
    recall_at_k,
    recall_source_contribution,
    zero_result_rate,
)


def test_recall_at_k_normalizes_identifier_types_and_respects_cutoff() -> None:
    assert recall_at_k([1, "2", "3"], ["1", 3], k=2) == 0.5
    assert recall_at_k([1, "2", "3"], ["1", 3], k=3) == 1.0
    assert recall_at_k(["1"], [], k=5) == 0.0
    assert recall_at_k(["1"], ["1"], k=0) == 0.0


def test_ranking_metrics_handle_first_late_and_missing_relevant_results() -> None:
    assert mrr(["x", "hit", "later"], ["hit"]) == 0.5
    assert mrr(["x"], ["hit"]) == 0.0
    assert ndcg_at_k(["hit", "x"], ["hit"], k=2) == 1.0
    assert ndcg_at_k(["x", "hit"], ["hit"], k=2) == pytest.approx(1 / 1.584962500721156)
    assert ndcg_at_k([], ["hit"], k=2) == 0.0


def test_zero_result_and_source_contribution_reflect_recalled_hits() -> None:
    results = [
        {"recalled_count": 0, "hits": []},
        {"recalled_count": 2, "hits": [{"recall_sources": ["vector"]}, {"recall_sources": ["bm25"]}]},
    ]

    assert zero_result_rate(results) == 0.5
    assert recall_source_contribution(results) == {"vector": 0.5, "bm25": 0.5}
    assert recall_source_contribution([]) == {}


def test_aggregate_metrics_calculates_macro_scores_and_latency_percentile() -> None:
    summary = compute_aggregate_metrics(
        [
            {
                "predicted_ids": ["a", "b"],
                "expected_ids": ["a"],
                "recalled_count": 2,
                "hits": [{"recall_sources": ["vector"]}],
                "latency_ms": 10,
            },
            {
                "predicted_ids": ["x"],
                "expected_ids": ["b"],
                "recalled_count": 0,
                "hits": [],
                "latency_ms": 30,
            },
        ],
        k_values=[1],
    )

    assert summary["total_cases"] == 2
    assert summary["zero_result_rate"] == 0.5
    assert summary["recall@1"] == 0.5
    assert summary["ndcg@1"] == 0.5
    assert summary["mrr"] == 0.5
    assert summary["avg_latency_ms"] == 20
    assert summary["p99_latency_ms"] == pytest.approx(29.8)
    assert summary["recall_source_contribution"] == {"vector": 1.0}


def test_percentile_is_safe_for_empty_single_and_unsorted_values() -> None:
    assert _percentile([], 99) == 0.0
    assert _percentile([7], 99) == 7
    assert _percentile([30, 10, 20], 50) == 20
