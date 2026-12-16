"""系统无关的检索评测内核（服务端执行副本）。

【单一真相源】本文件同步自 ai-rag-doc/eval-assets/eval-kit/eval_core.py。
修改口径时必须先改 eval-kit 原件并跑 contract test，再同步到此副本。
eval-kit 负责构建 gold 与命令行回放，本副本供 EvalRunner 的 anchor 模式在线执行。

不含任何 HTTP、认证、向量库、chunkNo、itemId —— 只做三件事：
1. norm(): 文本规范化（唯一实现，构建期与评测期共用，避免口径漂移）
2. match(): 判定一个统一 hit 是否命中一个语义 anchor
3. evaluate(): 按统一契约计算指标（与 stage0/1 口径一致）

用法（通常由 run_portable.py 调用，不直接使用）：
    from eval_core import norm, hit_matches, evaluate_case, aggregate
"""
import re
import math
from difflib import SequenceMatcher

_PUNCT = re.compile(r"[ \t\r\n\u3000]+")
_SYMBOLS = re.compile(r"[*_#>`|\[\]()（）:：,，。.、;；!！?？\-—+~·'\"《》【】]+")

SIM_THRESHOLD = 0.60


def norm(text: str) -> str:
    """文本规范化：去空白、标点、markdown 符号，转小写。
    构建 gold 指纹与评测 hit 文本 MUST 共用本函数，否则指纹无法匹配。"""
    s = _PUNCT.sub("", text or "")
    s = _SYMBOLS.sub("", s)
    return s.lower()


def hit_matches(hit: dict, anchor: dict) -> bool:
    """判定统一 hit 是否命中语义 anchor。

    - 文档必须一致（逻辑键）
    - fingerprint 是 norm(hit.text) 的子串，或相似度 >= 阈值
    与 chunkNo / itemId / 切分边界无关。
    """
    if not hit or not anchor:
        return False
    if hit.get("doc") != anchor.get("doc"):
        return False
    htxt = norm(hit.get("text"))
    fp = anchor.get("fingerprint") or ""
    if not htxt or not fp:
        return False
    if fp in htxt:
        return True
    return SequenceMatcher(None, fp, htxt).ratio() >= SIM_THRESHOLD


def _dedup(seq):
    return list(dict.fromkeys(seq))


def evaluate_case(case: dict, hits: list[dict], anchors: dict, k: int = 10) -> dict:
    """对单个 case 计算指标。

    hits: 按相关度降序的统一 hit 列表
    anchors: gold 里的 anchor_id -> anchor dict
    返回逐 case 结果，字段与 eval-result-v2.json 对齐，便于对照。
    """
    exp_ids = case.get("expected") or []
    forb_ids = case.get("forbidden") or []
    ranked = hits[:k]

    exp_ranks = []
    forb_hits = []
    # 每个 hit 可命中多个 anchor：用「首个命中位置」计 MRR，用「命中的 distinct anchor」计 recall
    hit_anchor_sets = []
    for hit in ranked:
        matched = [aid for aid in exp_ids if hit_matches(hit, anchors.get(aid))]
        hit_anchor_sets.append(matched)
    matched_exp = set()
    for idx, matched in enumerate(hit_anchor_sets, start=1):
        for aid in matched:
            if aid not in matched_exp:
                matched_exp.add(aid)
                exp_ranks.append(idx)
    for hit in ranked:
        for aid in forb_ids:
            if hit_matches(hit, anchors.get(aid)):
                forb_hits.append(aid)

    n_exp = len(exp_ids)
    # recall@k：distinct expected anchor 命中数 / 总数（按 topK 内出现即可）
    def recall_at(kk):
        if not n_exp:
            return 0.0
        m = set()
        for hit in hits[:kk]:
            for aid in exp_ids:
                if aid in m:
                    continue
                if hit_matches(hit, anchors.get(aid)):
                    m.add(aid)
        return len(m) / n_exp

    r5 = recall_at(5)
    r10 = recall_at(k)
    rr = 1.0 / min(exp_ranks) if exp_ranks else 0.0

    # nDCG@k：每个 expected anchor 只在其「首次命中位置」记一次增益。
    # 不能按命中 hit 数累加——同一个 anchor 被多个 hit 命中会令 DCG > iDCG（出现 >1）。
    dcg = 0.0
    for rank in exp_ranks:  # exp_ranks 是每个 distinct anchor 的首次命中位置
        if rank <= k:
            dcg += 1.0 / math.log2(rank + 1)
    ideal = min(n_exp, k)
    idcg = sum(1.0 / math.log2(i + 1) for i in range(1, ideal + 1))
    ndcg = dcg / idcg if idcg else 0.0

    return {
        "id": case["id"],
        "q": case["q"],
        "cat": case["cat"],
        "exp": exp_ids,
        "top": hits[0].get("doc") if hits else None,
        "r5": r5, "r10": r10, "mrr": rr, "ndcg": ndcg,
        "hit": bool(matched_exp),
        "forbidden_hit": _dedup(forb_hits),
        "has_forbidden": bool(forb_ids),
    }


def aggregate(results: list[dict]) -> dict:
    """按 category 聚合，输出与既有报告同结构的汇总。"""
    n = len(results)
    if n == 0:
        return {"overall": {}, "by_category": {}}

    def avg(rows, key):
        return sum(x[key] for x in rows) / len(rows) if rows else 0.0

    overall = {
        "hit@10": sum(1 for x in results if x["hit"]) / n,
        "recall@5": avg(results, "r5"),
        "recall@10": avg(results, "r10"),
        "mrr": avg(results, "mrr"),
        "ndcg@10": avg(results, "ndcg"),
    }
    by_cat = {}
    cats = sorted({x["cat"] for x in results})
    for cat in cats:
        rows = [x for x in results if x["cat"] == cat]
        h = sum(1 for x in rows if x["hit"]) / len(rows)
        fh = sum(1 for x in rows if x["forbidden_hit"]) / len(rows)
        if h < 0.8:
            verdict = "有优化空间(召回)"
        elif fh >= 0.3:
            verdict = "有优化空间(排干扰)"
        else:
            verdict = "接近天花板"
        by_cat[cat] = {
            "n": len(rows),
            "hit@10": round(h, 3),
            "recall@5": round(avg(rows, "r5"), 3),
            "recall@10": round(avg(rows, "r10"), 3),
            "forbidden_hit_rate": round(fh, 3),
            "verdict": verdict,
        }
    return {"overall": overall, "by_category": by_cat}


def evaluate(gold: dict, predictions: dict[str, list[dict]], k: int = 10) -> dict:
    """完整评测：gold + {case_id: [统一 hit, ...]} -> 结构化结果。"""
    anchors = gold["anchors"]
    results = []
    for case in gold["cases"]:
        hits = predictions.get(case["id"], [])
        results.append(evaluate_case(case, hits, anchors, k))
    summary = aggregate(results)
    return {
        "gold": gold.get("name", "portable"),
        "version": gold.get("version"),
        "overall": summary["overall"],
        "by_category": summary["by_category"],
        "cases": results,
    }
