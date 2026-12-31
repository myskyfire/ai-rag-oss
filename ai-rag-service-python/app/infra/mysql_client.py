"""
MySQL 数据访问层（Python 侧，直接读 kb_task / kb_item / kb_item_chunk 等业务表）。

设计依据：
- RAG知识库表结构详细设计.md — 表结构定义
- RAG数据库DDL与初始化设计文档.md — DDL 与字段说明
"""

import json
import logging
from datetime import datetime, timedelta
from typing import Any

import aiomysql

from app.infra.snowflake import next_id as snowflake_next_id


logger = logging.getLogger(__name__)


UPSERT_TASK_SQL = """
INSERT INTO kb_task (
    id, task_code, task_type, task_status, item_id, file_id, worker_id,
    retry_count, max_retry_count, payload, error_code, error_message,
    heartbeat_at, next_retry_time
) VALUES (
    %s, %s, %s, %s, %s, %s, %s,
    %s, %s, %s, %s, %s,
    %s, %s
)
ON DUPLICATE KEY UPDATE
    task_type = VALUES(task_type),
    task_status = VALUES(task_status),
    item_id = VALUES(item_id),
    file_id = VALUES(file_id),
    worker_id = VALUES(worker_id),
    retry_count = VALUES(retry_count),
    max_retry_count = VALUES(max_retry_count),
    payload = VALUES(payload),
    error_code = VALUES(error_code),
    error_message = VALUES(error_message),
    heartbeat_at = VALUES(heartbeat_at),
    next_retry_time = VALUES(next_retry_time);
"""

UPSERT_CHUNK_SQL = """
INSERT INTO kb_item_chunk (
    id, item_id, kb_id, team_id, chunk_no, chunk_type, section_title,
    source_page, image_object_key, token_count, char_count, chunk_text, chunk_summary, chunk_id, vector_id,
    search_doc_id, version_no, is_effective
) VALUES (
    %s, %s, %s, %s, %s, %s, %s,
    %s, %s, %s, %s, %s, %s, %s, %s,
    %s, %s, %s
)
ON DUPLICATE KEY UPDATE
    team_id = COALESCE(VALUES(team_id), team_id),
    chunk_type = VALUES(chunk_type),
    section_title = VALUES(section_title),
    chunk_text = VALUES(chunk_text),
    chunk_summary = VALUES(chunk_summary),
    chunk_id = VALUES(chunk_id),
    vector_id = VALUES(vector_id),
    search_doc_id = VALUES(search_doc_id),
    image_object_key = VALUES(image_object_key),
    is_effective = VALUES(is_effective);
"""


class MySQLClient:
    _shared_pending_tasks: list[dict[str, Any]] = []
    _shared_processing_tasks: dict[str, dict[str, Any]] = {}
    _shared_item_records: dict[str, dict[str, Any]] = {}
    _shared_faq_records: dict[str, dict[str, Any]] = {}
    # 外部身份映射（external_identity_map）内存态，键为 (source_type, identity_type, external_id)
    _shared_identity_records: dict[tuple[str, str, str], dict[str, Any]] = {}
    # 仅内存模式（enabled=False）自动匹配使用：模拟平台 sys_user 列表，便于本地联调与单测
    _shared_sys_users: list[dict[str, Any]] = []
    # 内存模式模拟 kb_knowledge_base 的团队归属：{kb_id: team_id}，供单测注入
    _shared_kb_team_records: dict[int, int] = {}

    @classmethod
    def reset_memory_state(cls) -> None:
        cls._shared_pending_tasks.clear()
        cls._shared_processing_tasks.clear()
        cls._shared_item_records.clear()
        cls._shared_faq_records.clear()
        cls._shared_identity_records.clear()
        cls._shared_sys_users.clear()
        cls._shared_kb_team_records.clear()

    @classmethod
    def register_memory_kb_team(cls, kb_id: int, team_id: int) -> None:
        """内存模式登记知识库归属团队，模拟 kb_knowledge_base.team_id。"""
        cls._shared_kb_team_records[int(kb_id)] = int(team_id)

    def __init__(
        self,
        host: str,
        port: int,
        database: str,
        username: str,
        password: str | None = None,
        connect_timeout_seconds: int = 3,
        enabled: bool = False,
    ) -> None:
        self.host = host
        self.port = port
        self.database = database
        self.username = username
        self.password = password or ""
        self.connect_timeout_seconds = connect_timeout_seconds
        self.enabled = enabled
        self._pool: aiomysql.Pool | None = None
        self._memory_mode = not enabled
        self._pending_tasks = self._shared_pending_tasks if self._memory_mode else []
        self._processing_tasks = self._shared_processing_tasks if self._memory_mode else {}
        self._item_records = self._shared_item_records if self._memory_mode else {}
        self._faq_records = self._shared_faq_records if self._memory_mode else {}
        self._identity_records = self._shared_identity_records if self._memory_mode else {}
        self._kb_team_records = self._shared_kb_team_records if self._memory_mode else {}

    def _cache_pending_task(self, task: dict[str, Any]) -> None:
        task_code = task["task_code"]
        self._processing_tasks.pop(task_code, None)
        for index, existing in enumerate(self._pending_tasks):
            if existing.get("task_code") == task_code:
                self._pending_tasks[index] = dict(task)
                return
        self._pending_tasks.append(dict(task))

    def _remove_pending_task(self, task_code: str) -> None:
        self._pending_tasks[:] = [task for task in self._pending_tasks if task.get("task_code") != task_code]

    async def initialize(self) -> None:
        if self._pool is not None or self._memory_mode:
            return
        try:
            self._pool = await aiomysql.create_pool(
                host=self.host,
                port=self.port,
                user=self.username,
                password=self.password,
                db=self.database,
                minsize=1,
                maxsize=5,
                autocommit=True,
                connect_timeout=self.connect_timeout_seconds,
                charset="utf8mb4",
            )
            logger.info(
                "【MySQL】连接池初始化成功 | host=%s | port=%s | database=%s",
                self.host, self.port, self.database,
            )
        except Exception:
            self._memory_mode = True
            logger.exception(
                "【MySQL】连接失败，降级为内存模式 | host=%s | port=%s | database=%s",
                self.host, self.port, self.database,
            )

    def _parse_datetime(self, value: Any) -> datetime | None:
        """统一为 naive 本地时间（与 DB NOW()/CURRENT_TIMESTAMP 一致）。"""
        if not value:
            return None
        parsed = value if isinstance(value, datetime) else datetime.fromisoformat(value)
        return parsed.replace(tzinfo=None) if parsed.tzinfo is not None else parsed

    @staticmethod
    def _parse_int(value: Any) -> int | None:
        """把可选的整型归属字段安全转为 int；空值/非法值返回 None，不猜测默认团队。"""
        if value is None or isinstance(value, bool):
            return None
        if isinstance(value, int):
            return value
        if isinstance(value, str):
            text = value.strip()
            if not text:
                return None
            try:
                return int(text)
            except ValueError:
                return None
        return None

    def _format_datetime(self, value: datetime | None) -> str | None:
        """统一为 naive 本地时间 ISO 字符串。"""
        if value is None:
            return None
        return (value.replace(tzinfo=None) if value.tzinfo is not None else value).isoformat()

    def _serialize_task(self, task: dict[str, Any]) -> tuple[Any, ...]:
        task_id = task.get("id") or snowflake_next_id()
        task["id"] = task_id
        return (
            task_id,
            task["task_code"],
            task["task_type"],
            task.get("task_status", "pending"),
            task.get("item_id"),
            task.get("file_id"),
            task.get("worker_id"),
            int(task.get("retry_count", 0)),
            int(task.get("max_retry_count", 3)),
            json.dumps(task.get("payload", {}), ensure_ascii=False),
            task.get("error_code"),
            task.get("error_message"),
            self._parse_datetime(task.get("heartbeat_at")),
            self._parse_datetime(task.get("next_retry_time")),
        )

    def _row_to_task(self, row: dict[str, Any]) -> dict[str, Any]:
        payload = row.get("payload")
        if isinstance(payload, str):
            payload = json.loads(payload)
        return {
            "task_code": row["task_code"],
            "task_type": row["task_type"],
            "task_status": row["task_status"],
            "item_id": row.get("item_id"),
            "file_id": row.get("file_id"),
            "worker_id": row.get("worker_id"),
            "retry_count": row.get("retry_count", 0),
            "max_retry_count": row.get("max_retry_count", 3),
            "payload": payload or {},
            "error_code": row.get("error_code"),
            "error_message": row.get("error_message"),
            "heartbeat_at": self._format_datetime(row.get("heartbeat_at")),
            "next_retry_time": self._format_datetime(row.get("next_retry_time")),
        }

    async def fetch_pending_tasks(self, limit: int = 10) -> list[dict[str, Any]]:
        await self.initialize()
        if self._memory_mode:
            return await self._fetch_pending_tasks_memory(limit)
        assert self._pool is not None
        sql = """
        SELECT task_code, task_type, task_status, item_id, file_id, worker_id,
             retry_count, max_retry_count, payload, error_code, error_message,
               heartbeat_at, next_retry_time
        FROM kb_task
        WHERE task_status = 'pending'
          AND (next_retry_time IS NULL OR next_retry_time <= NOW())
        ORDER BY updated_at ASC
        LIMIT %s
        """
        async with self._pool.acquire() as connection:
            async with connection.cursor(aiomysql.DictCursor) as cursor:
                await cursor.execute(sql, (limit,))
                rows = await cursor.fetchall()
        tasks = [self._row_to_task(row) for row in rows]
        for task in tasks:
            self._remove_pending_task(task["task_code"])
        logger.info("【MySQL】拉取待处理任务 | count=%d | limit=%d", len(tasks), limit)
        return tasks

    async def push_pending_task(self, task: dict[str, Any]) -> None:
        await self.initialize()
        if self._memory_mode:
            logger.info("【MySQL】推送待处理任务（降级模式）| task_code=%s", task.get("task_code"))
            self._cache_pending_task(task)
            return
        assert self._pool is not None
        async with self._pool.acquire() as connection:
            async with connection.cursor() as cursor:
                await cursor.execute(UPSERT_TASK_SQL, self._serialize_task(task))
        self._cache_pending_task(task)

    async def update_task_progress(self, task_code: str, progress: dict[str, Any]) -> bool:
        """将执行进度合并进 processing 任务的 payload（断点续跑 checkpoint 持久化）。

        仅当任务仍处于 processing 时写入，避免覆盖接管者或终态任务。
        progress 为空 dict 时等价于清除 embedCheckpoint 键。
        """
        await self.initialize()
        if self._memory_mode:
            for bucket in (self._processing_tasks, self._pending_tasks):
                current = bucket.get(task_code)
                if current is not None:
                    payload = dict(current.get("payload") or {})
                    if progress:
                        payload["embedCheckpoint"] = progress
                    else:
                        payload.pop("embedCheckpoint", None)
                    current["payload"] = payload
            return True
        assert self._pool is not None
        async with self._pool.acquire() as connection:
            async with connection.cursor(aiomysql.DictCursor) as cursor:
                await cursor.execute(
                    "SELECT payload FROM kb_task WHERE task_code = %s AND task_status = 'processing'",
                    (task_code,),
                )
                row = await cursor.fetchone()
                if row is None:
                    return False
                payload = row.get("payload") or {}
                if isinstance(payload, str):
                    try:
                        payload = json.loads(payload)
                    except Exception:
                        payload = {}
                if progress:
                    payload["embedCheckpoint"] = progress
                else:
                    payload.pop("embedCheckpoint", None)
                await cursor.execute(
                    "UPDATE kb_task SET payload = %s WHERE task_code = %s AND task_status = 'processing'",
                    (json.dumps(payload, ensure_ascii=False), task_code),
                )
                return cursor.rowcount == 1

    async def list_pending_tasks(self) -> list[dict[str, Any]]:
        await self.initialize()
        if self._memory_mode:
            return [dict(task) for task in self._pending_tasks]
        assert self._pool is not None
        sql = """
        SELECT task_code, task_type, task_status, item_id, file_id, worker_id,
             retry_count, max_retry_count, payload, error_code, error_message,
               heartbeat_at, next_retry_time
        FROM kb_task
        WHERE task_status = 'pending'
        ORDER BY updated_at ASC
        """
        async with self._pool.acquire() as connection:
            async with connection.cursor(aiomysql.DictCursor) as cursor:
                await cursor.execute(sql)
                rows = await cursor.fetchall()
        tasks = [self._row_to_task(row) for row in rows]
        self._pending_tasks = [dict(task) for task in tasks]
        return tasks

    async def mark_task_processing(self, task: dict[str, Any], worker_id: str) -> dict[str, Any] | None:
        """条件认领 pending 任务；返回 None 表示已被其他 Worker 抢占。"""
        await self.initialize()
        processing_task = dict(task)
        processing_task["task_status"] = "processing"
        processing_task["worker_id"] = worker_id
        processing_task["heartbeat_at"] = datetime.now().isoformat()
        if self._memory_mode:
            existing = self._processing_tasks.get(processing_task["task_code"])
            if existing is not None:
                return None
            self._remove_pending_task(processing_task["task_code"])
            self._processing_tasks[processing_task["task_code"]] = dict(processing_task)
            logger.info(
                "【MySQL】任务条件认领为 processing（降级模式）| task_code=%s | worker_id=%s",
                processing_task["task_code"], worker_id,
            )
            return processing_task
        assert self._pool is not None
        async with self._pool.acquire() as connection:
            async with connection.cursor() as cursor:
                await cursor.execute(
                    """
                    UPDATE kb_task
                    SET task_status = 'processing', worker_id = %s, heartbeat_at = NOW(),
                        next_retry_time = NULL, started_at = COALESCE(started_at, NOW())
                    WHERE task_code = %s
                      AND task_status = 'pending'
                      AND (next_retry_time IS NULL OR next_retry_time <= NOW())
                    """,
                    (worker_id, processing_task["task_code"]),
                )
                claimed = cursor.rowcount == 1
        if not claimed:
            return None
        self._remove_pending_task(processing_task["task_code"])
        self._processing_tasks[processing_task["task_code"]] = dict(processing_task)
        return processing_task

    async def finish_task(
        self,
        task: dict[str, Any],
        worker_id: str,
    ) -> bool:
        """按 worker 所有权写入显式终态，避免旧 Worker 覆盖接管者。"""
        await self.initialize()
        if task.get("task_status") not in {"success", "failed", "canceled"}:
            raise ValueError("final task status must be success, failed, or canceled")
        task_code = task["task_code"]
        if self._memory_mode:
            current = self._processing_tasks.get(task_code)
            if current is None or current.get("worker_id") != worker_id:
                return False
            self._processing_tasks.pop(task_code, None)
            self._remove_pending_task(task_code)
            return True
        assert self._pool is not None
        sql = """
        UPDATE kb_task
        SET task_status = %s, error_code = %s, error_message = %s,
            retry_count = %s, max_retry_count = %s, heartbeat_at = NOW(),
            finished_at = NOW()
        WHERE task_code = %s AND task_status = 'processing' AND worker_id = %s
        """
        if task["task_status"] == "success":
            sql = """
            UPDATE kb_task
            SET task_status = %s, error_code = %s, error_message = %s,
                retry_count = %s, max_retry_count = %s, heartbeat_at = NOW(),
                finished_at = NOW()
            WHERE task_code = %s AND task_status IN ('processing', 'success') AND worker_id = %s
            """
        async with self._pool.acquire() as connection:
            async with connection.cursor() as cursor:
                await cursor.execute(
                    sql,
                    (
                        task["task_status"], task.get("error_code"), task.get("error_message"),
                        int(task.get("retry_count", 0)), int(task.get("max_retry_count", 3)),
                        task_code, worker_id,
                    ),
                )
                finished = cursor.rowcount == 1
                if not finished and task["task_status"] == "success":
                    await cursor.execute(
                        "SELECT task_status, worker_id FROM kb_task WHERE task_code = %s",
                        (task_code,),
                    )
                    current = await cursor.fetchone()
                    finished = bool(
                        current
                        and current[0] == "success"
                        and current[1] == worker_id
                    )
        if finished:
            self._processing_tasks.pop(task_code, None)
            self._remove_pending_task(task_code)
        return finished

    async def mark_task_finished(self, task_code: str) -> None:
        """兼容旧调用。新代码必须使用 finish_task 显式持久化终态。"""
        raise RuntimeError("mark_task_finished is unsafe; use finish_task")

    async def sync_item_status_on_callback_failure(self, item_id: int, task_status: str) -> None:
        """兜底：Java callback 失败时，Python 直接更新 kb_item 状态。
        
        仅作为容错手段，正常链路仍通过 Java callback 同步状态。
        """
        await self.initialize()
        if self._memory_mode or not self._pool:
            return
        logger.warning(
            "【兜底】callback失败，直接同步item状态 | item_id=%s | task_status=%s",
            item_id, task_status,
        )
        if task_status == "success":
            sql = """UPDATE kb_item 
                       SET status='active', parse_status='success', 
                           vector_status='success', index_status='success'
                     WHERE id=%s AND is_deleted=0"""
        elif task_status == "failed":
            sql = """UPDATE kb_item 
                       SET status='failed', parse_status='failed'
                     WHERE id=%s AND is_deleted=0"""
        else:
            return
        async with self._pool.acquire() as connection:
            async with connection.cursor() as cursor:
                await cursor.execute(sql, (item_id,))
        logger.info(
            "【兜底】item状态已同步 | item_id=%s | task_status=%s",
            item_id, task_status,
        )

    async def heartbeat_task(self, task_code: str, worker_id: str) -> bool:
        """仅允许当前 processing Worker 刷新心跳；False 表示执行权已丢失。"""
        await self.initialize()
        if self._memory_mode:
            task = self._processing_tasks.get(task_code)
            if task is None or task.get("worker_id") != worker_id:
                return False
            task["heartbeat_at"] = datetime.now().isoformat()
            return True
        assert self._pool is not None
        sql = """
        UPDATE kb_task
        SET heartbeat_at = NOW()
        WHERE task_code = %s AND task_status = 'processing' AND worker_id = %s
        """
        async with self._pool.acquire() as connection:
            async with connection.cursor() as cursor:
                await cursor.execute(sql, (task_code, worker_id))
                updated = cursor.rowcount == 1
        if updated and task_code in self._processing_tasks:
            self._processing_tasks[task_code]["heartbeat_at"] = datetime.now().isoformat()
        return updated

    async def reschedule_task(self, task: dict[str, Any], worker_id: str) -> bool:
        """仅由当前 Worker 将 processing 任务重新放回 pending。"""
        await self.initialize()
        task_code = task["task_code"]
        if self._memory_mode:
            current = self._processing_tasks.get(task_code)
            if current is None or current.get("worker_id") != worker_id:
                return False
            self._processing_tasks.pop(task_code, None)
            self._cache_pending_task(task)
            return True
        assert self._pool is not None
        sql = """
        UPDATE kb_task
        SET task_status = 'pending', worker_id = NULL, error_code = %s, error_message = %s,
            retry_count = %s, max_retry_count = %s, payload = %s, next_retry_time = %s,
            heartbeat_at = NULL
        WHERE task_code = %s AND task_status = 'processing' AND worker_id = %s
        """
        async with self._pool.acquire() as connection:
            async with connection.cursor() as cursor:
                await cursor.execute(
                    sql,
                    (
                        task.get("error_code"),
                        task.get("error_message"),
                        int(task.get("retry_count", 0)),
                        int(task.get("max_retry_count", 3)),
                        json.dumps(task.get("payload", {}), ensure_ascii=False),
                        self._parse_datetime(task.get("next_retry_time")),
                        task_code,
                        worker_id,
                    ),
                )
                rescheduled = cursor.rowcount == 1
        if rescheduled:
            self._processing_tasks.pop(task_code, None)
            self._cache_pending_task(task)
        return rescheduled

    async def fetch_stale_processing_tasks(self, timeout_seconds: int) -> list[dict[str, Any]]:
        await self.initialize()
        if self._memory_mode:
            return await self._fetch_stale_processing_tasks_memory(timeout_seconds)
        assert self._pool is not None
        sql = """
        SELECT task_code, task_type, task_status, item_id, file_id, worker_id,
             retry_count, max_retry_count, payload, error_code, error_message,
               heartbeat_at, next_retry_time
        FROM kb_task
        WHERE task_status = 'processing'
          AND heartbeat_at IS NOT NULL
          AND heartbeat_at <= DATE_SUB(NOW(), INTERVAL %s SECOND)
        ORDER BY heartbeat_at ASC
        """
        async with self._pool.acquire() as connection:
            async with connection.cursor(aiomysql.DictCursor) as cursor:
                await cursor.execute(sql, (timeout_seconds,))
                rows = await cursor.fetchall()
        tasks = [self._row_to_task(row) for row in rows]
        seen_task_codes = {task["task_code"] for task in tasks}
        now = datetime.now()
        for task in self._processing_tasks.values():
            task_code = task.get("task_code")
            if task_code in seen_task_codes:
                continue
            heartbeat_time = self._parse_datetime(task.get("heartbeat_at"))
            if heartbeat_time is None:
                continue
            if heartbeat_time <= now - timedelta(seconds=timeout_seconds):
                tasks.append(dict(task))
        logger.info("【MySQL】拉取超时处理中任务 | timeout=%ds | count=%d", timeout_seconds, len(tasks))
        return tasks

    async def list_processing_tasks(self) -> list[dict[str, Any]]:
        await self.initialize()
        if self._memory_mode:
            return [dict(task) for task in self._processing_tasks.values()]
        assert self._pool is not None
        sql = """
        SELECT task_code, task_type, task_status, item_id, file_id, worker_id,
             retry_count, max_retry_count, payload, error_code, error_message,
               heartbeat_at, next_retry_time
        FROM kb_task
        WHERE task_status = 'processing'
        ORDER BY updated_at ASC
        """
        async with self._pool.acquire() as connection:
            async with connection.cursor(aiomysql.DictCursor) as cursor:
                await cursor.execute(sql)
                rows = await cursor.fetchall()
        tasks = [self._row_to_task(row) for row in rows]
        self._processing_tasks = {task["task_code"]: dict(task) for task in tasks}
        return tasks

    async def get_task(self, task_code: str) -> dict[str, Any] | None:
        await self.initialize()
        if self._memory_mode:
            for task in self._pending_tasks:
                if task.get("task_code") == task_code:
                    return dict(task)
            task = self._processing_tasks.get(task_code)
            return dict(task) if task is not None else None

        assert self._pool is not None
        sql = """
        SELECT task_code, task_type, task_status, item_id, file_id, worker_id,
             retry_count, max_retry_count, payload, error_code, error_message,
               heartbeat_at, next_retry_time
        FROM kb_task
        WHERE task_code = %s
        LIMIT 1
        """
        async with self._pool.acquire() as connection:
            async with connection.cursor(aiomysql.DictCursor) as cursor:
                await cursor.execute(sql, (task_code,))
                row = await cursor.fetchone()
        if not row:
            return None
        return self._row_to_task(row)

    async def seed_demo_task(self) -> None:
        await self.push_pending_task(
            {
                "task_code": "task-demo-1",
                "task_type": "parse",
                "task_status": "pending",
                "payload": {
                    "rawText": "skeleton payload",
                    "parseMode": "text",
                    "effectiveConfigVersion": "draft",
                    "configSnapshot": {
                        "chunkStrategy": "title",
                        "chunkSize": 1000,
                        "overlapSize": 100,
                        "embeddingModel": "placeholder-embedding-model",
                        "embeddingDimension": 1024,
                    },
                },
            }
        )

    async def write_compensation_record(
        self,
        item_id: str | None,
        kb_id: str | None,
        chunk_ids: list[str],
        replica_type: str,
        reason: str = "",
        task_code: str = "",
    ) -> None:
        """Write a dual-write rollback compensation record.

        Used when one side of Qdrant/OpenSearch fails and the rollback
        of the other side also fails. Java periodic reconciliation picks
        these up later.
        """
        if not chunk_ids:
            return
        await self.initialize()
        if self._memory_mode:
            logger.warning(
                "【MySQL】补偿记录（降级模式，跳过）| item_id=%s | kb_id=%s | chunks=%d | replica=%s",
                item_id, kb_id, len(chunk_ids), replica_type,
            )
            return
        assert self._pool is not None
        async with self._pool.acquire() as conn:
            async with conn.cursor() as cur:
                await cur.execute(
                    """INSERT INTO kb_replica_compensation
                       (id, item_id, kb_id, chunk_ids, replica_type, reason, task_code, status)
                       VALUES (%s, %s, %s, %s, %s, %s, %s, 'pending')""",
                    (snowflake_next_id(), item_id, kb_id, json.dumps(chunk_ids), replica_type, reason, task_code or ""),
                )

    async def check_duplicate_by_hash(
        self, kb_id: str, file_hash: str
    ) -> str | None:
        """Return existing item_id if same kb already has same hash, else None."""
        await self.initialize()
        if self._memory_mode:
            return None
        assert self._pool is not None
        async with self._pool.acquire() as conn:
            async with conn.cursor() as cur:
                await cur.execute(
                    "SELECT ki.id FROM kb_item ki "
                    "JOIN kb_file_asset kf ON ki.file_id = kf.id "
                    "WHERE ki.kb_id = %s AND kf.file_hash = %s AND ki.is_deleted = 0 LIMIT 1",
                    (kb_id, file_hash),
                )
                row = await cur.fetchone()
        return str(row[0]) if row else None

    async def get_item_metadata(self, item_id: str) -> dict[str, Any] | None:
        """Get kb_item / kb_file_asset metadata needed for task execution."""
        await self.initialize()
        if self._memory_mode:
            return None
        assert self._pool is not None
        async with self._pool.acquire() as conn:
            async with conn.cursor(aiomysql.DictCursor) as cur:
                await cur.execute(
                    "SELECT ki.id, ki.kb_id, ki.team_id, ki.file_id, ki.parse_mode, ki.knowledge_type, "
                    "ki.source_type, ki.source_ref, ki.source_url, ki.title, ki.ext_attrs, "
                    "kf.object_key, kf.file_name "
                    "FROM kb_item ki "
                    "LEFT JOIN kb_file_asset kf ON ki.file_id = kf.id "
                    "WHERE ki.id = %s AND ki.is_deleted = 0 LIMIT 1",
                    (item_id,),
                )
                row = await cur.fetchone()
        if not row:
            return None

        metadata = dict(row)
        if metadata.get("object_key"):
            return metadata

        ext_attrs = metadata.get("ext_attrs")
        if not isinstance(ext_attrs, str) or not ext_attrs.strip():
            return metadata
        try:
            parsed_ext_attrs = json.loads(ext_attrs)
        except (TypeError, json.JSONDecodeError):
            logger.warning("知识对象扩展属性不是有效 JSON，无法恢复 object_key | item_id=%s", item_id)
            return metadata
        object_key = parsed_ext_attrs.get("objectKey") if isinstance(parsed_ext_attrs, dict) else None
        if isinstance(object_key, str) and object_key.strip():
            metadata["object_key"] = object_key.strip()
        return metadata

    async def save_chunks(self, chunks: list[dict[str, Any]]) -> int:
        """将分块写入 kb_item_chunk 表，供前端切片预览读取。"""
        if not chunks:
            return 0
        await self.initialize()
        if self._memory_mode:
            logger.info("【MySQL】跳过写分块（降级模式）| chunks=%d", len(chunks))
            return 0
        assert self._pool is not None
        written = 0
        async with self._pool.acquire() as conn:
            async with conn.cursor() as cur:
                for chunk in chunks:
                    await cur.execute(
                        UPSERT_CHUNK_SQL,
                        (
                            snowflake_next_id(),
                            str(chunk.get("item_id", "")),
                            int(chunk.get("kb_id", 0)) if chunk.get("kb_id") else None,
                            self._parse_int(chunk.get("team_id")),
                            int(chunk.get("chunk_no", 0)),
                            chunk.get("chunk_type", "text"),
                            (chunk.get("title") or "")[:500],
                            chunk.get("source_page"),
                            chunk.get("image_object_key"),
                            chunk.get("token_count"),
                            len(chunk.get("chunk_text", "") or chunk.get("content", "")),
                            chunk.get("chunk_text") or chunk.get("content", "") or "",
                            chunk.get("summary") or chunk.get("chunk_summary"),
                            chunk.get("chunk_id"),  # chunk_id（与 Neo4j Chunk.chunk_id 一致）
                            chunk.get("chunk_id"),  # vector_id
                            chunk.get("chunk_id"),  # search_doc_id
                            int(chunk.get("version_no", 1)),
                            int(chunk.get("is_effective", 1)),
                        ),
                    )
                    written += 1
        logger.info("【MySQL】分块写入完成 | 总数=%d | 成功=%d", len(chunks), written)
        return written

    async def save_generated_questions(self, questions: list[dict[str, Any]]) -> int:
        """将自动生成的候选问句写入 kb_faq_generated_question（幂等：item+question 唯一键）。

        旁路写入：任何失败都记录并跳过，不抛出，绝不影响主索引链路。
        """
        if not questions:
            return 0
        await self.initialize()
        if self._memory_mode:
            logger.info("【MySQL】跳过写候选问句（降级模式）| count=%d", len(questions))
            return 0
        assert self._pool is not None
        written = 0
        sql = (
            "INSERT IGNORE INTO kb_faq_generated_question "
            "(id, kb_id, item_id, chunk_no, question, source, status, quality_score, generator) "
            "VALUES (%s, %s, %s, %s, %s, 'auto', 'draft', %s, %s)"
        )
        try:
            async with self._pool.acquire() as conn:
                async with conn.cursor() as cur:
                    for q in questions:
                        await cur.execute(sql, (
                            snowflake_next_id(),
                            int(q.get("kb_id", 0) or 0),
                            int(q.get("item_id", 0) or 0),
                            q.get("chunk_no"),
                            (q.get("question") or "")[:512],
                            q.get("quality_score"),
                            (q.get("generator") or "question_worker")[:64],
                        ))
                        written += cur.rowcount or 0
            logger.info("【MySQL】候选问句写入完成 | 提交=%d | 实际新增=%d", len(questions), written)
        except Exception as exc:
            logger.warning("【MySQL】候选问句写入失败（旁路不阻断）| error=%s", str(exc)[:300])
        return written

    async def close(self) -> None:
        if self._pool is not None:
            self._pool.close()
            await self._pool.wait_closed()
            self._pool = None

    async def get_chunks(self, item_id: str, version_no: int | None = None) -> list[dict[str, Any]]:
        """读取某个 item 的切片，供 re-embed 使用。

        默认只读生效版本；指定 version_no 时读该版本（用于回滚到历史版本的 re-embed）。
        """
        await self.initialize()
        if self._memory_mode:
            return []
        assert self._pool is not None
        if version_no is None:
            sql = """
            SELECT id, item_id, kb_id, team_id, chunk_no, chunk_type, section_title,
                   source_page, image_object_key, token_count, char_count, chunk_text, chunk_summary, chunk_id, vector_id,
                   version_no, is_effective
            FROM kb_item_chunk
            WHERE item_id = %s AND chunk_text IS NOT NULL AND chunk_text != ''
              AND is_effective = 1
            ORDER BY chunk_no
            """
            params: tuple = (item_id,)
        else:
            sql = """
            SELECT id, item_id, kb_id, team_id, chunk_no, chunk_type, section_title,
                   source_page, image_object_key, token_count, char_count, chunk_text, chunk_summary, chunk_id, vector_id,
                   version_no, is_effective
            FROM kb_item_chunk
            WHERE item_id = %s AND version_no = %s AND chunk_text IS NOT NULL AND chunk_text != ''
            ORDER BY chunk_no
            """
            params = (item_id, version_no)
        async with self._pool.acquire() as conn:
            async with conn.cursor(aiomysql.DictCursor) as cur:
                await cur.execute(sql, params)
                rows = await cur.fetchall()
        return [dict(row) for row in rows]

    async def set_effective_version(self, item_id: str, version_no: int) -> int:
        """把指定 item 的生效版本切到 version_no：该版本 is_effective=1，其余=0。

        返回被更新为生效的行数。供新版本写入后的切换、以及回滚使用。
        """
        await self.initialize()
        if self._memory_mode or not self._pool:
            return 0
        async with self._pool.acquire() as conn:
            async with conn.cursor() as cur:
                await cur.execute(
                    "UPDATE kb_item_chunk SET is_effective = 0 "
                    "WHERE item_id = %s AND is_effective != 0",
                    (item_id,),
                )
                await cur.execute(
                    "UPDATE kb_item_chunk SET is_effective = 1 "
                    "WHERE item_id = %s AND version_no = %s",
                    (item_id, version_no),
                )
                return int(cur.rowcount)

    async def get_kb_team_id(self, kb_id: Any) -> int | None:
        """按知识库 ID 取所属团队（kb_knowledge_base.team_id），作为条目/分片团队归属的权威来源。"""
        kb_id_int = self._parse_int(kb_id)
        if kb_id_int is None:
            return None
        await self.initialize()
        if self._memory_mode:
            return self._kb_team_records.get(kb_id_int)
        assert self._pool is not None
        async with self._pool.acquire() as conn:
            async with conn.cursor() as cur:
                await cur.execute(
                    "SELECT team_id FROM kb_knowledge_base WHERE id = %s LIMIT 1",
                    (kb_id_int,),
                )
                row = await cur.fetchone()
        if not row:
            return None
        return self._parse_int(row[0])

    async def _resolve_team_id(self, record: dict[str, Any], kb_id: Any) -> int | None:
        """解析同步记录的团队归属：优先入参 teamId，缺失时回查知识库归属；不猜测默认团队。"""
        explicit = self._parse_int(record.get("teamId"))
        if explicit is not None:
            return explicit
        return await self.get_kb_team_id(kb_id)

    async def upsert_sync_item(self, record: dict[str, Any]) -> dict[str, Any]:
        await self.initialize()
        normalized = self._normalize_sync_item(record)
        if normalized.get("team_id") is None:
            normalized["team_id"] = await self._resolve_team_id(record, normalized["kb_id"])
        source_key = self._build_source_key(normalized["source_type"], normalized["source_ref"])
        if self._memory_mode:
            existing = self._item_records.get(source_key)
            item_id = existing["id"] if existing else str(len(self._item_records) + 1)
            disposition = "created" if existing is None else (
                "unchanged" if existing.get("content_text") == normalized["content_text"] else "updated"
            )
            stored = {**normalized, "id": item_id, "sync_disposition": disposition}
            self._item_records[source_key] = stored
            return dict(stored)

        assert self._pool is not None
        lookup_sql = """
        SELECT id, team_id, title, source_url, content_hash, version_no, summary, content_text, parse_mode,
               parse_status, vector_status, index_status, current_version, effective_version, acl_json
        FROM kb_item
        WHERE kb_id = %s AND source_type = %s AND source_ref = %s AND is_deleted = 0
        LIMIT 1
        """
        insert_sql = """
        INSERT INTO kb_item (
            id, kb_id, team_id, title, knowledge_type, ingest_mode, source_type, source_ref,
            content_hash, source_url, version_no, summary, content_text, status, parse_mode, parse_status,
            vector_status, index_status, current_version, effective_version, acl_json
        ) VALUES (
            %s, %s, %s, %s, %s, %s, %s, %s,
            %s, %s, %s, %s, %s, %s, %s, %s,
            %s, %s, %s, %s, %s
        )
        """
        update_sql = """
        UPDATE kb_item
        SET team_id = %s,
            title = %s,
            source_url = %s,
            content_hash = %s,
            version_no = %s,
            summary = %s,
            content_text = %s,
            parse_mode = %s,
            parse_status = %s,
            vector_status = %s,
            index_status = %s,
            current_version = %s,
            effective_version = %s,
            acl_json = %s,
            updated_at = CURRENT_TIMESTAMP
        WHERE id = %s
        """
        async with self._pool.acquire() as connection:
            async with connection.cursor(aiomysql.DictCursor) as cursor:
                await cursor.execute(
                    lookup_sql,
                    (normalized["kb_id"], normalized["source_type"], normalized["source_ref"]),
                )
                existing = await cursor.fetchone()
                if existing:
                    item_id = str(existing["id"])
                    current_version = int(existing.get("current_version") or normalized["current_version"])
                    effective_version = int(existing.get("effective_version") or normalized["effective_version"])
                    candidate = {
                        **normalized,
                        "current_version": max(current_version, normalized["current_version"]),
                        "effective_version": max(effective_version, normalized["effective_version"]),
                    }
                    comparable_fields = (
                        "team_id", "title", "source_url", "content_hash", "version_no", "summary", "content_text",
                        "parse_mode", "parse_status", "vector_status", "index_status",
                        "current_version", "effective_version",
                    )
                    acl_changed = self._acl_changed(existing.get("acl_json"), candidate["acl_json"])
                    if all(existing.get(field) == candidate[field] for field in comparable_fields) and not acl_changed:
                        disposition = "unchanged"
                    else:
                        await cursor.execute(
                            update_sql,
                            (
                                candidate["team_id"],
                                candidate["title"],
                                candidate["source_url"],
                                candidate["content_hash"],
                                candidate["version_no"],
                                candidate["summary"],
                                candidate["content_text"],
                                candidate["parse_mode"],
                                candidate["parse_status"],
                                candidate["vector_status"],
                                candidate["index_status"],
                                candidate["current_version"],
                                candidate["effective_version"],
                                json.dumps(candidate["acl_json"], ensure_ascii=False),
                                item_id,
                            ),
                        )
                        disposition = "updated"
                else:
                    await cursor.execute(
                        insert_sql,
                        (
                            snowflake_next_id(),
                            normalized["kb_id"],
                            normalized["team_id"],
                            normalized["title"],
                            normalized["knowledge_type"],
                            normalized["ingest_mode"],
                            normalized["source_type"],
                            normalized["source_ref"],
                            normalized["content_hash"],
                            normalized["source_url"],
                            normalized["version_no"],
                            normalized["summary"],
                            normalized["content_text"],
                            normalized["status"],
                            normalized["parse_mode"],
                            normalized["parse_status"],
                            normalized["vector_status"],
                            normalized["index_status"],
                            normalized["current_version"],
                            normalized["effective_version"],
                            json.dumps(normalized["acl_json"], ensure_ascii=False),
                        ),
                    )
                    item_id = str(cursor.lastrowid)
                    disposition = "created"
        stored = {**normalized, "id": item_id, "sync_disposition": disposition}
        self._item_records[source_key] = stored
        return stored

    async def upsert_sync_faq(self, record: dict[str, Any]) -> dict[str, Any]:
        await self.initialize()
        normalized = self._normalize_sync_faq(record)
        if normalized.get("team_id") is None:
            normalized["team_id"] = await self._resolve_team_id(record, normalized["kb_id"])
        source_key = self._build_source_key(normalized["source_type"], normalized["source_ref"])
        if self._memory_mode:
            existing = self._faq_records.get(source_key)
            faq_id = existing.get("id", str(len(self._faq_records) + 1)) if existing else str(len(self._faq_records) + 1)
            disposition = "created" if existing is None else (
                "unchanged" if all(existing.get(field) == normalized[field] for field in normalized) else "updated"
            )
            stored = {**normalized, "id": faq_id, "sync_disposition": disposition}
            self._faq_records[source_key] = stored
            return dict(stored)

        assert self._pool is not None
        lookup_sql = """
        SELECT id, item_id, team_id, answer, source_url, visibility_scope, version_no, status
        FROM kb_faq
        WHERE source_type = %s AND source_url <=> %s AND question = %s
        LIMIT 1
        """
        insert_sql = """
        INSERT INTO kb_faq (
            id, kb_id, item_id, team_id, question, answer, source_type, source_url,
            visibility_scope, version_no, status
        ) VALUES (
            %s, %s, %s, %s, %s, %s, %s, %s,
            %s, %s, %s
        )
        """
        update_sql = """
        UPDATE kb_faq
        SET item_id = %s,
            team_id = %s,
            answer = %s,
            source_url = %s,
            visibility_scope = %s,
            version_no = %s,
            status = %s,
            updated_at = CURRENT_TIMESTAMP
        WHERE id = %s
        """
        async with self._pool.acquire() as connection:
            async with connection.cursor(aiomysql.DictCursor) as cursor:
                await cursor.execute(
                    lookup_sql,
                    (normalized["source_type"], normalized["source_url"], normalized["question"]),
                )
                existing = await cursor.fetchone()
                if existing:
                    faq_id = str(existing["id"])
                    comparable_fields = (
                        "item_id", "team_id", "answer", "source_url", "visibility_scope", "version_no", "status",
                    )
                    if all(existing.get(field) == normalized[field] for field in comparable_fields):
                        disposition = "unchanged"
                    else:
                        await cursor.execute(
                            update_sql,
                            (
                                normalized["item_id"],
                                normalized["team_id"],
                                normalized["answer"],
                                normalized["source_url"],
                                normalized["visibility_scope"],
                                normalized["version_no"],
                                normalized["status"],
                                faq_id,
                            ),
                        )
                        disposition = "updated"
                else:
                    await cursor.execute(
                        insert_sql,
                        (
                            snowflake_next_id(),
                            normalized["kb_id"],
                            normalized["item_id"],
                            normalized["team_id"],
                            normalized["question"],
                            normalized["answer"],
                            normalized["source_type"],
                            normalized["source_url"],
                            normalized["visibility_scope"],
                            normalized["version_no"],
                            normalized["status"],
                        ),
                    )
                    faq_id = str(cursor.lastrowid)
                    disposition = "created"
        stored = {**normalized, "id": faq_id, "sync_disposition": disposition}
        self._faq_records[source_key] = stored
        return stored

    async def list_sync_items(self) -> list[dict[str, Any]]:
        return [dict(item) for item in self._item_records.values()]

    # ── 文档级 ACL 周期重拉（快照更新） ────────────────────────────────

    async def list_items_by_source(self, kb_id: Any, source_type: str) -> list[dict[str, Any]]:
        """按知识库 + 源类型列出尚未删除的文档条目（供 ACL 周期重拉逐文档拉取权限）。

        只回传重拉所需的最小字段：id / source_ref / acl_json（当前快照）。
        FAQ 不属于文档级 ACL 判定范围，不纳入重拉范围。
        """
        await self.initialize()
        normalized_source_type = (source_type or "").strip().lower()
        if self._memory_mode:
            result: list[dict[str, Any]] = []
            for item in self._item_records.values():
                if str(item.get("knowledge_type", "document")) != "document":
                    continue
                if str(item.get("kb_id")) != str(kb_id):
                    continue
                if str(item.get("source_type")) != normalized_source_type:
                    continue
                result.append(self._acl_snapshot_row(item))
            return result

        assert self._pool is not None
        sql = """
            SELECT id, source_ref, acl_json
            FROM kb_item
            WHERE kb_id = %s AND source_type = %s AND is_deleted = 0 AND knowledge_type = 'document'
            ORDER BY id
        """
        async with self._pool.acquire() as connection:
            async with connection.cursor(aiomysql.DictCursor) as cursor:
                await cursor.execute(sql, (kb_id, normalized_source_type))
                rows = await cursor.fetchall()
        return [self._acl_snapshot_row(row) for row in rows]

    async def update_item_acl(self, item_id: Any, acl: dict[str, Any]) -> dict[str, Any]:
        """只更新单个文档的 acl_json 快照，不触碰正文/版本/状态等其它字段。

        失败由调用方在调用前处理：本方法只负责把已确认的新快照落库；
        落库失败抛异常，由编排器判定为该条目本次重拉失败，保持旧快照不动。
        返回规范化后的 acl 快照 dict。
        """
        await self.initialize()
        normalized = self._normalize_acl(acl)
        item_id_str = str(item_id)
        if self._memory_mode:
            for record in self._item_records.values():
                if str(record.get("id")) == item_id_str:
                    record["acl_json"] = normalized
                    return dict(normalized)
            raise KeyError(f"item not found in memory state: {item_id_str}")

        assert self._pool is not None
        async with self._pool.acquire() as connection:
            async with connection.cursor(aiomysql.DictCursor) as cursor:
                await cursor.execute(
                    "UPDATE kb_item SET acl_json = %s, updated_at = CURRENT_TIMESTAMP WHERE id = %s AND is_deleted = 0",
                    (json.dumps(normalized, ensure_ascii=False), item_id_str),
                )
                if cursor.rowcount == 0:
                    raise KeyError(f"item not found: {item_id_str}")
        return normalized

    @staticmethod
    def _acl_snapshot_row(row: dict[str, Any]) -> dict[str, Any]:
        """把一条记录规整为 ACL 重拉所需的最小快照行（acl_json 统一为 dict）。"""
        raw = row.get("acl_json")
        if isinstance(raw, str):
            try:
                raw = json.loads(raw)
            except (ValueError, TypeError):
                raw = None
        return {
            "id": str(row.get("id")),
            "source_ref": row.get("source_ref") or "",
            "acl_json": MySQLClient._normalize_acl(raw) if not isinstance(raw, dict) else raw,
        }

    # ── 外部身份映射（external_identity_map） ─────────────────────────

    async def upsert_external_identities(self, records: list[dict[str, Any]]) -> list[dict[str, Any]]:
        """把源端身份（用户/组）写入 external_identity_map 并尝试自动匹配平台用户。

        入参每条记录键：source_type / identity_type(user|group) / external_id /
        display_name / email / mobile（均为可选，除前三项）。

        语义（与 Java 管理端 ExternalIdentityMapUseCase 保持一致）：
        - 唯一键 (source_type, identity_type, external_id) 幂等 upsert，id 用雪花算法生成；
        - 自动匹配仅针对 user，且只在 platform_id 仍为 NULL 时尝试：
          email 唯一命中 active 平台用户 → platform_id=user.id, auto_matched=1；
          email 未命中/冲突时，mobile 唯一命中才匹配；
          未命中或冲突 → platform_id 保持 NULL, auto_matched=0（fail-closed，等人工核对）；
          group 不自动匹配（platform_id 留 NULL）；
        - 管理员已设置 platform_id 的人工映射，以及 auto_matched=0 的待核对记录，不被覆写；
          后续同步只刷新 display_name/updated_at。
        """
        if not records:
            return []
        normalized: list[dict[str, Any]] = []
        for record in records:
            if not isinstance(record, dict):
                continue
            source_type = str(record.get("source_type") or "").strip().lower()
            identity_type = str(record.get("identity_type") or "user").strip().lower()
            external_id = str(record.get("external_id") or "").strip()
            if not source_type or identity_type not in {"user", "group"} or not external_id:
                continue
            normalized.append({
                "source_type": source_type,
                "identity_type": identity_type,
                "external_id": external_id,
                "display_name": (str(record.get("display_name") or "").strip() or None),
                "email": (str(record.get("email") or "").strip().lower() or None),
                "mobile": (str(record.get("mobile") or "").strip() or None),
            })
        if not normalized:
            return []

        await self.initialize()
        results: list[dict[str, Any]] = []
        if self._memory_mode:
            for record in normalized:
                results.append(self._upsert_identity_memory(record))
            return results

        assert self._pool is not None
        async with self._pool.acquire() as connection:
            async with connection.cursor(aiomysql.DictCursor) as cursor:
                for record in normalized:
                    results.append(await self._upsert_identity_db(cursor, record))
        return results

    def _upsert_identity_memory(self, record: dict[str, Any]) -> dict[str, Any]:
        key = (record["source_type"], record["identity_type"], record["external_id"])
        existing = self._identity_records.get(key)
        now = datetime.now().isoformat(timespec="seconds")
        if existing is not None:
            # 已存在：已有 platform_id 的人工/自动映射一律不动，仅刷新展示名/时间；
            # 仍为 NULL 的（未匹配待人工核对）再次尝试自动匹配并回填。
            existing["display_name"] = record["display_name"] or existing.get("display_name")
            existing["updated_at"] = now
            if existing.get("platform_id") is None:
                platform_id, auto_matched = self._auto_match_memory(record)
                if platform_id is not None:
                    existing["platform_id"] = platform_id
                    existing["auto_matched"] = auto_matched
            self._identity_records[key] = existing
            return dict(existing)
        platform_id, auto_matched = self._auto_match_memory(record)
        stored = {
            "id": str(snowflake_next_id()),
            "source_type": record["source_type"],
            "identity_type": record["identity_type"],
            "external_id": record["external_id"],
            "platform_id": platform_id,
            "display_name": record["display_name"],
            "auto_matched": auto_matched,
            "created_at": now,
            "updated_at": now,
        }
        self._identity_records[key] = stored
        return dict(stored)

    async def _upsert_identity_db(self, cursor: Any, record: dict[str, Any]) -> dict[str, Any]:
        lookup_sql = """
        SELECT id, source_type, identity_type, external_id, platform_id, display_name, auto_matched
        FROM external_identity_map
        WHERE source_type = %s AND identity_type = %s AND external_id = %s
        LIMIT 1
        """
        await cursor.execute(
            lookup_sql,
            (record["source_type"], record["identity_type"], record["external_id"]),
        )
        existing = await cursor.fetchone()
        if existing is not None:
            # 已存在：人工 platform_id / auto_matched 不动，仅刷新展示名与时间；
            # platform_id 仍为 NULL 的再次尝试自动匹配，命中才回填。
            display_name = record["display_name"] or existing.get("display_name")
            if existing.get("platform_id") is None:
                platform_id, auto_matched = await self._auto_match_db(cursor, record)
                if platform_id is not None:
                    await cursor.execute(
                        "UPDATE external_identity_map SET platform_id = %s, auto_matched = %s, "
                        "display_name = %s, updated_at = CURRENT_TIMESTAMP WHERE id = %s",
                        (platform_id, 1 if auto_matched else 0, display_name, existing["id"]),
                    )
                    existing["platform_id"] = platform_id
                    existing["auto_matched"] = auto_matched
                    existing["display_name"] = display_name
                    return existing
            await cursor.execute(
                "UPDATE external_identity_map SET display_name = %s, updated_at = CURRENT_TIMESTAMP "
                "WHERE id = %s",
                (display_name, existing["id"]),
            )
            existing["display_name"] = display_name
            return existing

        platform_id, auto_matched = await self._auto_match_db(cursor, record)
        identity_id = snowflake_next_id()
        insert_sql = """
        INSERT INTO external_identity_map (
            id, source_type, identity_type, external_id, platform_id, display_name,
            auto_matched, created_at, updated_at
        ) VALUES (%s, %s, %s, %s, %s, %s, %s, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
        """
        await cursor.execute(
            insert_sql,
            (
                identity_id,
                record["source_type"],
                record["identity_type"],
                record["external_id"],
                platform_id,
                record["display_name"],
                1 if auto_matched else 0,
            ),
        )
        return {
            "id": str(identity_id),
            "source_type": record["source_type"],
            "identity_type": record["identity_type"],
            "external_id": record["external_id"],
            "platform_id": platform_id,
            "display_name": record["display_name"],
            "auto_matched": auto_matched,
        }

    def _auto_match_memory(self, record: dict[str, Any]) -> tuple[int | None, bool]:
        if record["identity_type"] != "user":
            return None, False
        users = [
            user for user in self._shared_sys_users
            if str(user.get("status") or "").strip().lower() == "active"
        ]
        email = record.get("email")
        if email:
            matches = [u for u in users if str(u.get("email") or "").strip().lower() == email]
            if len(matches) == 1:
                return int(matches[0]["id"]), True
        mobile = record.get("mobile")
        if mobile:
            matches = [u for u in users if str(u.get("mobile") or "").strip() == mobile]
            if len(matches) == 1:
                return int(matches[0]["id"]), True
        return None, False

    async def _auto_match_db(self, cursor: Any, record: dict[str, Any]) -> tuple[int | None, bool]:
        """按 email 优先、mobile 其次，唯一命中 active 平台用户才自动匹配。"""
        if record["identity_type"] != "user":
            return None, False
        email = record.get("email")
        if email:
            await cursor.execute(
                "SELECT id FROM sys_user WHERE status = 'active' AND LOWER(email) = %s LIMIT 2",
                (email,),
            )
            rows = await cursor.fetchall()
            if len(rows) == 1:
                return int(rows[0]["id"]), True
        mobile = record.get("mobile")
        if mobile:
            await cursor.execute(
                "SELECT id FROM sys_user WHERE status = 'active' AND mobile = %s LIMIT 2",
                (mobile,),
            )
            rows = await cursor.fetchall()
            if len(rows) == 1:
                return int(rows[0]["id"]), True
        return None, False

    async def list_sync_faqs(self) -> list[dict[str, Any]]:
        return [dict(item) for item in self._faq_records.values()]

    async def get_sync_item(self, item_id: str) -> dict[str, Any] | None:
        await self.initialize()
        if self._memory_mode:
            for item in self._item_records.values():
                if str(item.get("id")) == str(item_id):
                    return dict(item)
            return None

        assert self._pool is not None
        sql = """
        SELECT id, kb_id, team_id, title, knowledge_type, ingest_mode, source_type, source_ref,
               source_url, version_no, summary, content_text, status, parse_mode,
               parse_status, vector_status, index_status, current_version, effective_version
        FROM kb_item
        WHERE id = %s AND is_deleted = 0
        LIMIT 1
        """
        async with self._pool.acquire() as connection:
            async with connection.cursor(aiomysql.DictCursor) as cursor:
                await cursor.execute(sql, (item_id,))
                row = await cursor.fetchone()
        if not row:
            return None
        normalized = {
            "id": str(row["id"]),
            "kb_id": row["kb_id"],
            "team_id": row.get("team_id"),
            "title": row["title"],
            "knowledge_type": row["knowledge_type"],
            "ingest_mode": row["ingest_mode"],
            "source_type": row["source_type"],
            "source_ref": row["source_ref"],
            "source_url": row.get("source_url"),
            "version_no": row.get("version_no"),
            "summary": row.get("summary"),
            "content_text": row.get("content_text") or "",
            "status": row["status"],
            "parse_mode": row.get("parse_mode") or "text",
            "parse_status": row.get("parse_status") or "pending",
            "vector_status": row.get("vector_status") or "pending",
            "index_status": row.get("index_status") or "pending",
            "current_version": int(row.get("current_version") or 1),
            "effective_version": int(row.get("effective_version") or 1),
        }
        self._item_records[self._build_source_key(normalized["source_type"], normalized["source_ref"])] = normalized
        return normalized

    def _normalize_sync_item(self, record: dict[str, Any]) -> dict[str, Any]:
        return {
            "kb_id": int(record.get("kbId", 1)),
            # 团队归属：入参 teamId 缺失时留 None，由 _resolve_team_id 按 kbId 回查知识库归属（绝不默认猜 1）
            "team_id": self._parse_int(record.get("teamId")),
            "title": record.get("title") or record.get("fileName") or record.get("sourceRef") or "Imported Item",
            "knowledge_type": record.get("knowledgeType", "document"),
            "ingest_mode": record.get("ingestMode", "sync"),
            "source_type": record.get("sourceType", "manual"),
            "source_ref": record.get("sourceRef") or record.get("externalId") or record.get("docKey")
                or record.get("title") or "unknown-ref",
            "source_url": record.get("sourceUrl"),
            "content_hash": self._resolve_content_hash(record),
            "version_no": record.get("externalVersion") or record.get("versionNo"),
            "summary": record.get("summary"),
            "content_text": record.get("rawText") or record.get("contentText") or "",
            "status": record.get("status", "active"),
            "parse_mode": record.get("parseMode", "text"),
            "parse_status": record.get("parseStatus", "pending"),
            "vector_status": record.get("vectorStatus", "pending"),
            "index_status": record.get("indexStatus", "pending"),
            "current_version": int(record.get("currentVersion", 1)),
            "effective_version": int(record.get("effectiveVersion", 1)),
            # 文档级 ACL（P3）：源连接器产出的 acl dict，落 kb_item.acl_json。
            # 无 ACL 信息时写 inherit，表示继承知识库可见范围（fail-closed 由检索侧保证）。
            "acl_json": self._normalize_acl(record.get("acl")),
        }

    @staticmethod
    def _normalize_acl(value: Any) -> dict[str, Any]:
        """把连接器产出的 acl（dict 或 Acl.to_payload()）规范为入库 JSON。

        缺字段一律按 inherit 处理，不 fail-open 为 public。
        """
        mode = "inherit"
        result: dict[str, Any] = {
            "mode": mode,
            "allowUsers": [],
            "denyUsers": [],
            "allowGroups": [],
            "denyGroups": [],
        }
        if not isinstance(value, dict):
            return result
        raw_mode = str(value.get("mode") or "inherit").lower()
        if raw_mode in ("inherit", "public", "restricted"):
            result["mode"] = raw_mode
        for key in ("allowUsers", "denyUsers", "allowGroups", "denyGroups"):
            raw = value.get(key) or []
            if isinstance(raw, (list, tuple)):
                result[key] = [str(x) for x in raw]
        return result

    @classmethod
    def _acl_changed(cls, existing: Any, candidate: dict[str, Any]) -> bool:
        """比较 DB 中的 acl_json（可能是 dict 或 JSON 字符串）与候选值。"""
        if existing is None:
            # 存量文档没有 ACL：默认 inherit 空名单视为未变，避免全量重灌。
            return candidate.get("mode", "inherit") != "inherit" or any(
                candidate.get(k) for k in ("allowUsers", "denyUsers", "allowGroups", "denyGroups")
            )
        if isinstance(existing, str):
            try:
                existing = json.loads(existing)
            except (ValueError, TypeError):
                return True
        if not isinstance(existing, dict):
            return True
        normalized_existing = cls._normalize_acl(existing)
        return normalized_existing != candidate

    def _normalize_sync_faq(self, record: dict[str, Any]) -> dict[str, Any]:
        return {
            "kb_id": int(record.get("kbId", 1)),
            "item_id": record.get("itemId"),
            # 团队归属：入参 teamId 缺失时留 None，由 _resolve_team_id 按 kbId 回查知识库归属
            "team_id": self._parse_int(record.get("teamId")),
            "question": record.get("question") or record.get("title") or "Untitled FAQ",
            "answer": record.get("answer") or record.get("contentText") or record.get("rawText") or "",
            "source_type": record.get("sourceType", "manual"),
            "source_ref": record.get("sourceRef") or record.get("externalId") or record.get("question") or "unknown-ref",
            "source_url": record.get("sourceUrl"),
            "visibility_scope": record.get("visibilityScope", "team"),
            "version_no": record.get("externalVersion") or record.get("versionNo"),
            "status": record.get("status", "active"),
        }

    @staticmethod
    def _resolve_content_hash(record: dict[str, Any]) -> str | None:
        """内容指纹只用于判断内容是否变化，不影响文档身份。"""
        import hashlib

        supplied = record.get("contentHash")
        if isinstance(supplied, str) and supplied.strip():
            return supplied.strip()
        text = record.get("rawText") or record.get("contentText") or ""
        if isinstance(text, str) and text:
            return hashlib.md5(text.encode("utf-8")).hexdigest()
        return None

    def _build_source_key(self, source_type: str, source_ref: str) -> str:
        return f"{source_type}::{source_ref}"

    async def _fetch_pending_tasks_memory(self, limit: int) -> list[dict[str, Any]]:
        ready_tasks: list[dict[str, Any]] = []
        remaining_tasks: list[dict[str, Any]] = []
        now = datetime.now()
        for task in self._pending_tasks:
            next_retry_time = task.get("next_retry_time")
            parsed_retry = self._parse_datetime(next_retry_time)
            if parsed_retry and parsed_retry > now:
                remaining_tasks.append(task)
                continue
            ready_tasks.append(task)
        tasks = ready_tasks[:limit]
        self._pending_tasks[:] = remaining_tasks + ready_tasks[limit:]
        return tasks

    async def _fetch_stale_processing_tasks_memory(self, timeout_seconds: int) -> list[dict[str, Any]]:
        now = datetime.now()
        stale_tasks: list[dict[str, Any]] = []
        for task in self._processing_tasks.values():
            heartbeat_time = self._parse_datetime(task.get("heartbeat_at"))
            if heartbeat_time is None:
                continue
            if heartbeat_time <= now - timedelta(seconds=timeout_seconds):
                stale_tasks.append(dict(task))
        logger.info(
            "【MySQL】拉取超时处理中任务（降级模式）| timeout=%ds | count=%d",
            timeout_seconds, len(stale_tasks),
        )
        return stale_tasks

    async def count_active_chunks(self, item_id: str) -> int:
        """统计指定 item 的 active 分块数，供一致性巡检使用。"""
        await self.initialize()
        if self._memory_mode:
            return 0
        assert self._pool is not None
        async with self._pool.acquire() as conn:
            async with conn.cursor() as cur:
                await cur.execute(
                    "SELECT COUNT(*) FROM kb_item_chunk WHERE item_id = %s AND status = 'active'",
                    (int(item_id),),
                )
                row = await cur.fetchone()
        return row[0] if row else 0

    async def list_active_chunk_ids(self, item_id: str) -> list[str] | None:
        """列出指定 item 的 active 分块 chunk_id 集合，供集合级一致性巡检。

        内存降级模式无法给出真实数据，返回 None 表示「不可列举」，
        由调用方回退为计数对比。
        """
        await self.initialize()
        if self._memory_mode:
            return None
        assert self._pool is not None
        async with self._pool.acquire() as conn:
            async with conn.cursor() as cur:
                await cur.execute(
                    "SELECT chunk_id FROM kb_item_chunk "
                    "WHERE item_id = %s AND status = 'active' AND chunk_id IS NOT NULL",
                    (int(item_id),),
                )
                rows = await cur.fetchall()
        return [row[0] for row in (rows or []) if row and row[0]]
