"""
chunk 问题生成编排：读取知识对象切片，逐 chunk 生成候选问句并写回 kb_faq_generated_question。

旁路任务：整体失败只回传受控错误，不改变知识对象 indexed 状态，也不阻断主索引链路。
默认由 KB 配置 enableFaqGeneration 控制是否派生本任务（Java 侧已判断）。
"""

import logging

from app.worker.ingest.question_worker import QuestionWorker

logger = logging.getLogger(__name__)

# 单个任务最多处理的 chunk 数：问题生成是 nicety，避免大文档生成任务过长
_MAX_CHUNKS_PER_TASK = 20


class QuestionOrchestrator:
    """串联切片读取、逐 chunk 生成与写回。"""

    def __init__(self, mysql_client) -> None:
        self._mysql_client = mysql_client
        self._worker = QuestionWorker()

    async def run(self, task: dict) -> dict:
        payload = task.get("payload", {}) or {}
        item_id = task.get("item_id") or payload.get("itemId")
        kb_id = payload.get("kbId")
        max_questions = int(payload.get("faqMaxQuestions") or 3)
        # Python worker 侧配置键名为 snake_case；Java configSnapshot 用 camelCase，兼容两者
        kb_config = payload.get("configSnapshot") or payload.get("knowledgeBaseConfig")

        result = {
            "schemaVersion": "v1",
            "itemId": item_id,
            "status": "success",
            "generated": 0,
            "chunks": 0,
            "skipped": 0,
        }
        if not item_id:
            result.update(status="failed", errorCode="MISSING_ITEM_ID", errorSummary="缺少 itemId")
            return result

        try:
            rows = await self._mysql_client.get_chunks(str(item_id))
        except Exception as exc:
            logger.warning("【问题生成】读取切片失败 | item_id=%s | error=%s", item_id, str(exc)[:200])
            result.update(status="failed", errorCode="CHUNKS_READ_FAILED", errorSummary=str(exc)[:200])
            return result

        if not rows:
            result.update(status="failed", errorCode="NO_CHUNKS", errorSummary="无可用的 chunk")
            return result

        # 从 metadata 兜底 kb_id
        if not kb_id and self._mysql_client:
            try:
                meta = await self._mysql_client.get_item_metadata(str(item_id))
                kb_id = (meta or {}).get("kb_id")
            except Exception:
                pass

        all_questions: list[dict] = []
        seen_questions: list[str] = []
        title = ""
        for chunk in rows[:_MAX_CHUNKS_PER_TASK]:
            if title == "":
                title = chunk.get("title") or ""
            content = chunk.get("chunk_text") or chunk.get("content") or ""
            section = chunk.get("section_title") or chunk.get("section") or ""
            gen = await self._worker.generate(
                content=content,
                title=title,
                section=section,
                max_questions=max_questions,
                knowledge_base_config=kb_config,
                existing_questions=seen_questions,
            )
            if not gen["ok"]:
                result["skipped"] += 1
                continue
            chunk_no = chunk.get("chunk_no")
            for q in gen["questions"]:
                seen_questions.append(q)
                all_questions.append({
                    "kb_id": kb_id,
                    "item_id": item_id,
                    "chunk_no": chunk_no,
                    "question": q,
                    "quality_score": None,
                    "generator": "question_worker",
                })
        result["chunks"] = min(len(rows), _MAX_CHUNKS_PER_TASK)

        if all_questions and self._mysql_client:
            written = await self._mysql_client.save_generated_questions(all_questions)
            result["generated"] = written or 0

        logger.info(
            "【问题生成】完成 | item_id=%s | chunks=%d | 候选=%d | 写入=%d | 跳过=%d",
            item_id, result["chunks"], len(all_questions), result["generated"], result["skipped"],
        )
        return result
