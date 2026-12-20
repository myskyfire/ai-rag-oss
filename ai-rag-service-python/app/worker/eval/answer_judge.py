"""
答案质量判官（LLM-as-judge）。

对标 RAGAS 的无参考答案指标：
- faithfulness（忠实度/幻觉率）：把答案拆成若干原子 claim，逐个判断能否被检索上下文支撑，
  faithfulness = 被支撑 claim 数 / 总 claim 数。幻觉率 = 1 - faithfulness。
- answer_relevancy（答案相关度）：判断答案是否切题，给出 0~1 归一分数。

设计约束（对应设计文档 §8.3「待 LLM 评测能力就绪」）：
1. 判官 LLM 独立于生成 LLM（配置 EVAL_JUDGE_*），避免「自己评自己」的自偏好偏差。
   未独立配置时回退到生成模型，并在返回的 judge_self_bias 标记，供报告透明展示。
2. 所有判定以固定 temperature=0 请求，尽量可复现；judge_model 写入结果，供基线漂移排查。
3. 判官调用统一走注入的 generate_fn(prompt, config) -> {"answer": str}，便于测试与替换。
4. fail-soft：单次判定失败不抛异常到评测主流程，返回 found=False 标记，由调用方决定是否计入。
"""

from __future__ import annotations

import json
import logging
import re
from typing import Any, Callable

logger = logging.getLogger(__name__)

# 判官输出统一要求 temperature=0；该值随请求下发，不依赖模型默认值。
JUDGE_EXT_CONFIG = {"temperature": 0, "top_p": 1}

GenerateFn = Callable[[str, dict | None], Any]


def _extract_json(text: str) -> dict | None:
    """从 LLM 输出中稳健提取 JSON 对象。

    兼容三种常见形态：纯 JSON、```json ... ``` 代码块、前后夹带说明文字。
    """
    if not text:
        return None
    raw = text.strip()
    # 去掉 markdown 代码块围栏
    fence = re.search(r"```(?:json)?\s*(.*?)\s*```", raw, re.DOTALL | re.IGNORECASE)
    if fence:
        raw = fence.group(1).strip()
    # 直接解析
    try:
        obj = json.loads(raw)
        return obj if isinstance(obj, dict) else None
    except (json.JSONDecodeError, TypeError):
        pass
    # 截取第一个 { 到最后一个 }（容忍前后废话）
    start, end = raw.find("{"), raw.rfind("}")
    if start >= 0 and end > start:
        try:
            obj = json.loads(raw[start : end + 1])
            return obj if isinstance(obj, dict) else None
        except (json.JSONDecodeError, TypeError):
            pass
    return None


def _as_bool(value: Any) -> bool:
    """把 judge 返回的真假值归一化为 bool（支持中文「是/否」与 0/1）。"""
    if isinstance(value, bool):
        return value
    if isinstance(value, (int, float)):
        return value >= 1
    if isinstance(value, str):
        s = value.strip().lower()
        if s in {"true", "yes", "y", "1", "是", "支持", "正确"}:
            return True
    return False


def build_judge_config(
    model: dict | None,
    generation_model: str,
    override: dict | None = None,
) -> tuple[dict, bool]:
    """构造判官调用覆盖配置，并标注是否为自评。

    配置来源优先级（与项目「模型统一由 Web 模型管理配置」的方向一致）：
      1. override —— Java 从 kb_model 解析后随 eval_config 下发的 judge_model_params；
      2. model —— 进程内 ModelServiceSettings 的 eval_judge_*（兼容旧部署 / .env）；
      3. generation_model —— 判官未单独配置时回退到生成模型（存在自评偏差，会标注）。

    URL/key 未随判官下发时，沿用生成模型的 endpoint，仅替换 model name。

    Args:
        model: ModelServiceSettings 实例（含 eval_judge_* 与 llm_* 字段）。
        generation_model: 本次生成答案实际使用的模型名。
        override: Java 下发的判官模型参数（llm_model/llm_api_url/llm_api_key/llm_max_tokens），
                  可选；字段缺失时回退到 model 与 generation_model。

    Returns:
        (judge_config, self_bias)：judge_config 可直接传给 generate 的 knowledge_base_config；
        self_bias=True 表示判官回退到了生成模型，存在自评偏差。
    """
    o = override or {}
    m = model or {}
    judge_model = o.get("llm_model") or getattr(m, "eval_judge_model", None) or None
    judge_url = o.get("llm_api_url") or getattr(m, "eval_judge_api_url", None) or None
    judge_key = o.get("llm_api_key") or getattr(m, "eval_judge_api_key", None) or None
    judge_max_tokens = (
        o.get("llm_max_tokens")
        or getattr(m, "eval_judge_max_tokens", None)
        or 2048
    )

    # 回退逻辑：判官模型没配 → 用生成模型；URL/key 没配 → 用生成服务的（同 endpoint 换 model）。
    active_model = judge_model or generation_model
    self_bias = not judge_model or judge_model == generation_model

    config: dict = {
        "llm_model": active_model,
        "llm_max_tokens": judge_max_tokens,
        "llm_ext_config": dict(JUDGE_EXT_CONFIG),
    }
    if judge_url:
        config["llm_api_url"] = judge_url
    if judge_key:
        config["llm_api_key"] = judge_key
    return config, self_bias


async def judge_faithfulness(
    question: str,
    answer: str,
    contexts: list[str],
    generate_fn: GenerateFn,
    judge_config: dict | None,
) -> dict:
    """计算忠实度：答案的每个 claim 是否被上下文支撑。

    Returns:
        {
          "faithfulness": float,       # 0~1，被支撑 claim 占比
          "hallucination_rate": float, # 1 - faithfulness
          "claims": [{"claim": str, "supported": bool, "reason": str}],
          "found": bool,               # 判官是否成功产出可解析结果
        }
    """
    empty = {
        "faithfulness": 0.0,
        "hallucination_rate": 1.0,
        "claims": [],
        "found": False,
    }
    if not answer or not answer.strip():
        return empty

    ctx = "\n".join(f"[{i + 1}] {c}" for i, c in enumerate(contexts) if c and c.strip())
    prompt = (
        "You are a strict fact-checking judge. Evaluate ONLY whether each claim in the ANSWER "
        "is supported by the CONTEXT. Do not use outside knowledge. Ignore the QUESTION except for understanding.\n\n"
        f"CONTEXT:\n{ctx or '(empty)'}\n\n"
        f"QUESTION: {question}\n\n"
        f"ANSWER: {answer}\n\n"
        "Step 1: Split the ANSWER into a list of atomic factual claims (short, one fact each). "
        "Step 2: For each claim, decide if it is fully supported by the CONTEXT.\n"
        "Output ONLY a JSON object, no prose:\n"
        '{"claims":[{"claim":"...","supported":true|false,"reason":"short evidence or why unsupported"}]}'
    )
    try:
        result = await _call(generate_fn, prompt, judge_config)
        obj = _extract_json(result)
        claims_raw = (obj or {}).get("claims")
        if not isinstance(claims_raw, list) or not claims_raw:
            return empty
        claims: list[dict] = []
        for item in claims_raw:
            if not isinstance(item, dict):
                continue
            claim_text = str(item.get("claim", "")).strip()
            if not claim_text:
                continue
            supported = _as_bool(item.get("supported"))
            claims.append(
                {
                    "claim": claim_text,
                    "supported": supported,
                    "reason": str(item.get("reason", ""))[:300],
                }
            )
        if not claims:
            return empty
        faith = sum(1 for c in claims if c["supported"]) / len(claims)
        return {
            "faithfulness": round(faith, 6),
            "hallucination_rate": round(1.0 - faith, 6),
            "claims": claims,
            "found": True,
        }
    except Exception as exc:  # noqa: BLE001 - 判官失败不能打断评测主流程
        logger.warning("【评测判官】faithfulness 判定失败: %s", exc)
        return empty


async def judge_answer_relevancy(
    question: str,
    answer: str,
    generate_fn: GenerateFn,
    judge_config: dict | None,
) -> dict:
    """计算答案相关度：答案是否切题（0~1）。

    Returns:
        {"answer_relevancy": float, "found": bool, "reason": str}
    """
    empty = {"answer_relevancy": 0.0, "found": False, "reason": ""}
    if not answer or not answer.strip():
        return empty

    prompt = (
        "You are a strict relevance judge. Score how well the ANSWER addresses the QUESTION. "
        "Ignore factual correctness (that is judged separately).\n\n"
        f"QUESTION: {question}\n\n"
        f"ANSWER: {answer}\n\n"
        "Output ONLY a JSON object, no prose:\n"
        '{"score": 0|1|2, "reason":"short explanation"}\n'
        "score=2: fully addresses the question; 1: partially; 0: irrelevant or evasive."
    )
    try:
        result = await _call(generate_fn, prompt, judge_config)
        obj = _extract_json(result)
        if not obj:
            return empty
        score = obj.get("score")
        try:
            score_num = float(score)
        except (TypeError, ValueError):
            return empty
        # 归一到 0~1（0/1/2 → 0/0.5/1），兼容模型给 0~10 分的情况
        normalized = max(0.0, min(1.0, score_num / 2.0 if score_num <= 2 else score_num / 10.0))
        return {
            "answer_relevancy": round(normalized, 6),
            "found": True,
            "reason": str(obj.get("reason", ""))[:300],
        }
    except Exception as exc:  # noqa: BLE001
        logger.warning("【评测判官】answer_relevancy 判定失败: %s", exc)
        return empty


async def _call(generate_fn: GenerateFn, prompt: str, judge_config: dict | None) -> str:
    """调用注入的生成函数，统一取回 answer 文本。"""
    result = generate_fn(prompt, judge_config)
    if hasattr(result, "__await__"):
        result = await result
    if not isinstance(result, dict):
        return ""
    return str(result.get("answer", "") or "")
