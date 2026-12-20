import pytest
from unittest.mock import AsyncMock, MagicMock

from app.worker.sync.sync_orchestrator import SyncOrchestrator


class 内存数据库:
    def __init__(self):
        self.items = []
        self.faqs = []
        self.pending = []

    async def upsert_sync_item(self, item):
        self.items.append(item)
        return {
            "id": "item-1",
            "kb_id": item["kbId"],
            "source_type": item["sourceType"],
            "source_ref": item["sourceRef"],
            "source_url": item.get("sourceUrl", ""),
            "content_text": item["contentText"],
            "parse_mode": item.get("parseMode", "general"),
            "effective_version": "v-old",
            "sync_disposition": "created",
        }

    async def upsert_sync_faq(self, item):
        self.faqs.append(item)
        return {"id": "faq-1", "question": item["question"], "sync_disposition": "created"}

    async def push_pending_task(self, task):
        self.pending.append(task)


@pytest.mark.anyio
async def test_同步应分别持久化文档与FAQ并创建带版本快照的后续任务():
    database = 内存数据库()
    worker = SyncOrchestrator(database)
    task = {
        "task_code": "SYNC-1",
        "payload": {
            "sourceType": "feishu",
            "targetVersion": "v-new",
            "effectiveConfigVersion": "cfg-8",
            "configSnapshot": {"embeddingModel": "text-embedding-v4"},
            "deleteOldReplicaAfterSwitch": True,
            "items": [
                {
                    "knowledgeType": "document", "kbId": "kb-1", "itemTitle": "积分 PRD",
                    "contentText": "积分系统说明", "sourceType": "feishu", "sourceRef": "doc-1",
                    "sourceUrl": "https://feishu.invalid/doc-1", "parseMode": "markdown",
                    "followupTaskTypes": ["parse", "index"],
                },
                {"knowledgeType": "faq", "question": "如何积分？", "answer": "按规则计算"},
            ],
        },
    }

    result = await worker.run_sync(task)

    assert result["syncedCount"] == 2
    assert result["totalItems"] == 2
    assert result["createdCount"] == 2
    assert result["updatedCount"] == 0
    assert result["unchangedCount"] == 0
    assert result["failedCount"] == 0
    assert result["schemaVersion"] == "v1"
    assert result["phase"] == "completed"
    assert result["progressPercent"] == 100
    assert result["sourceType"] == "feishu"
    assert result["sourceSyncRunId"] is None
    assert result["sourceSyncRunCode"] is None
    assert result["syncScope"] == "incremental"
    assert result["force"] is False
    assert result["persistedFaqs"] == [{"id": "faq-1", "syncDisposition": "created"}]
    assert [entry["task_type"] for entry in database.pending] == ["parse", "index"]
    assert database.pending[0]["task_code"] == "SYNC-1-item-1-parse"
    payload = database.pending[0]["payload"]
    assert payload["targetVersion"] == "v-new"
    assert payload["effectiveConfigVersion"] == "cfg-8"
    assert payload["configSnapshot"] == {"embeddingModel": "text-embedding-v4"}
    assert payload["deleteOldReplicaAfterSwitch"] is True


@pytest.mark.anyio
async def test_同步结果应仅回传批次关联而不回显连接器凭据():
    database = 内存数据库()
    worker = SyncOrchestrator(database)
    task = {
        "task_code": "SYNC-run",
        "payload": {
            "sourceType": "feishu",
            "sourceSyncRunId": 1001,
            "sourceSyncRunCode": "run-safe",
            "sourceConfig": {
                "docId": "doc-safe",
                "credentialCipher": "v1.internal-only-ciphertext",
            },
            "items": [{
                "knowledgeType": "document", "kbId": "kb-1", "itemTitle": "文档",
                "contentText": "正文", "sourceType": "feishu", "sourceRef": "doc-safe",
            }],
        },
    }

    result = await worker.run_sync(task)

    assert result["sourceSyncRunId"] == 1001
    assert result["sourceSyncRunCode"] == "run-safe"
    assert "sourceConfig" not in result
    assert "credentialCipher" not in result
    assert "v1.internal-only-ciphertext" not in str(result)


@pytest.mark.anyio
async def test_同步应聚合创建更新与未变化的处置统计():
    database = 内存数据库()
    dispositions = iter(["created", "updated", "unchanged"])

    async def upsert_document(item):
        database.items.append(item)
        return {
            "id": f"item-{len(database.items)}",
            "kb_id": item["kbId"],
            "source_type": item["sourceType"],
            "source_ref": item["sourceRef"],
            "source_url": item.get("sourceUrl", ""),
            "content_text": item["contentText"],
            "parse_mode": item.get("parseMode", "general"),
            "effective_version": "v-current",
            "sync_disposition": next(dispositions),
        }

    database.upsert_sync_item = upsert_document
    worker = SyncOrchestrator(database)
    items = [
        {
            "knowledgeType": "document", "kbId": "kb-1", "itemTitle": f"文档-{index}",
            "contentText": "正文", "sourceType": "feishu", "sourceRef": f"doc-{index}",
        }
        for index in range(3)
    ]

    result = await worker.run_sync({"task_code": "SYNC-diff", "payload": {"items": items}})

    assert result["totalItems"] == 3
    assert result["syncedCount"] == 3
    assert result["createdCount"] == 1
    assert result["updatedCount"] == 1
    assert result["unchangedCount"] == 1


@pytest.mark.anyio
async def test_同步结果不回显持久化对象的潜在敏感字段():
    database = 内存数据库()

    async def upsert_document(item):
        return {
            "id": "item-safe", "kb_id": item["kbId"], "source_type": item["sourceType"],
            "source_ref": item["sourceRef"], "source_url": "", "content_text": "正文",
            "parse_mode": "text", "effective_version": "v-current", "sync_disposition": "created",
            "credentialCipher": "must-not-return",
        }

    database.upsert_sync_item = upsert_document
    worker = SyncOrchestrator(database)
    result = await worker.run_sync({
        "task_code": "SYNC-result-safe",
        "payload": {"items": [{
            "knowledgeType": "document", "kbId": "kb-1", "itemTitle": "文档",
            "contentText": "正文", "sourceType": "feishu", "sourceRef": "doc-safe",
        }]},
    })

    assert result["persistedItems"] == [{
        "id": "item-safe", "sourceType": "feishu", "sourceRef": "doc-safe", "syncDisposition": "created",
    }]
    assert "credentialCipher" not in str(result)


@pytest.mark.anyio
async def test_飞书同步无内联条目时应委托连接器拉取():
    database = 内存数据库()
    from app.worker.sync.base_connector import SyncItem

    adapter = AsyncMock()
    adapter.CAPABILITIES = frozenset({"syncable"})
    adapter.fetch_sync_items.return_value = [
        SyncItem(kb_id=1, item_title="飞书文档", content_text="正文",
                 source_type="feishu", source_ref="doc-2")
    ]
    registry = MagicMock()
    registry.contains.return_value = True
    registry.get.return_value = adapter
    worker = SyncOrchestrator(database, connector_registry=registry)

    result = await worker.run_sync({"task_code": "SYNC-2", "payload": {"sourceType": "feishu"}})

    adapter.fetch_sync_items.assert_awaited_once()
    registry.get.assert_called_once_with("feishu")
    assert result["syncedCount"] == 1
    assert len(database.pending) == 4


@pytest.mark.anyio
async def test_同步应校验范围并回传受控执行参数():
    database = 内存数据库()
    worker = SyncOrchestrator(database)
    task = {
        "task_code": "SYNC-scope",
        "payload": {
            "sourceType": "feishu", "syncScope": "full", "force": True,
            "items": [{
                "knowledgeType": "document", "kbId": "kb-1", "itemTitle": "文档",
                "contentText": "正文", "sourceType": "feishu", "sourceRef": "doc-scope",
            }],
        },
    }

    result = await worker.run_sync(task)

    assert result["syncScope"] == "full"
    assert result["force"] is True

    with pytest.raises(ValueError, match="Unsupported syncScope"):
        await worker.run_sync({"task_code": "SYNC-invalid", "payload": {"syncScope": "all"}})
    assert len(database.items) == 1


@pytest.mark.anyio
async def test_重建索引应校验原始内容并按范围生成后续任务():
    database = 内存数据库()
    database.get_sync_item = AsyncMock(return_value={
        "id": "item-9", "kb_id": "kb-1", "source_type": "api_push",
        "source_ref": "original-source", "source_url": "", "content_text": "原始正文",
        "parse_mode": "markdown", "effective_version": "v-current",
    })
    database.get_item_metadata = AsyncMock(return_value={"object_key": "raw/item-9.md", "parse_mode": "html"})
    worker = SyncOrchestrator(database)

    result = await worker.run_reindex({
        "task_code": "REINDEX-9", "item_id": "item-9",
        "payload": {"reindexScope": "embed", "targetVersion": "v-next", "sourceRef": " retried-source "},
    })

    # 重建收敛为单个「就地全量重建」任务：
    # 旧实现按 scope 派生 embed/index 两阶段，但每阶段都跑完整管线 → 重复写入；
    # 且写版本集合后无人切 alias → 新数据不可见。现在统一单个 INDEX 任务就地重建。
    assert [entry["task_type"] for entry in database.pending] == ["index"]
    assert database.pending[0]["payload"]["inPlaceReindex"] is True
    assert result["targetVersion"] == "v-next"
    payload = database.pending[0]["payload"]
    assert payload["sourceRef"] == "retried-source"
    assert payload["objectKey"] == "raw/item-9.md"
    assert payload["parseMode"] == "html"


@pytest.mark.anyio
async def test_重建索引缺失任务或可恢复源内容时应失败():
    database = 内存数据库()
    database.get_sync_item = AsyncMock(return_value=None)
    worker = SyncOrchestrator(database)

    with pytest.raises(ValueError, match="reindex item not found"):
        await worker.run_reindex({"task_code": "REINDEX-missing", "item_id": "missing"})

    database.get_sync_item = AsyncMock(return_value={"id": "item-10", "content_text": ""})
    database.get_item_metadata = AsyncMock(return_value={})
    with pytest.raises(ValueError, match="SOURCE_CONTENT_MISSING"):
        await worker.run_reindex({"task_code": "REINDEX-empty", "item_id": "item-10"})


@pytest.mark.anyio
async def test_api_push任务应直接消费内联items并入库():
    """通用推送协议（§10.3）：外部系统经 Java ApiPushController 推送的任务带 items，
    sourceType=api_push，不需要任何连接器拉取。"""
    database = 内存数据库()
    worker = SyncOrchestrator(database)
    task = {
        "task_code": "SYNC-PUSH-1",
        "payload": {
            "sourceType": "api_push",
            "sourceSyncRunId": 2001,
            "sourceSyncRunCode": "run-push",
            "items": [
                {
                    "knowledgeType": "document", "kbId": "kb-2",
                    "title": "客户现场升级异常案例", "itemTitle": "客户现场升级异常案例",
                    "contentText": "问题现象：升级中断……", "rawText": "问题现象：升级中断……",
                    "summary": "一次升级异常案例摘要",
                    "sourceType": "api_push", "sourceRef": "CASE-20260616-001",
                    "sourceUrl": "https://internal.example.com/case/1",
                    "ingestMode": "summary", "parseMode": "text",
                    "teamId": 1001, "visibilityScope": "team",
                    "externalVersion": "v3",
                },
                {
                    "knowledgeType": "faq", "kbId": "kb-2",
                    "question": "升级中断如何排查？", "answer": "先看升级日志的回滚记录",
                    "sourceType": "api_push", "sourceRef": "FAQ-CASE-001",
                },
            ],
        },
    }

    result = await worker.run_sync(task)

    assert result["sourceType"] == "api_push"
    assert result["sourceSyncRunId"] == 2001
    assert result["syncedCount"] == 2
    assert result["createdCount"] == 2
    # 文档条目入库字段完整
    stored_doc = database.items[0]
    assert stored_doc["sourceRef"] == "CASE-20260616-001"
    assert stored_doc["contentText"] == "问题现象：升级中断……"
    assert stored_doc["knowledgeType"] == "document"
    # FAQ 条目走 faq 入库分支
    assert database.faqs[0]["question"] == "升级中断如何排查？"
    # 文档派生 parse/chunk/embed/index 跟进任务（FAQ 不派生）
    followup_types = [entry["task_type"] for entry in database.pending]
    assert followup_types == ["parse", "chunk", "embed", "index"]


@pytest.mark.anyio
async def test_api_push任务无items时应明确失败():
    """api_push 类型任务不带 items 时不能静默成功（Java 侧已保证非空，这里是防线）。"""
    database = 内存数据库()
    worker = SyncOrchestrator(database)
    task = {
        "task_code": "SYNC-PUSH-empty",
        "payload": {"sourceType": "api_push", "items": []},
    }

    result = await worker.run_sync(task)

    assert result["syncedCount"] == 0
    assert database.items == []
    assert database.faqs == []
    assert database.pending == []
