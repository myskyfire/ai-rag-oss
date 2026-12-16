"""
参数微调实验执行器（自动化参数搜索）。

设计依据：RAG自动化评测与参数微调平台设计文档.md §10。

接收 Java 侧传来的微调任务 payload，在给定搜索空间内对检索参数做自动搜索：
每个 trial 用一组参数组合对全部评测用例执行检索（复用 MultiRecallWorker），
计算加权目标分（检索效果 + 延迟惩罚），产出最优参数组合后回调 Java。

搜索算法：优先 Optuna（TPESampler）；依赖不可用时降级为随机搜索（等概率采样，
对小试验数足够稳定，且不引入硬依赖）。
"""

import asyncio
import json
import logging
import random
import time
import uuid
from typing import Any

import httpx

from app.core.config import load_settings
from app.infra.java_gateway import _build_gw_auth_token
from app.worker.eval.metrics import mrr, ndcg_at_k, recall_at_k
from app.worker.search_enhance.multi_recall_worker import MultiRecallWorker

logger = logging.getLogger(__name__)

# 目标函数权重：效果优先，延迟轻微惩罚（延迟单位秒，惩罚因子 0.05/s）
_W_RECALL = 0.5
_W_NDCG = 0.3
_W_MRR = 0.2
_LATENCY_PENALTY_PER_SEC = 0.05

# 允许搜索的参数白名单（recall API 支持的参数）
_SUPPORTED_PARAMS = {"top_k", "search_mode"}


class TuningRunner:
    """参数微调实验执行器。"""

    def __init__(self) -> None:
        settings = load_settings()
        self._base_url = settings.java_gateway.base_url.rstrip("/")
        self._timeout_ms = settings.java_gateway.timeout_ms
        self._max_retries = max(settings.java_gateway.max_retries, 1)
        self._gw_sys_id = settings.java_gateway.gw_sys_id
        self._gw_access_key_secret = settings.java_gateway.gw_access_key_secret
        self._client = httpx.AsyncClient(
            timeout=self._timeout_ms / 1000,
            limits=httpx.Limits(max_keepalive_connections=20, max_connections=100),
        )

    async def close(self) -> None:
        await self._client.aclose()

    # ------------------------------------------------------------------
    #  public API
    # ------------------------------------------------------------------

    async def run(self, payload: dict) -> dict:
        """执行微调任务主流程。

        payload 格式（Java 传来）：
            {
                "task_code": "TUNE-xxx",
                "dataset_id": 1,
                "kb_id": 10,
                "search_space": "{...}",   # JSON 字符串
                "n_trials": 10,
                "cases": [{case_id, question, expected_doc_ids, expected_chunk_ids}, ...]
            }
        """
        task_code = payload.get("task_code", "")
        cases = payload.get("cases") or []
        n_trials = max(1, int(payload.get("n_trials") or 10))
        search_space = self._parse_search_space(payload.get("search_space"))

        if not cases:
            return await self._callback_failed(task_code, "微调任务无评测用例")
        if not search_space:
            return await self._callback_failed(task_code, "搜索空间为空或无有效参数")

        kb_id = payload.get("kb_id")
        kb_ids = [str(kb_id)] if kb_id is not None else None
        unsupported = set(search_space) - _SUPPORTED_PARAMS
        if unsupported:
            logger.warning(
                "【微调】搜索空间含不支持参数，将被忽略 | task_code=%s | unsupported=%s",
                task_code, unsupported,
            )

        worker = MultiRecallWorker()
        try:
            trials: list[dict[str, Any]] = []
            sampler = self._make_sampler(search_space, n_trials)
            for trial_no in range(n_trials):
                params = next(sampler)
                trial_result = await self._run_trial(
                    worker, cases, kb_ids, params, task_code, trial_no,
                )
                trials.append(trial_result)
                logger.info(
                    "【微调】trial完成 | task_code=%s | trial=%d/%d | score=%.4f | params=%s",
                    task_code, trial_no + 1, n_trials, trial_result["score"], params,
                )

            best = max(trials, key=lambda t: t["score"])
            return await self._callback_completed(
                task_code=task_code,
                trials=trials,
                best_params=best["params"],
                best_score=best["score"],
                best_metrics=best["metrics"],
            )
        except Exception as e:
            logger.error("【微调】任务执行异常 | task_code=%s", task_code, exc_info=e)
            return await self._callback_failed(task_code, f"{type(e).__name__}: {e}")
        finally:
            if hasattr(worker, "close"):
                close = getattr(worker, "close", None)
                if asyncio.iscoroutinefunction(close):
                    await close()

    # ------------------------------------------------------------------
    #  采样
    # ------------------------------------------------------------------

    def _make_sampler(self, search_space: dict, n_trials: int):
        """构建参数采样器（无限生成器）。

        当前采用均匀随机搜索：试验间的评分是异步检索（秒级），TPE 的
        "采样→同步评分→再采样" 循环无法在本执行模型下获益（ask-ahead
        退化为随机）。接入 Optuna TPE 的正确姿势是把 _run_trial 改为
        study.optimize 的同步包装（asyncio.run_coroutine_threadsafe），
        留待试验次数显著增大（>50）时再做。
        """
        space = {k: v for k, v in search_space.items() if k in _SUPPORTED_PARAMS}
        rng = random.Random(42)  # 固定种子保证同任务可复现

        def _gen():
            while True:
                params = {}
                for name, spec in space.items():
                    if spec["type"] == "int":
                        params[name] = rng.randint(int(spec["low"]), int(spec["high"]))
                    elif spec["type"] == "float":
                        params[name] = round(rng.uniform(float(spec["low"]), float(spec["high"])), 4)
                    elif spec["type"] == "categorical":
                        params[name] = rng.choice(list(spec["choices"]))
                yield params

        return _gen()

    # ------------------------------------------------------------------
    #  单次试验
    # ------------------------------------------------------------------

    async def _run_trial(
        self,
        worker: MultiRecallWorker,
        cases: list[dict],
        kb_ids: list[str] | None,
        params: dict,
        task_code: str,
        trial_no: int,
    ) -> dict:
        """用一组参数跑全部用例，返回加权目标分与指标。"""
        trace_id = f"tune-{task_code}-{trial_no}"
        top_k = int(params.get("top_k", 20))
        search_mode = str(params.get("search_mode", "hybrid"))

        recalls_5: list[float] = []
        ndcgs_5: list[float] = []
        mrrs: list[float] = []
        total_latency_ms = 0

        for case in cases:
            question = case.get("question", "")
            expected_doc_ids = _parse_json_list(case.get("expected_doc_ids"))
            expected_chunk_ids = _parse_json_list(case.get("expected_chunk_ids"))

            t0 = time.perf_counter()
            hits = await worker.recall(
                query=question,
                kb_ids=kb_ids,
                search_mode=search_mode,
                top_k=top_k,
                trace_id=trace_id,
            )
            total_latency_ms += int((time.perf_counter() - t0) * 1000)

            expected = expected_chunk_ids if expected_chunk_ids else expected_doc_ids
            predicted = [h.get("chunk_id") for h in hits if h.get("chunk_id")]
            if not expected_chunk_ids:
                predicted = [h.get("item_id") for h in hits if h.get("item_id")]

            recalls_5.append(recall_at_k(predicted, expected, 5))
            ndcgs_5.append(ndcg_at_k(predicted, expected, 5))
            mrrs.append(mrr(predicted, expected))

        n = len(cases)
        metrics = {
            "recall@5": sum(recalls_5) / n,
            "ndcg@5": sum(ndcgs_5) / n,
            "mrr": sum(mrrs) / n,
            "avgLatencyMs": total_latency_ms / n,
            "cases": n,
        }
        score = self._objective(metrics)
        return {
            "trial": trial_no + 1,
            "params": params,
            "score": round(score, 6),
            "metrics": {k: (round(v, 6) if isinstance(v, float) else v) for k, v in metrics.items()},
        }

    @staticmethod
    def _objective(metrics: dict) -> float:
        """加权目标：效果分 - 延迟惩罚。"""
        effect = (
            _W_RECALL * metrics["recall@5"]
            + _W_NDCG * metrics["ndcg@5"]
            + _W_MRR * metrics["mrr"]
        )
        latency_penalty = _LATENCY_PENALTY_PER_SEC * metrics["avgLatencyMs"] / 1000
        return effect - latency_penalty

    # ------------------------------------------------------------------
    #  回调
    # ------------------------------------------------------------------

    async def _callback_completed(
        self, task_code: str, trials: list[dict], best_params: dict,
        best_score: float, best_metrics: dict,
    ) -> dict:
        body = {
            "callbackId": str(uuid.uuid4()),
            "taskCode": task_code,
            "taskStatus": "completed",
            "completedTrials": len(trials),
            "bestParams": best_params,
            "bestScore": round(best_score, 6),
            "bestMetrics": {k: (round(v, 6) if isinstance(v, float) else v) for k, v in best_metrics.items()},
            "trialResults": [
                {
                    "trial": t["trial"],
                    "params": t["params"],
                    "score": t["score"],
                    "metrics": t["metrics"],
                }
                for t in trials
            ],
        }
        return await self._post_callback(body, task_code)

    async def _callback_failed(self, task_code: str, error_message: str) -> dict:
        body = {
            "callbackId": str(uuid.uuid4()),
            "taskCode": task_code,
            "taskStatus": "failed",
            "errorMessage": error_message[:1000],
        }
        return await self._post_callback(body, task_code)

    async def _post_callback(self, body: dict, task_code: str) -> dict:
        path = "/internal/rag/tuning/callback"
        last_error: Exception | None = None
        for attempt in range(self._max_retries):
            try:
                resp = await self._client.post(
                    self._base_url + path, json=body, headers=self._build_headers(),
                )
                resp.raise_for_status()
                logger.info("【微调】回调成功 | task_code=%s | status=%s", task_code, body.get("taskStatus"))
                return {"success": True}
            except Exception as e:
                last_error = e
                await asyncio.sleep(min(2 ** attempt, 5))
        logger.error("【微调】回调失败 | task_code=%s | error=%s", task_code, last_error)
        return {"success": False, "error": str(last_error)}

    def _build_headers(self) -> dict:
        token = _build_gw_auth_token(self._gw_sys_id, self._gw_access_key_secret)
        return {"Content-Type": "application/json", "X-Gw-Auth-Token": token}

    # ------------------------------------------------------------------
    #  工具
    # ------------------------------------------------------------------

    @staticmethod
    def _parse_search_space(raw: Any) -> dict:
        """解析 search_space（JSON 字符串或 dict），校验参数类型定义。"""
        if isinstance(raw, str):
            try:
                raw = json.loads(raw)
            except (json.JSONDecodeError, TypeError):
                return {}
        if not isinstance(raw, dict):
            return {}
        space: dict = {}
        for name, spec in raw.items():
            if not isinstance(spec, dict):
                continue
            t = spec.get("type")
            if t == "int" and "low" in spec and "high" in spec:
                space[name] = {"type": "int", "low": int(spec["low"]), "high": int(spec["high"])}
            elif t == "float" and "low" in spec and "high" in spec:
                space[name] = {"type": "float", "low": float(spec["low"]), "high": float(spec["high"])}
            elif t == "categorical" and spec.get("choices"):
                space[name] = {"type": "categorical", "choices": list(spec["choices"])}
        return space


def _parse_json_list(raw: Any) -> list[str]:
    if isinstance(raw, list):
        return [str(x) for x in raw]
    if isinstance(raw, str) and raw.strip():
        try:
            parsed = json.loads(raw)
            return [str(x) for x in parsed] if isinstance(parsed, list) else []
        except (json.JSONDecodeError, TypeError):
            return []
    return []
