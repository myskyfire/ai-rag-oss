import asyncio
import logging
import re
from datetime import datetime

from app.core.config import load_settings
from app.core.runtime_config import resolve_task_concurrency
from app.infra.mysql_client import MySQLClient
from app.infra.redis_client import RedisClient, RedisLockError
from app.worker.ingest.ingest_dispatcher import IngestDispatcher
from app.worker.sync.sync_orchestrator import SyncOrchestrator
from app.worker.summary.summary_orchestrator import SummaryOrchestrator
from app.worker.ingest.question_orchestrator import QuestionOrchestrator
from app.infra.java_gateway import JavaGateway
from app.worker.consumer.task_models import TaskRecord, TaskStatus, TaskType
from app.worker.consumer.retry_policy import RetryPolicy
from app.worker.consumer.task_state_machine import TaskStateMachine

"""
异步任务消费与协调模块。

设计依据：
- RAG异步任务与状态机设计文档.md — 任务状态机、生命周期
- RAG无MQ版任务执行与补偿时序图（修正版）.md — 轮询消费与补偿
- RAG内部接口协议（Java↔Python）.md — Java 回调 Python 的触发/恢复/通知接口
"""

logger = logging.getLogger(__name__)

# 页面可配任务并发项（rag:dynamic-config）统一定义在 app.core.runtime_config，
# 与 Java 侧 DynamicConfigCatalogService 常量保持一致。

# 强引用集合：防止 fire-and-forget 的跟进任务（reindex 派生的子任务）被 GC 回收。
_followup_tasks: set[asyncio.Task] = set()


def _fmt_time(value) -> str:
    """安全格式化时间，兼容 datetime 对象和字符串。"""
    if value is None:
        return "-"
    if isinstance(value, datetime):
        return value.isoformat()
    return str(value)


# 失败原因上报前脱敏：密钥、Bearer token、含 key/token/password 的 URL 查询参数。
_SECRET_PATTERNS = [
    re.compile(r"(?i)(Bearer\s+)[A-Za-z0-9._\-]+"),
    re.compile(r"(?i)(sk-[A-Za-z0-9._\-]{6,})"),
    re.compile(r"(?i)([?&](?:api[_-]?key|token|access[_-]?key|secret|password)=)[^&\s]+"),
    re.compile(r"(?i)([\"']?(?:api[_-]?key|token|password)[\"']?\s*[:=]\s*[\"']?)[^\s,&\"']+"),
]


def _safe_error_detail(exc: Exception, fallback: str = "任务执行失败") -> str:
    """把真实异常摘要脱敏后用于任务失败原因展示。

    保留有意义的错误信息（如超时、连接拒绝、解析失败等），
    仅屏蔽密钥/token 等敏感片段，避免历史上「请查看任务日志」这种无信息量的兜底。
    """
    raw = str(exc).strip()
    if not raw:
        return fallback
    cleaned = raw
    for pattern in _SECRET_PATTERNS:
        cleaned = pattern.sub(lambda m: m.group(1) + "***", cleaned)
    cleaned = re.sub(r"\s+", " ", cleaned).strip()
    return cleaned[:300] if cleaned else fallback


class TaskConsumer:
    def __init__(self) -> None:
        self._settings = load_settings()
        self._dispatcher = IngestDispatcher()
        self._state_machine = TaskStateMachine()
        self._java_gateway = JavaGateway()
        self._mysql_client = MySQLClient(
            host=self._settings.mysql.host,
            port=self._settings.mysql.port,
            database=self._settings.mysql.database,
            username=self._settings.mysql.username,
            password=self._settings.mysql.password,
            connect_timeout_seconds=self._settings.mysql.connect_timeout_seconds,
            enabled=self._settings.mysql.enabled,
        )
        self._redis_client = RedisClient(
            url=self._settings.redis.url,
            lock_prefix=self._settings.redis.lock_prefix,
            enabled=self._settings.redis.enabled,
        )
        self._sync_orchestrator = SyncOrchestrator(mysql_client=self._mysql_client)
        self._summary_orchestrator = SummaryOrchestrator(mysql_client=self._mysql_client)
        self._question_orchestrator = QuestionOrchestrator(mysql_client=self._mysql_client)
        self._retry_policy = RetryPolicy(
            base_delay_seconds=self._settings.retry.base_delay_seconds,
            max_delay_seconds=self._settings.retry.max_delay_seconds,
            backoff_multiplier=self._settings.retry.backoff_multiplier,
        )
        # 任务级并发度：可配，默认 2-4 起步；每个任务仍由 Redis 锁互斥，不会重复消费
        self._max_concurrent_tasks = self._settings.retry.max_concurrent_tasks
        self._lock_ttl_seconds = self._settings.redis.lock_ttl_seconds
        self._stale_task_timeout_seconds = self._settings.redis.task_stale_timeout_seconds
        self._heartbeat_interval_seconds = min(
            self._settings.redis.task_heartbeat_interval_seconds,
            max(1, self._stale_task_timeout_seconds // 3),
        )

    async def _resolve_pool_concurrency(self) -> tuple[int, int]:
        """读取当前任务池并发度：(总并发, 轻量池并发)。

        动态配置优先（页面可改、无需重启），回退 .env 的 max_concurrent_tasks：
        - task.max-concurrent：总并发（1~16）；
        - task.light-max-concurrent：轻量池并发（0~16），0 表示自动取总并发一半（至少 1）。
        Redis 未启用/异常/非法/越界值一律回退默认值，不影响任务消费。
        """
        return await resolve_task_concurrency(self._max_concurrent_tasks, self._redis_client)

    async def _resolve_max_concurrent(self) -> int:
        """读取当前任务总并发度（动态配置优先，回退 .env 的 TASK_MAX_CONCURRENT）。"""
        total, _ = await self._resolve_pool_concurrency()
        return total

    @staticmethod
    def _task_pool(task: TaskRecord) -> str:
        """按任务类型分池：重任务(ingest)与轻任务(enrich/sync)隔离，避免互相挤占。

        - ingest：解析/分块/向量/重建/删除索引/回滚/预览，CPU 与向量库密集
        - enrich：摘要 / chunk 问题生成，LLM 密集但单任务轻
        - sync：数据源同步 / 索引重建编排，可能是长任务
        未识别类型归入 ingest（保守）。
        """
        if task.task_type in {TaskType.SUMMARY, TaskType.CHUNK_QUESTION}:
            return "enrich"
        if task.task_type in {TaskType.SYNC, TaskType.REINDEX}:
            return "sync"
        return "ingest"

    async def poll_once(self) -> list[dict]:
        """拉取待处理任务并发消费。

        并发来自「一次 poll 内多个任务并行消费」，不是单任务内部开协程——
        与 WeKnora 的多 worker 消费队列同构。并发度由动态配置 task.max-concurrent
        控制（回退 TASK_MAX_CONCURRENT，默认 2），每次轮询读取、页面改完即时生效。

        三层隔离：
        - 每个任务由 Redis 锁互斥，重复领取在 consume 内部被拒绝；
        - 按任务类型分 ingest / enrich / sync 三池，各自 semaphore，重任务不挤占轻任务；
        - 三处必须串行的语义（双写 Qdrant→OS、版本切换、chunk 序号生成）位于
          ingest_dispatcher 单任务内部，不受此处任务级并发影响。
        """
        fetched_tasks = await self._mysql_client.fetch_pending_tasks(limit=10)
        if not fetched_tasks:
            logger.info("【任务轮询】无待处理任务")
            return []

        max_concurrent, light_limit = await self._resolve_pool_concurrency()
        # 三池共享同一个总并发度上限，但每池独立 semaphore；enrich/sync 池上限由
        # task.light-max-concurrent 单独控制（0=自动取总并发度的一半，至少 1），
        # 保证 ingest 永远是主力、轻量池不会独吞配额。
        semaphores = {
            "ingest": asyncio.Semaphore(max_concurrent),
            "enrich": asyncio.Semaphore(light_limit),
            "sync": asyncio.Semaphore(light_limit),
        }

        async def consume_one(payload: dict) -> dict:
            task = TaskRecord.from_dict(payload)
            async with semaphores[self._task_pool(task)]:
                return await self.consume(task)

        gathered = await asyncio.gather(
            *(consume_one(p) for p in fetched_tasks),
            return_exceptions=True,
        )
        results: list[dict] = []
        for i, item in enumerate(gathered):
            if isinstance(item, BaseException):
                logger.error(
                    "【任务轮询】并发消费异常 | task_code=%s | 错误=%s",
                    fetched_tasks[i].get("task_code"), item,
                )
                results.append({"error": str(item)})
            else:
                results.append(item)
        return results

    async def recover_stale_tasks(self, timeout_seconds: int | None = None) -> list[dict]:
        stale_timeout = timeout_seconds if timeout_seconds is not None else self._stale_task_timeout_seconds
        stale_payloads = await self._mysql_client.fetch_stale_processing_tasks(timeout_seconds=stale_timeout)
        recovered: list[dict] = []
        for payload in stale_payloads:
            task = TaskRecord.from_dict(payload)
            if task.task_status != TaskStatus.PROCESSING:
                continue
            try:
                has_lease = await self._redis_client.has_valid_lock(task.task_code)
            except RedisLockError:
                logger.exception(
                    "【任务回收】Redis 锁状态不可用，拒绝回收任务 | task_code=%s",
                    task.task_code,
                )
                continue
            if has_lease:
                logger.info(
                    "【任务回收】Redis 租约仍有效，跳过回收 | task_code=%s",
                    task.task_code,
                )
                continue
            logger.warning(
                "【任务回收】心跳超时且无有效租约，标记失败 | task_code=%s | 超时阈值=%ds",
                task.task_code, stale_timeout,
            )
            recovery_worker_id = task.worker_id or ""
            self._state_machine.fail(
                task,
                error_code="task_timeout",
                error_message="task heartbeat timed out",
            )
            if self._retry_policy.should_retry(task):
                self._state_machine.retry(task)
                self._retry_policy.schedule_next_retry(task)
                if not await self._mysql_client.reschedule_task(
                    task.to_dict(), recovery_worker_id
                ):
                    logger.warning("【任务回收】任务所有权已变更，放弃重试 | task_code=%s", task.task_code)
                    continue
                recovered.append({"taskCode": task.task_code, "taskStatus": task.task_status.value})
                logger.info(
                    "【任务回收】已经安排重试 | task_code=%s | 重试次数=%d",
                    task.task_code, task.retry_count,
                )
            elif not await self._mysql_client.finish_task(task.to_dict(), recovery_worker_id):
                logger.warning("【任务回收】最终失败状态写入时任务所有权已变更 | task_code=%s", task.task_code)
            else:
                recovered.append({"taskCode": task.task_code, "taskStatus": task.task_status.value})
        return recovered

    async def consume(self, task: TaskRecord, worker_id: str = "worker-local", trace_id: str | None = None) -> dict:
        logger.info(
            "【任务消费】开始 | trace_id=%s | task_code=%s | task_type=%s | item_id=%s",
            trace_id, task.task_code, task.task_type.value, task.item_id or "-",
        )
        # 阶段时间线上报：把 ingest 管线各阶段事件转发给 Java kb_task_stage。
        # 记录最近的 running 阶段，异常时把它标记为 failed 并写入受控错误码。
        active_stage: dict[str, str] = {"stage": ""}

        async def stage_reporter(stage: str, status: str, progress: int, metrics: dict | None = None) -> None:
            if status == "running":
                active_stage["stage"] = stage
            await self._java_gateway.report_stage(
                task.task_code, stage, status, progress, metrics, trace_id=trace_id,
            )

        lock_key = task.task_code
        lock_token: str | None = None
        renew_task: asyncio.Task[None] | None = None
        heartbeat_task: asyncio.Task[None] | None = None
        ownership_lost = asyncio.Event()
        claimed = False
        success_callback_attempted = False
        success_persisted = False

        async def mark_ownership_lost() -> None:
            ownership_lost.set()

        async def maintain_heartbeat() -> None:
            while True:
                await asyncio.sleep(self._heartbeat_interval_seconds)
                try:
                    if not await self._mysql_client.heartbeat_task(task.task_code, worker_id):
                        logger.error("【任务消费】数据库任务所有权已丢失 | task_code=%s", task.task_code)
                        ownership_lost.set()
                        return
                except Exception:
                    logger.exception("【任务消费】数据库心跳刷新失败 | task_code=%s", task.task_code)
                    ownership_lost.set()
                    return

        try:
            try:
                lock_token = await self._redis_client.acquire_lock(
                    lock_key, ttl_seconds=self._lock_ttl_seconds
                )
            except RedisLockError:
                logger.exception("【任务消费】Redis 锁不可用，拒绝执行任务 | task_code=%s", task.task_code)
                return {"taskCode": task.task_code, "taskStatus": "skipped", "reason": "redis_lock_unavailable"}
            if lock_token is None:
                logger.warning("【任务消费】跳过（已被其他Worker持有锁）| task_code=%s", task.task_code)
                return {"taskCode": task.task_code, "taskStatus": "skipped", "reason": "lock_not_acquired"}

            processing_task = await self._mysql_client.mark_task_processing(task.to_dict(), worker_id)
            if processing_task is None:
                logger.info("【任务消费】数据库任务已被其他 Worker 认领 | task_code=%s", task.task_code)
                return {"taskCode": task.task_code, "taskStatus": "skipped", "reason": "task_not_pending"}
            self._state_machine.claim(task, worker_id)
            claimed = True

            renew_task = asyncio.create_task(
                self._redis_client.maintain_lock(
                    lock_key, lock_token, self._lock_ttl_seconds, mark_ownership_lost
                )
            )
            heartbeat_task = asyncio.create_task(maintain_heartbeat())
            logger.info(
                "【任务消费】已抢占，开始执行 | trace_id=%s | task_code=%s | worker=%s",
                trace_id, task.task_code, worker_id,
            )

            if task.task_type == TaskType.SYNC:
                await self._report_sync_progress(task, "starting", 0, trace_id)

            result = await self._route_task(task, trace_id=trace_id, stage_reporter=stage_reporter)
            if ownership_lost.is_set():
                raise RedisLockError("distributed task ownership lost during execution")

            success_callback_attempted = True
            cb_result = await self._java_gateway.report_task_result(
                task.task_code, TaskStatus.SUCCESS.value, result, trace_id=trace_id
            )
            if not cb_result.get("callbackDelivered"):
                raise RuntimeError(
                    cb_result.get("callbackError") or "Java task callback was not delivered"
                )

            if ownership_lost.is_set():
                raise RedisLockError("distributed task ownership lost before success persistence")

            self._state_machine.succeed(task)
            if not await self._mysql_client.finish_task(task.to_dict(), worker_id):
                raise RedisLockError("database task ownership lost before success persistence")
            success_persisted = True
            logger.info("【任务消费】执行成功 | trace_id=%s | task_code=%s", trace_id, task.task_code)
            return result
        except Exception as exc:
            if not claimed:
                raise
            if success_persisted:
                logger.exception(
                    "【任务消费】任务已进入成功终态，跳过失败/重试处理 | trace_id=%s | task_code=%s",
                    trace_id, task.task_code,
                )
                raise
            err_msg = str(exc)[:200]
            logger.error(
                "【任务消费】执行失败 | trace_id=%s | task_code=%s | 错误=%s",
                trace_id, task.task_code, err_msg,
            )
            if success_callback_attempted:
                logger.warning(
                    "【任务消费】成功回调结果未知，保留processing并等待补偿，跳过失败回调 | "
                    "trace_id=%s | task_code=%s",
                    trace_id, task.task_code,
                )
                raise
            if ownership_lost.is_set():
                logger.error("【任务消费】执行权丢失，禁止写入终态、重试或失败回调 | task_code=%s", task.task_code)
                raise
            error_code = "SOURCE_CONTENT_MISSING" if "SOURCE_CONTENT_MISSING" in err_msg else "task_failed"
            # 上报真实（已脱敏）的异常摘要，替代无信息量的兜底文案，供任务中心展示失败原因
            safe_error_summary = _safe_error_detail(exc)
            self._state_machine.fail(task, error_code=error_code, error_message=safe_error_summary)
            if self._retry_policy.should_retry(task):
                self._state_machine.retry(task)
                self._retry_policy.schedule_next_retry(task, now=datetime.now())
                if not await self._mysql_client.reschedule_task(task.to_dict(), worker_id):
                    logger.warning("【任务消费】重试前任务所有权已丢失 | task_code=%s", task.task_code)
                else:
                    logger.info(
                        "【任务消费】已安排重试 | trace_id=%s | task_code=%s | 重试次数=%d/%d | 下次重试=%s",
                        trace_id, task.task_code, task.retry_count, task.max_retry_count,
                        _fmt_time(task.next_retry_time),
                    )
            else:
                logger.error(
                    "【任务消费】重试次数耗尽，最终失败 | trace_id=%s | task_code=%s | 重试次数=%d",
                    trace_id, task.task_code, task.retry_count,
                )
                if not await self._mysql_client.finish_task(task.to_dict(), worker_id):
                    logger.warning("【任务消费】最终失败前任务所有权已丢失 | task_code=%s", task.task_code)
            # 阶段时间线：把当前卡住的阶段标记为失败，供前端失败卡片定位原因
            if active_stage["stage"]:
                await self._java_gateway.report_stage(
                    task.task_code, active_stage["stage"], "failed", 0,
                    {"errorCode": error_code}, error_code, safe_error_summary, trace_id=trace_id,
                )
            await self._java_gateway.report_task_result(
                task.task_code,
                task.task_status.value,
                {
                    "schemaVersion": "v1",
                    "phase": "failed",
                    "errorCode": error_code,
                    "errorSummary": safe_error_summary,
                },
                trace_id=trace_id,
            )
            raise
        finally:
            for supervisor in (heartbeat_task, renew_task):
                if supervisor is not None:
                    supervisor.cancel()
            for supervisor in (heartbeat_task, renew_task):
                if supervisor is not None:
                    try:
                        await supervisor
                    except asyncio.CancelledError:
                        pass
            if lock_token is not None:
                try:
                    await self._redis_client.release_lock(lock_key, lock_token)
                except RedisLockError:
                    logger.exception("【任务消费】Redis 锁释放失败 | task_code=%s", task.task_code)

    async def _report_sync_progress(self, task: TaskRecord, phase: str, progress_percent: int,
                                    trace_id: str | None, total_items: int = 0) -> None:
        callback_result = await self._java_gateway.report_task_result(
            task.task_code,
            TaskStatus.PROCESSING.value,
            {
                "schemaVersion": "v1",
                "phase": phase,
                "progressPercent": max(0, min(progress_percent, 100)),
                "totalItems": max(total_items, 0),
            },
            trace_id=trace_id,
        )
        if not callback_result.get("callbackDelivered"):
            raise RuntimeError(callback_result.get("callbackError") or "Java sync progress callback was not delivered")

    async def _route_task(self, task: TaskRecord, trace_id: str | None = None, stage_reporter=None) -> dict:
        if task.task_type in {
            TaskType.PARSE,
            TaskType.CHUNK,
            TaskType.REEMBED,
            TaskType.INDEX,
        }:
            logger.info(
                "【任务路由】→ 文档处理管线 | trace_id=%s | task_code=%s | task_type=%s",
                trace_id, task.task_code, task.task_type.value,
            )
            return await self._dispatcher.handle_task(
                {
                    "task_code": task.task_code,
                    "task_type": task.task_type.value,
                    "item_id": task.item_id,
                    "file_id": task.file_id,
                    "kb_id": task.payload.get("kbId"),
                    "payload": task.payload,
                },
                mysql_client=self._mysql_client,
                trace_id=trace_id,
                stage_reporter=stage_reporter,
            )
        if task.task_type == TaskType.DELETE_INDEX:
            logger.info(
                "【任务路由】→ 删除索引 | task_code=%s | item_id=%s",
                task.task_code, task.item_id or "-",
            )
            return await self._dispatcher.handle_delete_index(
                {
                    "task_code": task.task_code,
                    "task_type": task.task_type.value,
                    "item_id": task.item_id,
                    "file_id": task.file_id,
                    "payload": task.payload,
                },
                mysql_client=self._mysql_client,
            )
        if task.task_type == TaskType.CLEANUP:
            logger.info(
                "【任务路由】→ 副本清理 | task_code=%s | item_id=%s",
                task.task_code, task.item_id or "-",
            )
            return await self._dispatcher.handle_delete_index(
                {
                    "task_code": task.task_code,
                    "task_type": task.task_type.value,
                    "item_id": task.item_id,
                    "file_id": task.file_id,
                    "payload": task.payload,
                },
                mysql_client=self._mysql_client,
            )
        if task.task_type == TaskType.REINDEX:
            logger.info(
                "【任务路由】→ 索引重建 | task_code=%s | item_id=%s",
                task.task_code, task.item_id or "-",
            )
            result = await self._sync_orchestrator.run_reindex(
                {
                    "task_code": task.task_code,
                    "task_type": task.task_type.value,
                    "item_id": task.item_id,
                    "payload": task.payload,
                }
            )
            # run_reindex 只把派生子任务写成 pending，本服务没有后台轮询器；
            # 若不在此时立即触发，子任务只能等 Java 60s 扫描补偿，历史上还会因
            # Java 先把状态改成 processing 而死锁。这里直接 fire-and-forget 触发，
            # 由 consume 的 Redis 锁 + 条件认领保证幂等，避免重复执行。
            for followup in result.get("followupTasks", []):
                followup_task = TaskRecord.from_dict(followup)
                bg = asyncio.create_task(
                    self.consume(followup_task, worker_id="worker-reindex-followup", trace_id=trace_id)
                )
                _followup_tasks.add(bg)
                bg.add_done_callback(_followup_tasks.discard)
                logger.info(
                    "【任务路由】索引重建派生子任务已触发 | task_code=%s | followup=%s",
                    task.task_code, followup_task.task_code,
                )
            return result
        if task.task_type == TaskType.SYNC:
            # aclOnly=true 的同步任务是「仅 ACL 周期重拉」：只刷新文档级 ACL 快照，
            # 不拉取正文、不派生入库/重建跟进任务；fail-closed 语义见 run_acl_refresh。
            if bool(task.payload.get("aclOnly")):
                logger.info(
                    "【任务路由】→ ACL 周期重拉 | task_code=%s | item_id=%s",
                    task.task_code, task.item_id or "-",
                )
                return await self._sync_orchestrator.run_acl_refresh(
                    {
                        "task_code": task.task_code,
                        "task_type": task.task_type.value,
                        "item_id": task.item_id,
                        "payload": task.payload,
                    }
                )
            logger.info(
                "【任务路由】→ 数据同步 | task_code=%s | item_id=%s",
                task.task_code, task.item_id or "-",
            )
            return await self._sync_orchestrator.run_sync(
                {
                    "task_code": task.task_code,
                    "task_type": task.task_type.value,
                    "item_id": task.item_id,
                    "payload": task.payload,
                },
                progress_reporter=lambda phase, progress_percent, total_items: self._report_sync_progress(
                    task, phase, progress_percent, trace_id, total_items),
            )
        if task.task_type == TaskType.ROLLBACK:
            logger.info(
                "【任务路由】→ 版本回滚 | task_code=%s | item_id=%s",
                task.task_code, task.item_id or "-",
            )
            return await self._dispatcher.handle_rollback(
                {
                    "task_code": task.task_code,
                    "task_type": task.task_type.value,
                    "item_id": task.item_id,
                    "payload": task.payload,
                },
                mysql_client=self._mysql_client,
            )
        if task.task_type == TaskType.SUMMARY:
            logger.info(
                "【任务路由】→ 文档摘要 | task_code=%s | item_id=%s",
                task.task_code, task.item_id or "-",
            )
            return await self._summary_orchestrator.run(
                {
                    "task_code": task.task_code,
                    "task_type": task.task_type.value,
                    "item_id": task.item_id,
                    "payload": task.payload,
                }
            )
        if task.task_type == TaskType.CHUNK_QUESTION:
            logger.info(
                "【任务路由】→ chunk 问题生成 | task_code=%s | item_id=%s",
                task.task_code, task.item_id or "-",
            )
            return await self._question_orchestrator.run(
                {
                    "task_code": task.task_code,
                    "task_type": task.task_type.value,
                    "item_id": task.item_id,
                    "payload": task.payload,
                }
            )
        logger.warning("【任务路由】不支持的任务类型 | task_code=%s | task_type=%s", task.task_code, task.task_type.value)
        raise ValueError(f"unsupported task type: {task.task_type}")
