import asyncio

import pytest
from datetime import UTC, datetime, timedelta

from app.infra.java_gateway import JavaGateway
from app.worker.consumer.task_consumer import TaskConsumer
from app.worker.consumer.retry_policy import RetryPolicy
from app.worker.consumer.task_models import TaskRecord, TaskStatus, TaskType
from app.worker.consumer.task_state_machine import InvalidTaskTransitionError, TaskStateMachine


@pytest.fixture(autouse=True)
def stub_java_callback(monkeypatch):
    async def report_task_result(*_args, **_kwargs):
        return {"callbackDelivered": True}

    async def report_stage(*_args, **_kwargs):
        return True

    monkeypatch.setattr(JavaGateway, "report_task_result", report_task_result)
    # 阶段上报是 best-effort 的 HTTP 调用；不打桩会按 3 次重试真实连接 Java 网关，
    # 慢环境下累计耗时可超过 20s 心跳间隔，触发消费端「执行权丢失」保护，
    # 使心跳缺口用例变成与机器速度相关的偶发失败。
    monkeypatch.setattr(JavaGateway, "report_stage", report_stage)


@pytest.fixture(autouse=True)
def stub_embedding_for_placeholder_tasks(monkeypatch):
    """状态机用例聚焦任务生命周期，构造的最小 payload 不含模型配置；用零向量桩替代真实 Embedding 调用。"""
    async def fake_embed(self, texts, knowledge_base_config=None, trace_id=None):
        dim = int((knowledge_base_config or {}).get("embedding_dimension") or 8)
        return [[0.0] * dim for _ in texts]

    monkeypatch.setattr("app.infra.model_clients.EmbeddingClient.embed", fake_embed)


def test_task_state_machine_happy_path() -> None:
    machine = TaskStateMachine()
    task = TaskRecord(task_code="task-1", task_type=TaskType.PARSE)

    machine.claim(task, worker_id="worker-a")
    machine.succeed(task)

    assert task.task_status == TaskStatus.SUCCESS
    assert task.worker_id == "worker-a"


def test_task_state_machine_retry_path() -> None:
    machine = TaskStateMachine()
    task = TaskRecord(task_code="task-2", task_type=TaskType.CHUNK)

    machine.claim(task, worker_id="worker-a")
    machine.fail(task, error_code="parse_error", error_message="boom")
    machine.retry(task)

    assert task.task_status == TaskStatus.PENDING
    assert task.retry_count == 1
    assert task.worker_id is None


def test_task_state_machine_rejects_invalid_transition() -> None:
    machine = TaskStateMachine()
    task = TaskRecord(task_code="task-3", task_type=TaskType.INDEX)

    with pytest.raises(InvalidTaskTransitionError):
        machine.succeed(task)


@pytest.mark.anyio
async def test_task_consumer_processes_ingest_task() -> None:
    consumer = TaskConsumer()
    task = TaskRecord(
        task_code="task-4",
        task_type=TaskType.PARSE,
        payload={
            "rawText": "  device upgrade failed  ",
            "parseMode": "text",
            "effectiveConfigVersion": "kb-v1",
            "configSnapshot": {
                "chunkStrategy": "title",
                "chunkSize": 1000,
                "overlapSize": 100,
                "embeddingModel": "kb-embedding-model",
                "embeddingDimension": 8,
            },
        },
    )

    result = await consumer.consume(task, worker_id="worker-a")

    assert task.task_status == TaskStatus.SUCCESS
    assert result["taskCode"] == "task-4"
    # 测试环境 Qdrant/OpenSearch 被禁用，索引写入应降级而不是伪装成成功
    assert result["vectorCount"] == 0
    assert result["indexCount"] == 0
    assert result["degraded"] is True
    assert set(result["degradedReplicas"]) == {"qdrant", "opensearch"}
    assert result["chunks"][0]["content"] == "device upgrade failed"
    assert len(result["chunks"][0]["embedding"]) == 8
    assert result["runtimeConfig"]["embedding_model"] == "kb-embedding-model"


@pytest.mark.anyio
async def test_task_consumer_poll_once_returns_empty_when_no_tasks() -> None:
    consumer = TaskConsumer()

    results = await consumer.poll_once()

    assert results == []


@pytest.mark.anyio
async def test_demo_task_source_is_explicit() -> None:
    """演示任务只能通过显式调用 dispatch_pending() 触发，不能作为空队列的隐式回退。"""
    consumer = TaskConsumer()

    results = await consumer._dispatcher.dispatch_pending()

    assert len(results) == 1
    assert results[0]["taskCode"] == "task-demo-1"
    assert results[0]["degraded"] is True
    assert set(results[0]["degradedReplicas"]) == {"qdrant", "opensearch"}


@pytest.mark.anyio
async def test_task_consumer_uses_mysql_placeholder_queue() -> None:
    consumer = TaskConsumer()
    await consumer._mysql_client.push_pending_task(
        {
            "task_code": "task-queued-1",
            "task_type": "parse",
            "task_status": "pending",
            "payload": {
                "rawText": "queued task",
                "parseMode": "text",
                "effectiveConfigVersion": "kb-v2",
                "configSnapshot": {"embeddingDimension": 6},
            },
        }
    )

    results = await consumer.poll_once()

    assert results[0]["taskCode"] == "task-queued-1"
    assert len(results[0]["chunks"][0]["embedding"]) == 6


@pytest.mark.anyio
async def test_task_consumer_releases_lock_after_processing() -> None:
    consumer = TaskConsumer()
    task = TaskRecord(
        task_code="task-5",
        task_type=TaskType.PARSE,
        payload={"rawText": "hello", "parseMode": "text"},
    )

    result = await consumer.consume(task, worker_id="worker-a")

    assert result["taskCode"] == "task-5"
    lock_token = await consumer._redis_client.acquire_lock("kb_task:task-5", ttl_seconds=30)
    assert lock_token
    assert await consumer._redis_client.release_lock("kb_task:task-5", lock_token) is True


@pytest.mark.anyio
async def test_task_consumer_claims_direct_task_and_persists_success() -> None:
    consumer = TaskConsumer()
    task = TaskRecord(
        task_code="task-direct-claim",
        task_type=TaskType.PARSE,
        payload={"rawText": "hello", "parseMode": "text"},
    )

    await consumer.consume(task, worker_id="worker-a")

    assert task.task_status == TaskStatus.SUCCESS


@pytest.mark.anyio
async def test_task_consumer_persists_success_after_java_callback() -> None:
    consumer = TaskConsumer()
    task = TaskRecord(
        task_code="task-success-before-callback",
        task_type=TaskType.PARSE,
        payload={"rawText": "hello", "parseMode": "text"},
    )
    original_finish = consumer._mysql_client.finish_task
    original_report = consumer._java_gateway.report_task_result

    async def finish_and_assert_success(task_payload, worker_id):
        assert task_payload["task_status"] == TaskStatus.SUCCESS.value
        return await original_finish(task_payload, worker_id)

    async def assert_pending_before_callback(*args, **kwargs):
        assert task.task_code in consumer._mysql_client._processing_tasks
        return await original_report(*args, **kwargs)

    consumer._mysql_client.finish_task = finish_and_assert_success
    consumer._java_gateway.report_task_result = assert_pending_before_callback

    await consumer.consume(task, worker_id="worker-a")

    assert task.task_status == TaskStatus.SUCCESS


@pytest.mark.anyio
async def test_task_consumer_keeps_processing_when_success_persistence_is_lost() -> None:
    consumer = TaskConsumer()
    task = TaskRecord(
        task_code="task-success-persistence-loss",
        task_type=TaskType.PARSE,
        payload={"rawText": "hello", "parseMode": "text"},
    )
    callback_statuses: list[str] = []

    async def fake_report(*args, **kwargs):
        callback_statuses.append(args[1])
        return {"callbackDelivered": True}

    async def lose_finish(*args, **kwargs):
        return False

    consumer._mysql_client.finish_task = lose_finish
    consumer._java_gateway.report_task_result = fake_report

    with pytest.raises(Exception, match="database task ownership lost before success persistence"):
        await consumer.consume(task, worker_id="worker-a")

    assert task.task_status == TaskStatus.SUCCESS
    assert callback_statuses == [TaskStatus.SUCCESS.value]


@pytest.mark.anyio
async def test_task_consumer_keeps_processing_when_success_callback_is_not_delivered() -> None:
    consumer = TaskConsumer()
    task = TaskRecord(
        task_code="task-success-callback-error",
        task_type=TaskType.PARSE,
        payload={"rawText": "hello", "parseMode": "text"},
    )

    callback_statuses: list[str] = []

    async def failed_callback(*args, **kwargs):
        callback_statuses.append(args[1])
        return {"callbackDelivered": False, "callbackError": "java callback unavailable"}

    consumer._java_gateway.report_task_result = failed_callback

    with pytest.raises(RuntimeError, match="java callback unavailable"):
        await consumer.consume(task, worker_id="worker-a")

    assert task.task_status == TaskStatus.PROCESSING
    assert callback_statuses == [TaskStatus.SUCCESS.value]
    assert task.task_code in consumer._mysql_client._processing_tasks


@pytest.mark.anyio
async def test_task_consumer_does_not_send_failed_callback_when_success_result_is_unknown() -> None:
    consumer = TaskConsumer()
    task = TaskRecord(
        task_code="task-success-callback-unknown",
        task_type=TaskType.PARSE,
        payload={"rawText": "hello", "parseMode": "text"},
    )
    callback_statuses: list[str] = []

    async def raise_callback(*args, **kwargs):
        callback_statuses.append(args[1])
        raise RuntimeError("java callback unavailable")

    consumer._java_gateway.report_task_result = raise_callback

    with pytest.raises(RuntimeError, match="java callback unavailable"):
        await consumer.consume(task, worker_id="worker-a")

    assert task.task_status == TaskStatus.PROCESSING
    assert callback_statuses == [TaskStatus.SUCCESS.value]
    assert task.task_code in consumer._mysql_client._processing_tasks



@pytest.mark.anyio
async def test_task_consumer_does_not_fail_on_immediate_post_claim_heartbeat_gap() -> None:
    consumer = TaskConsumer()
    task = TaskRecord(
        task_code="task-post-claim-gap",
        task_type=TaskType.PARSE,
        payload={"rawText": "hello", "parseMode": "text"},
    )

    original_mark = consumer._mysql_client.mark_task_processing
    original_finish = consumer._mysql_client.finish_task
    original_report = consumer._java_gateway.report_task_result
    finish_calls = 0

    async def mark_and_forget(task_payload, worker_id):
        claimed = await original_mark(task_payload, worker_id)
        assert claimed is not None
        consumer._mysql_client._processing_tasks.pop(task.task_code, None)
        return claimed

    async def finish_after_rebind(task_payload, worker_id):
        nonlocal finish_calls
        finish_calls += 1
        if finish_calls == 1:
            consumer._mysql_client._processing_tasks[task.task_code] = {
                "task_code": task.task_code,
                "worker_id": worker_id,
                "task_status": "processing",
                "heartbeat_at": datetime.now(UTC).isoformat(),
            }
        return await original_finish(task_payload, worker_id)

    async def fake_report(*args, **kwargs):
        return {"callbackDelivered": True}

    consumer._mysql_client.mark_task_processing = mark_and_forget
    consumer._mysql_client.finish_task = finish_after_rebind
    consumer._java_gateway.report_task_result = fake_report

    result = await consumer.consume(task, worker_id="worker-a")

    assert result["taskCode"] == "task-post-claim-gap"
    assert task.task_status == TaskStatus.SUCCESS

@pytest.mark.anyio
async def test_task_consumer_final_failure_persists_failed_status() -> None:
    consumer = TaskConsumer()
    task = TaskRecord(
        task_code="task-final-failure",
        task_type=TaskType.PARSE,
        max_retry_count=1,
        payload={"parseMode": "unsupported"},
    )

    with pytest.raises(RuntimeError, match="SOURCE_CONTENT_MISSING"):
        await consumer.consume(task, worker_id="worker-a")

    assert task.task_status == TaskStatus.FAILED
    assert "task-final-failure" not in consumer._mysql_client._processing_tasks


@pytest.mark.anyio
async def test_task_consumer_claim_failure_releases_redis_lock() -> None:
    consumer = TaskConsumer()
    task = TaskRecord(task_code="task-claim-failure", task_type=TaskType.PARSE, payload={"rawText": "hello"})

    async def reject_claim(*_args, **_kwargs):
        raise RuntimeError("claim database unavailable")

    consumer._mysql_client.mark_task_processing = reject_claim
    with pytest.raises(RuntimeError, match="claim database unavailable"):
        await consumer.consume(task, worker_id="worker-a")

    lock_token = await consumer._redis_client.acquire_lock("task-claim-failure", ttl_seconds=30)
    assert lock_token
    assert await consumer._redis_client.release_lock("task-claim-failure", lock_token) is True


@pytest.mark.anyio
async def test_task_consumer_does_not_recover_stale_task_with_valid_redis_lease() -> None:
    consumer = TaskConsumer()
    await consumer._mysql_client.mark_task_processing(
        {
            "task_code": "task-valid-lease",
            "task_type": "parse",
            "task_status": "pending",
            "payload": {"rawText": "stale"},
        },
        worker_id="worker-a",
    )
    consumer._mysql_client._processing_tasks["task-valid-lease"]["heartbeat_at"] = (
        datetime.now(UTC) - timedelta(seconds=consumer._stale_task_timeout_seconds + 10)
    ).isoformat()
    lock_token = await consumer._redis_client.acquire_lock("task-valid-lease", ttl_seconds=30)
    assert lock_token

    assert await consumer.recover_stale_tasks() == []
    assert "task-valid-lease" in consumer._mysql_client._processing_tasks
    assert await consumer._redis_client.release_lock("task-valid-lease", lock_token) is True


@pytest.mark.anyio
async def test_disabled_redis_lock_is_shared_between_consumers() -> None:
    first = TaskConsumer()
    second = TaskConsumer()

    token = await first._redis_client.acquire_lock("shared-local-lock", ttl_seconds=30)
    assert token
    assert await second._redis_client.acquire_lock("shared-local-lock", ttl_seconds=30) is None
    assert await second._redis_client.release_lock("shared-local-lock", token) is True


@pytest.mark.anyio
async def test_task_consumer_supports_sync_task() -> None:
    consumer = TaskConsumer()
    task = TaskRecord(
        task_code="task-6",
        task_type=TaskType.SYNC,
        payload={
            "sourceType": "jira_sync",
            "effectiveConfigVersion": "kb-v3",
            "configSnapshot": {"embeddingDimension": 4},
            "items": [
                {
                    "sourceType": "jira_sync",
                    "sourceRef": "RAG-1",
                    "title": "Jira Ticket 1",
                    "rawText": "first synced content",
                },
                {
                    "knowledgeType": "faq",
                    "sourceType": "jira_sync",
                    "sourceRef": "RAG-2",
                    "question": "How to reset?",
                    "answer": "Follow SOP",
                },
            ],
        },
    )

    result = await consumer.consume(task, worker_id="worker-a")

    assert task.task_status == TaskStatus.SUCCESS
    assert result["taskType"] == "sync"
    assert result["syncedCount"] == 2
    assert len(result["persistedItems"]) == 1
    assert len(result["persistedFaqs"]) == 1
    assert len(result["followupTasks"]) == 4
    assert all(task["payload"]["sourceRef"] == "RAG-1" for task in result["followupTasks"])
    pending_tasks = await consumer._mysql_client.list_pending_tasks()
    assert len(pending_tasks) == 4
    assert pending_tasks[0]["payload"]["itemId"] == result["persistedItems"][0]["id"]


@pytest.mark.anyio
async def test_task_consumer_reports_monotonic_sync_phases_before_success_callback() -> None:
    consumer = TaskConsumer()
    task = TaskRecord(
        task_code="task-sync-progress",
        task_type=TaskType.SYNC,
        payload={
            "sourceType": "manual",
            "items": [{
                "knowledgeType": "document", "kbId": 1, "itemTitle": "进度文档",
                "contentText": "正文", "sourceType": "manual", "sourceRef": "progress-doc",
            }],
        },
    )
    callbacks: list[tuple[str, dict]] = []

    async def report_task_result(task_code, status, detail, **_kwargs):
        callbacks.append((status, detail))
        return {"callbackDelivered": True}

    consumer._java_gateway.report_task_result = report_task_result

    result = await consumer.consume(task, worker_id="worker-a")

    progress_callbacks = [detail for status, detail in callbacks if status == TaskStatus.PROCESSING.value]
    assert [detail["phase"] for detail in progress_callbacks] == [
        "starting", "fetch", "normalize", "persist", "enqueue_followups",
    ]
    assert [detail["progressPercent"] for detail in progress_callbacks] == [0, 10, 30, 45, 80]
    assert all(detail["totalItems"] >= 0 for detail in progress_callbacks)
    assert callbacks[-1][0] == TaskStatus.SUCCESS.value
    assert result["progressPercent"] == 100


@pytest.mark.anyio
async def test_task_consumer_supports_reindex_task() -> None:
    consumer = TaskConsumer()
    stored_item = await consumer._mysql_client.upsert_sync_item(
        {
            "kbId": 1,
            "teamId": 1,
            "sourceType": "manual",
            "sourceRef": "item-5001",
            "title": "Existing Item",
            "rawText": "existing content",
        }
    )
    task = TaskRecord(
        task_code="task-6-reindex",
        task_type=TaskType.REINDEX,
        item_id=stored_item["id"],
        payload={
            "effectiveVersion": "v3",
            "visibleVersion": "v2",
            "sourceRef": "item-5001",
            "reindexScope": "embed",
            "newConfigSnapshot": {"embeddingModel": "kb-embedding-v2", "embeddingDimension": 6},
            "oldConfigSnapshot": {"embeddingModel": "kb-embedding-v1", "embeddingDimension": 4},
        },
    )

    result = await consumer.consume(task, worker_id="worker-a")

    assert task.task_status == TaskStatus.SUCCESS
    assert result["taskType"] == "reindex"
    assert result["rebuildTriggered"] is True
    assert result["reindexScope"] == "embed"
    # 重建收敛为单个就地重建任务（避免三阶段各跑完整管线导致重复向量）
    assert [task["task_type"] for task in result["followupTasks"]] == ["index"]
    assert all(task["payload"]["sourceRef"] == "item-5001" for task in result["followupTasks"])
    # 派生任务带就地重建标记，且被立即触发（不再停留在 pending 等待 Java 60s 补偿）
    assert all(task["payload"]["inPlaceReindex"] is True for task in result["followupTasks"])
    await asyncio.sleep(0)  # 让 fire-and-forget 子任务拿到执行权
    pending_tasks = await consumer._mysql_client.list_pending_tasks()
    assert [task["task_type"] for task in pending_tasks] == []


@pytest.mark.anyio
async def test_task_consumer_reindex_prefers_parent_source_ref_when_item_projection_is_empty() -> None:
    consumer = TaskConsumer()
    stored_item = await consumer._mysql_client.upsert_sync_item(
        {
            "kbId": 1,
            "teamId": 1,
            "sourceType": "api_push",
            "sourceRef": "persisted-source-ref",
            "title": "Existing Item",
            "rawText": "existing content",
        }
    )
    original_get_sync_item = consumer._mysql_client.get_sync_item

    async def get_item_with_missing_source_ref(item_id: str):
        item = await original_get_sync_item(item_id)
        assert item is not None
        item["source_ref"] = None
        return item

    consumer._mysql_client.get_sync_item = get_item_with_missing_source_ref
    task = TaskRecord(
        task_code="task-6-reindex-parent-source-ref",
        task_type=TaskType.REINDEX,
        item_id=stored_item["id"],
        payload={
            "sourceRef": "points-prd:test_neo:story-3",
            "reindexScope": "embed",
        },
    )

    result = await consumer.consume(task, worker_id="worker-a")

    assert task.task_status == TaskStatus.SUCCESS
    assert all(
        followup["payload"]["sourceRef"] == "points-prd:test_neo:story-3"
        for followup in result["followupTasks"]
    )


@pytest.mark.anyio
async def test_task_consumer_recovers_stale_processing_task() -> None:
    consumer = TaskConsumer()
    await consumer._mysql_client.mark_task_processing(
        {
            "task_code": "task-7",
            "task_type": "parse",
            "task_status": "processing",
            "retry_count": 0,
            "max_retry_count": 3,
            "payload": {"rawText": "stale"},
        },
        worker_id="worker-a",
    )
    consumer._mysql_client._processing_tasks["task-7"]["heartbeat_at"] = (
        datetime.now(UTC) - timedelta(seconds=consumer._stale_task_timeout_seconds + 10)
    ).isoformat()

    recovered = await consumer.recover_stale_tasks()

    assert recovered[0]["taskCode"] == "task-7"
    pending_tasks = await consumer._mysql_client.list_pending_tasks()
    assert pending_tasks[0]["task_code"] == "task-7"
    assert pending_tasks[0]["next_retry_time"] is not None


@pytest.mark.anyio
async def test_task_consumer_reindex_recovers_api_text_from_object_key() -> None:
    consumer = TaskConsumer()
    stored_item = await consumer._mysql_client.upsert_sync_item(
        {
            "kbId": 1,
            "teamId": 1,
            "sourceType": "api_push",
            "sourceRef": "points-prd:test_neo:story-3",
            "title": "Existing API item",
            "rawText": "",
        }
    )

    async def get_item_metadata(item_id: str):
        assert item_id == stored_item["id"]
        return {"object_key": "raw/1/story-3.md", "parse_mode": "text"}

    consumer._mysql_client.get_item_metadata = get_item_metadata
    task = TaskRecord(
        task_code="task-reindex-object-key",
        task_type=TaskType.REINDEX,
        item_id=stored_item["id"],
        payload={"sourceRef": "points-prd:test_neo:story-3"},
    )

    result = await consumer.consume(task, worker_id="worker-a")

    assert task.task_status == TaskStatus.SUCCESS
    assert all(followup["payload"]["objectKey"] == "raw/1/story-3.md" for followup in result["followupTasks"])
    assert all(followup["payload"]["rawText"] == "" for followup in result["followupTasks"])
    assert all(
        followup["payload"]["sourceRef"] == "points-prd:test_neo:story-3"
        for followup in result["followupTasks"]
    )


@pytest.mark.anyio
async def test_task_consumer_reindex_rejects_missing_source_content() -> None:
    consumer = TaskConsumer()
    stored_item = await consumer._mysql_client.upsert_sync_item(
        {
            "kbId": 1,
            "teamId": 1,
            "sourceType": "api_push",
            "sourceRef": "missing-content",
            "title": "Missing content",
            "rawText": "",
        }
    )

    async def get_item_metadata(_: str):
        return None

    consumer._mysql_client.get_item_metadata = get_item_metadata
    task = TaskRecord(
        task_code="task-reindex-missing-content",
        task_type=TaskType.REINDEX,
        item_id=stored_item["id"],
    )

    with pytest.raises(ValueError, match="SOURCE_CONTENT_MISSING"):
        await consumer.consume(task, worker_id="worker-a")

    assert await consumer._mysql_client.list_pending_tasks() == []
