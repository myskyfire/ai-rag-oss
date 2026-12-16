"""
文档结构化摘要 Worker。

设计依据：
- P1.2 异步结构化文档摘要
- 摘要为旁路能力：失败仅标记摘要失败，不改变知识对象的 indexed 状态。
- 使用受管 LLM gateway（LLMClient.generate），基于稳定 parsed sections/chunks 做 map-reduce。
- 输出通过 JSON schema 校验与长度限制，避免 LLM 输出直接成为不可控事实。
"""

import json
import logging
import re

logger = logging.getLogger(__name__)

_SUMMARY_PROMPT = """请根据给定文档内容，生成结构化摘要，严格输出 JSON（不要输出任何 JSON 之外的内容），字段如下：
{
  "shortSummary": "一句话短摘要（不超过120字）",
  "longSummary": "较长摘要（不超过500字）",
  "keyPoints": ["要点1", "要点2", "要点3"],
  "keywords": ["关键词1", "关键词2"],
  "documentType": "文档类型（如 技术方案/操作手册/FAQ/规范）",
  "applicableScope": "适用范围",
  "freshnessRisk": "时效性风险（低/中/高）",
  "suggestedTags": ["建议标签1"],
  "qualityCaveats": "质量提示（如缺失章节、低置信度等，可空字符串）"
}

文档内容：
{content}
"""

_ALLOWED_KEYS = {
    "shortSummary", "longSummary", "keyPoints", "keywords",
    "documentType", "applicableScope", "freshnessRisk", "suggestedTags", "qualityCaveats",
}

_MAX_CONTENT_CHARS = 30000


class SummaryWorker:
    """基于稳定解析结果生成结构化摘要。"""

    def __init__(self) -> None:
        from app.worker.llm.llm_worker import LlmWorker
        self._llm_worker = LlmWorker()

    async def summarize(self, content: str, knowledge_base_config: dict | None = None) -> dict:
        """对给定文档正文生成受控结构化摘要。

        返回 {ok, summary, error_code, error_summary}，任何失败都不抛出，由上层决定状态。
        """
        content = (content or "").strip()
        if not content:
            return {"ok": False, "summary": None, "error_code": "EMPTY_CONTENT", "error_summary": "正文为空"}

        truncated = content[:_MAX_CONTENT_CHARS]
        # 用 replace 而非 str.format：模板里的 JSON 示例含大量 { }，format 会误判为占位符
        prompt = _SUMMARY_PROMPT.replace("{content}", truncated)
        result = await self._llm_worker.generate_raw(
            prompt,
            knowledge_base_config=knowledge_base_config,
        )
        answer = (result.get("answer") or "").strip()
        if not answer:
            return {"ok": False, "summary": None, "error_code": "SUMMARY_EMPTY", "error_summary": "模型未返回摘要"}

        parsed = self._parse_json(answer)
        if parsed is None:
            return {"ok": False, "summary": None, "error_code": "SUMMARY_SCHEMA_INVALID", "error_summary": "摘要 JSON 解析失败"}

        cleaned = self._validate_and_clean(parsed)
        if cleaned is None:
            return {"ok": False, "summary": None, "error_code": "SUMMARY_SCHEMA_INVALID", "error_summary": "摘要字段不合法"}

        return {"ok": True, "summary": cleaned, "error_code": None, "error_summary": None}

    @staticmethod
    def _parse_json(answer: str) -> dict | None:
        """从 LLM 输出中抽取 JSON，容忍围栏与前后说明文字。"""
        candidate = answer.strip()
        # 去除可能的 ```json ... ``` 围栏
        fenced = re.search(r"```(?:json)?\s*(\{.*\})\s*```", candidate, re.DOTALL)
        if fenced:
            candidate = fenced.group(1)
        try:
            return json.loads(candidate)
        except json.JSONDecodeError:
            # 退而求其次：提取第一个 { 到最后一个 }
            start = candidate.find("{")
            end = candidate.rfind("}")
            if start == -1 or end <= start:
                return None
            try:
                return json.loads(candidate[start:end + 1])
            except json.JSONDecodeError:
                return None

    @staticmethod
    def _validate_and_clean(data: dict) -> dict | None:
        if not isinstance(data, dict):
            return None
        cleaned: dict = {}
        # 仅保留白名单字段
        for key in _ALLOWED_KEYS:
            if key not in data:
                continue
            value = data[key]
            if key in ("shortSummary", "longSummary", "documentType", "applicableScope",
                       "freshnessRisk", "qualityCaveats"):
                if not isinstance(value, str):
                    return None
                cleaned[key] = value
            elif key in ("keyPoints", "keywords", "suggestedTags"):
                if not isinstance(value, list) or not all(isinstance(v, str) for v in value):
                    return None
                cleaned[key] = value[:20]
        # 至少要有 shortSummary
        if not cleaned.get("shortSummary"):
            return None
        return cleaned
