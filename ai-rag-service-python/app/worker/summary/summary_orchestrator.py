"""
文档摘要任务编排：从知识对象读取稳定正文，调用受管 LLM 生成结构化摘要。
摘要失败不改变知识对象 indexed 状态，只回传受控错误。
"""

import logging

from app.worker.summary.summary_worker import SummaryWorker

logger = logging.getLogger(__name__)


class SummaryOrchestrator:
    """串联正文读取与摘要生成，产出可回传给 Java 的受控结果。"""

    def __init__(self, mysql_client) -> None:
        self._mysql_client = mysql_client
        self._worker = SummaryWorker()

    async def run(self, task: dict) -> dict:
        payload = task.get("payload", {})
        item_id = task.get("item_id") or payload.get("itemId")
        summary_id = payload.get("summaryId")
        knowledge_base_config = payload.get("knowledgeBaseConfig")

        # 优先使用 payload 直接携带的正文；否则从 MySQL chunks 拼装。
        content = payload.get("rawText")
        if not content and item_id and self._mysql_client:
            content = await self._read_item_text(str(item_id))

        result = await self._worker.summarize(content or "", knowledge_base_config=knowledge_base_config)

        summary = {
            "schemaVersion": "v1",
            "summaryId": summary_id,
            "itemId": item_id,
        }
        if result["ok"]:
            summary["summary"] = result["summary"]
            summary["status"] = "success"
        else:
            summary["status"] = "failed"
            summary["errorCode"] = result["error_code"]
            summary["errorSummary"] = result["error_summary"]
        return summary

    async def _read_item_text(self, item_id: str) -> str:
        try:
            rows = await self._mysql_client.get_chunks(item_id)
            if not rows:
                return ""
            texts = [r.get("chunk_text") or "" for r in rows if r.get("chunk_text")]
            return "\n\n".join(texts)
        except Exception as exc:
            logger.warning("【摘要】读取知识对象正文失败 | item_id=%s | error=%s", item_id, str(exc)[:200])
            return ""
