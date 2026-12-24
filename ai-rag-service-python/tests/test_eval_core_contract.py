"""评测内核契约测试：证明匹配与 itemId/chunkNo/切分边界无关。

源真相是 ai-rag-doc/eval-assets/eval-kit/test_eval_core.py（构建期 eval-kit）；
服务端执行副本为 app.worker.eval.portable_eval（CI 与开源镜像只含服务端副本）。
本文件即前者的服务端移植，二者保持同源：改内核口径时先改 eval-kit 原件与
其 contract test，再同步 portable_eval 与本文件。

用 pytest 运行：
  cd ai-rag-service-python
  python -m pytest tests/test_eval_core_contract.py -q
"""
from app.worker.eval.portable_eval import norm, hit_matches, evaluate_case, aggregate


ANCHOR = {
    "doc": "R",
    "doc_key": "rag-retrieval-qa-chain",
    "section": "9.1.2 检索载体",
    "fingerprint": norm("- Qdrant - 数据来源主要是 `kb_item_chunk`"),
    "full_norm": norm("- Qdrant - 数据来源主要是 `kb_item_chunk`"),
}


def test_norm_strips_formatting():
    assert norm("  Qdrant\n数据来源主要是 `kb_item_chunk`  ") == ANCHOR["fingerprint"]


def test_match_ignores_chunk_number_and_item_id():
    """同一段正文：chunkNo=21 或 999、有无 itemId，都应命中。"""
    h1 = {"doc": "R", "text": "- Qdrant\n- 数据来源主要是 `kb_item_chunk`"}
    h2 = {"doc": "R", "text": "...前文... Qdrant 数据来源主要是 kb_item_chunk ...后文..."}
    assert hit_matches(h1, ANCHOR)
    assert hit_matches(h2, ANCHOR)


def test_match_requires_same_doc():
    h = {"doc": "P", "text": "- Qdrant\n- 数据来源主要是 `kb_item_chunk`"}
    assert not hit_matches(h, ANCHOR)


def test_match_fuzzy_on_rewording():
    h = {"doc": "R", "text": "向量检索载体采用 Qdrant，其数据来源主要为 kb_item_chunk 表"}
    assert hit_matches(h, ANCHOR)


def test_no_match_unrelated_text():
    assert not hit_matches({"doc": "R", "text": "权限模型使用 RBAC 与 ABAC"}, ANCHOR)


def test_evaluate_case_metrics_independent_of_chunk_id():
    case = {"id": "t1", "q": "q", "cat": "simple",
            "expected": ["a1"], "forbidden": ["a2"]}
    anchors = {
        "a1": ANCHOR,
        "a2": {"doc": "R", "fingerprint": norm("GraphRAG 实体锚定第四路召回")},
    }
    # 目标在第2位，forbidden 在第3位；chunkNo 字段刻意给乱序数字
    hits = [
        {"doc": "R", "text": "无关内容"},
        {"doc": "R", "text": "- Qdrant - 数据来源主要是 kb_item_chunk"},
        {"doc": "R", "text": "GraphRAG 实体锚定第四路召回"},
    ]
    r = evaluate_case(case, hits, anchors, k=10)
    assert r["hit"] is True
    assert r["mrr"] == 0.5
    assert r["r10"] == 1.0
    assert r["forbidden_hit"] == ["a2"]


def test_aggregate_shape():
    rows = [
        {"cat": "simple", "hit": True, "r5": 1.0, "r10": 1.0, "mrr": 1.0, "ndcg": 1.0,
         "forbidden_hit": [], "has_forbidden": False},
        {"cat": "simple", "hit": False, "r5": 0.0, "r10": 0.0, "mrr": 0.0, "ndcg": 0.0,
         "forbidden_hit": ["x"], "has_forbidden": True},
    ]
    s = aggregate(rows)
    assert s["overall"]["hit@10"] == 0.5
    assert s["by_category"]["simple"]["n"] == 2
    assert s["by_category"]["simple"]["forbidden_hit_rate"] == 0.5
