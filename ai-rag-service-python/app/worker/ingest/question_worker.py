"""
chunk 问题生成 Worker（索引期旁路）。

设计依据：
- RAG FAQ自动预生成问题与FAQ向量索引实施方案.md §5/§6
- 导入性能与富化任务改造方案.md §5.5（默认关、关 think、短超时、失败不阻断）

为单个 chunk 生成候选问句：调用受管 LLM（generate_raw，富化默认关 think），
短超时；输出严格 JSON 数组；后处理做长度/疑问特征/泛化黑名单过滤与归一化。
任何失败都不抛出，由编排器决定是否继续，绝不影响主索引链路。
"""

import json
import logging
import re

logger = logging.getLogger(__name__)

# 旁路任务短超时：问题生成为"nicety"，不能像主链路那样长等
QUESTION_TIMEOUT_SECONDS = 20.0

_QUESTION_PROMPT = """请为下面这段文档内容生成 {max_questions} 个用户可能会问的问题，用于检索。

要求：
1. 每个问题必须能仅凭这段原文直接回答，不要需要跨文档推理。
2. 覆盖不同问法（陈述转疑问、口语化、带业务术语）。
3. 问题要包含原文中的关键实体或术语，避免"这个文档讲了什么"这类无区分度的泛化问题。
4. 每个问题 6-60 字。
5. 严格输出 JSON 数组，形如 ["问题一？", "问题二？"]，不要输出任何 JSON 之外的内容。

文档标题：{title}
章节：{section}
内容：
{content}
"""

# 泛化黑名单：命中这些模板且不含实体时丢弃（低成本启发式）
_GENERIC_PATTERNS = (
    "这个文档讲了什么", "这篇文章讲了什么", "介绍一下", "请介绍",
    "这是什么", "什么是这个", "内容是什么", "讲了什么内容",
    "what is this", "tell me about this",
)
# 疑问特征：中文问号/英文问号/疑问词
_QUESTION_MARKERS = ("？", "?", "吗", "怎么", "如何", "为什么", "哪些", "什么", "多少", "是否",
                     "how", "why", "what", "when", "which", "who")

_MIN_LEN = 6
_MAX_LEN = 60


class QuestionWorker:
    """基于单个 chunk 正文生成受控候选问句。"""

    def __init__(self) -> None:
        from app.worker.llm.llm_worker import LlmWorker
        self._llm_worker = LlmWorker()

    async def generate(
        self,
        content: str,
        title: str = "",
        section: str = "",
        max_questions: int = 3,
        knowledge_base_config: dict | None = None,
        existing_questions: list[str] | None = None,
        trace_id: str | None = None,
    ) -> dict:
        """为一个 chunk 生成候选问句。

        返回 {ok, questions, error_code, error_summary}；任何失败不抛出。
        """
        content = (content or "").strip()
        if not content:
            return {"ok": False, "questions": [], "error_code": "EMPTY_CONTENT", "error_summary": "chunk 正文为空"}

        max_questions = max(1, min(max_questions, 5))
        truncated = content[:4000]
        prompt = (_QUESTION_PROMPT
                  .replace("{max_questions}", str(max_questions))
                  .replace("{title}", (title or "")[:200])
                  .replace("{section}", (section or "")[:200])
                  .replace("{content}", truncated))
        try:
            result = await self._llm_worker.generate_raw(
                prompt,
                knowledge_base_config=knowledge_base_config,
                trace_id=trace_id,
                timeout_seconds=QUESTION_TIMEOUT_SECONDS,
            )
        except Exception as exc:
            logger.warning("【问题生成】LLM 调用失败 | trace_id=%s | error=%s", trace_id, str(exc)[:200])
            return {"ok": False, "questions": [], "error_code": "QUESTION_LLM_FAILED", "error_summary": str(exc)[:200]}

        answer = (result.get("answer") or "").strip()
        if not answer or answer == "placeholder response":
            return {"ok": False, "questions": [], "error_code": "QUESTION_EMPTY", "error_summary": "模型未返回问句"}

        raw = self._parse_array(answer)
        if raw is None:
            return {"ok": False, "questions": [], "error_code": "QUESTION_SCHEMA_INVALID", "error_summary": "问句 JSON 解析失败"}

        cleaned = self._filter_and_clean(raw, max_questions, existing_questions or [])
        if not cleaned:
            return {"ok": False, "questions": [], "error_code": "QUESTION_ALL_FILTERED", "error_summary": "问句全部被质量规则过滤"}

        return {"ok": True, "questions": cleaned, "error_code": None, "error_summary": None}

    @staticmethod
    def _parse_array(answer: str) -> list | None:
        """从 LLM 输出中抽取 JSON 数组，容忍围栏与前后说明。"""
        candidate = answer.strip()
        fenced = re.search(r"```(?:json)?\s*(\[.*\])\s*```", candidate, re.DOTALL)
        if fenced:
            candidate = fenced.group(1)
        try:
            parsed = json.loads(candidate)
            return parsed if isinstance(parsed, list) else None
        except json.JSONDecodeError:
            start, end = candidate.find("["), candidate.rfind("]")
            if start == -1 or end <= start:
                return None
            try:
                parsed = json.loads(candidate[start:end + 1])
                return parsed if isinstance(parsed, list) else None
            except json.JSONDecodeError:
                return None

    @staticmethod
    def normalize(question: str) -> str:
        """归一化：去首尾空白、压缩内部空白、统一问号。"""
        q = re.sub(r"\s+", " ", (question or "").strip())
        return q

    @classmethod
    def _filter_and_clean(cls, raw: list, max_questions: int, existing: list[str]) -> list[str]:
        out: list[str] = []
        seen = {cls.normalize(q) for q in existing}
        for item in raw:
            if not isinstance(item, str):
                continue
            q = cls.normalize(item)
            if len(q) < _MIN_LEN or len(q) > _MAX_LEN:
                continue
            lower = q.lower()
            if not any(marker in lower for marker in _QUESTION_MARKERS):
                continue
            if any(p in lower for p in _GENERIC_PATTERNS):
                continue
            if q in seen:
                continue
            seen.add(q)
            out.append(q)
            if len(out) >= max_questions:
                break
        return out
