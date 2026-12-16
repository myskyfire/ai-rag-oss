import logging

from app.core.config import load_settings
from app.infra.model_clients import LLMClient

"""
LLM 问答生成 Worker。

设计依据：
- RAG检索与问答链路详细设计文档.md — 问答主链路
- RAG外部模型接入与参数策略设计文档.md — LLM 模型接入与参数
"""

logger = logging.getLogger(__name__)


class LlmWorker:
    def __init__(self) -> None:
        settings = load_settings()
        self._client = LLMClient(
            api_url=settings.model_services.llm_api_url,
            model=settings.model_services.llm_model,
            timeout_ms=settings.model_services.llm_timeout_ms,
            max_tokens=settings.model_services.llm_max_tokens,
        )

    async def generate_raw(self, prompt: str, knowledge_base_config: dict | None = None,
                           trace_id: str | None = None, timeout_seconds: float | None = None) -> dict:
        """直接把完整 prompt 发给 LLM（摘要/改写等非问答场景）。

        与 ask() 的区别：ask() 会套用「基于 context 回答问题」的模板；
        generate_raw() 不拼接任何模板，调用方自行构造完整指令与内容。
        LLM 未配置/调用失败时同样优雅降级返回空答案。
        """
        logger.info(
            "【LLM生成】Worker开始 | trace_id=%s | prompt_length=%d",
            trace_id, len(prompt or ""),
        )
        try:
            # think 模式（v2.1，富化场景默认关）：从 KB 配置读取 llmThinkingEnrichment，
            # 显式 true/false 时下发 enable_thinking；未配置(default None)时下发 False（关闭更快）。
            effective_config = self._apply_enrichment_thinking(knowledge_base_config)
            result = await self._client.generate(
                prompt, knowledge_base_config=effective_config, timeout_seconds=timeout_seconds
            )
            logger.info(
                "【LLM生成】Worker完成 | trace_id=%s | answer_length=%d",
                trace_id, len(result.get("answer", "")),
            )
            return result
        except Exception as exc:
            logger.warning(
                "【LLM生成】生成失败，返回空答案 | trace_id=%s | reason=%s",
                trace_id, str(exc),
            )
            return {"answer": "", "prompt": prompt}

    async def ask(self, query: str, context: list[dict], knowledge_base_config: dict | None = None, trace_id: str | None = None) -> dict:
        """
        Generate an answer for the given query using the provided context chunks.

        Returns a dict with at least {"answer": str, "prompt": str | None}.
        Degrades gracefully when the LLM model is not configured.

        Args:
            query: User question
            context: Retrieved context chunks
            knowledge_base_config: Optional LLM model config from Java (llm_model, llm_api_url,
                                   llm_api_key, llm_max_tokens, llm_ext_config). When None,
                                   falls back to .env defaults.
            trace_id: Optional trace id for logging
        """
        logger.info(
            "【LLM问答】Worker开始 | trace_id=%s | context_chunks=%d | query=%.60s",
            trace_id, len(context), query[:60] if query else "",
        )
        prompt = self._build_prompt(query, context)
        try:
            result = await self._client.generate(prompt, knowledge_base_config=knowledge_base_config)
            logger.info(
                "【LLM问答】Worker完成 | trace_id=%s | answer_length=%d",
                trace_id, len(result.get("answer", "")),
            )
            return result
        except Exception as exc:
            logger.warning(
                "【LLM问答】生成失败，返回空答案 | trace_id=%s | reason=%s",
                trace_id, str(exc),
            )
            return {"answer": "", "prompt": prompt}

    @staticmethod
    def _apply_enrichment_thinking(kb_config: dict | None) -> dict | None:
        """富化场景 think 模式：默认关闭（更快），可被 KB 配置 llmThinkingEnrichment 覆盖。

        返回新的配置 dict（不改入参）。未显式传入 enable_thinking 时，
        依据 KB 开关下发；开关未配置时默认 False。
        """
        config = dict(kb_config) if kb_config else {}
        if "enable_thinking" in config:
            return config  # 调用方已显式指定，尊重之
        value = config.get("llmThinkingEnrichment")
        if value is None:
            value = config.get("llm_thinking_enrichment")
        config["enable_thinking"] = bool(value) if value is not None else False
        return config

    def _build_prompt(self, query: str, context: list[dict]) -> str:
        if not context:
            return f"Question: {query}\nAnswer:"
        parts = ["Based on the following context, answer the question.\n"]
        for i, chunk in enumerate(context, 1):
            title = chunk.get("title") or ""
            snippet = chunk.get("snippet") or ""
            parts.append(f"[{i}] {title}\n{snippet}")
        parts.append(f"\nQuestion: {query}\nAnswer:")
        return "\n".join(parts)
