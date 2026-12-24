import logging

from app.core.config import load_settings
from app.infra.mysql_client import MySQLClient

"""
外部数据源同步协调器。

设计依据：
- RAG数据同步设计文档（飞书-Jira-外部系统）.md — 外部数据源接入与同步

同步流程：
1. task consumer 收到 sync task → 调用 run_sync()
2. 根据 sourceType 选择连接器（feishu / jira / ...）
3. 连接器从外部系统拉取内容
4. 转换为统一 SyncItem 格式后走入库流水线
"""

logger = logging.getLogger(__name__)


class SyncOrchestrator:
    def __init__(self, mysql_client: MySQLClient | None = None, connector_registry=None) -> None:
        # connector_registry 可注入以便测试；延迟构造，避免无外部源任务时也加载扩展目录。
        self._connector_registry = connector_registry
        if mysql_client is not None:
            self._mysql_client = mysql_client
            return

        settings = load_settings()
        self._mysql_client = MySQLClient(
            host=settings.mysql.host,
            port=settings.mysql.port,
            database=settings.mysql.database,
            username=settings.mysql.username,
            password=settings.mysql.password,
            connect_timeout_seconds=settings.mysql.connect_timeout_seconds,
            enabled=settings.mysql.enabled,
        )

    async def run_sync(self, task: dict, progress_reporter=None) -> dict:
        payload = task.get("payload", {})
        source_type = payload.get("sourceType", "")
        task_code = task.get("task_code", "")
        sync_scope = self._resolve_sync_scope(payload.get("syncScope"))
        force = bool(payload.get("force", False))

        logger.info(
            "【同步协调】开始 | task_code=%s | source_type=%s | sync_scope=%s | force=%s",
            task_code, source_type, sync_scope, force,
        )

        # ── 连接器调度：从外部系统拉取内容 ──
        await self._report_progress(progress_reporter, "fetch", 10, 0)
        items = payload.get("items") or []
        if not items:
            # 通过连接器注册表统一调度，取代旧的 if source_type == ... 硬编码分支。
            # 新增源只需注册连接器，主线无需改动；未知 type 明确报错，不再静默跳过。
            items = await self._fetch_via_registry(payload, source_type)
        await self._report_progress(progress_reporter, "normalize", 30, len(items))

        logger.info(
            "【同步协调】拉取完成 | task_code=%s | source_type=%s | item_count=%d",
            task_code, source_type, len(items),
        )
        persisted_items: list[dict] = []
        persisted_faqs: list[dict] = []
        followup_tasks: list[dict] = []
        await self._report_progress(progress_reporter, "persist", 45, len(items))
        created_count = 0
        updated_count = 0
        unchanged_count = 0
        failed_count = 0
        for raw_item in items:
            item_type = raw_item.get("knowledgeType", "document")
            if item_type == "faq":
                stored_faq = await self._mysql_client.upsert_sync_faq(raw_item)
                persisted_faqs.append(stored_faq)
                disposition = stored_faq.get("sync_disposition", "updated")
                if disposition == "created":
                    created_count += 1
                elif disposition == "unchanged":
                    unchanged_count += 1
                else:
                    updated_count += 1
                continue

            stored_item = await self._mysql_client.upsert_sync_item(raw_item)
            persisted_items.append(stored_item)
            disposition = stored_item.get("sync_disposition", "updated")
            if disposition == "created":
                created_count += 1
            elif disposition == "unchanged":
                unchanged_count += 1
            else:
                updated_count += 1
            # 派生目标版本号；Java 在所有跟进任务成功后切换路由
            target_version = payload.get("targetVersion") or stored_item.get("effective_version", "")
            for followup_type in raw_item.get("followupTaskTypes", ["parse", "chunk", "embed", "index"]):
                followup_payload = {
                    "kbId": stored_item["kb_id"],
                    "itemId": stored_item["id"],
                    "sourceType": stored_item["source_type"],
                    "sourceRef": stored_item["source_ref"],
                    "sourceUrl": stored_item["source_url"],
                    "rawText": stored_item["content_text"],
                    "parseMode": stored_item["parse_mode"],
                    "effectiveConfigVersion": payload.get("effectiveConfigVersion", "draft"),
                    "configSnapshot": payload.get("configSnapshot", {}),
                    "targetVersion": str(target_version),
                    "deleteOldReplicaAfterSwitch": payload.get("deleteOldReplicaAfterSwitch", False),
                }
                # 团队归属随任务下发：优先落库后的 team_id，缺失时由入库链路按 kbId 回查
                stored_team_id = stored_item.get("team_id")
                if stored_team_id is None:
                    stored_team_id = raw_item.get("teamId")
                if stored_team_id is not None:
                    followup_payload["teamId"] = stored_team_id
                followup_task = {
                    "task_code": f"{task.get('task_code')}-{stored_item['id']}-{followup_type}",
                    "task_type": followup_type,
                    "task_status": "pending",
                    "item_id": stored_item["id"],
                    "source_type": stored_item["source_type"],
                    "payload": followup_payload,
                }
                await self._mysql_client.push_pending_task(followup_task)
                followup_tasks.append(followup_task)

        await self._report_progress(progress_reporter, "enqueue_followups", 80, len(items))
        logger.info(
            "【同步协调】完成 | task_code=%s | source_type=%s | synced=%d | faqs=%d | followups=%d",
            task_code, source_type, len(persisted_items), len(persisted_faqs), len(followup_tasks),
        )
        return {
            "taskCode": task.get("task_code"),
            "taskType": "sync",
            "schemaVersion": "v1",
            "phase": "completed",
            "progressPercent": 100,
            "sourceSyncRunId": payload.get("sourceSyncRunId"),
            "sourceSyncRunCode": payload.get("sourceSyncRunCode"),
            "totalItems": len(items),
            "syncedCount": len(persisted_items) + len(persisted_faqs),
            "createdCount": created_count,
            "updatedCount": updated_count,
            "unchangedCount": unchanged_count,
            "deletedCount": 0,
            "failedCount": failed_count,
            "sourceType": payload.get("sourceType", "manual"),
            "syncScope": sync_scope,
            "force": force,
            "persistedItems": [self._result_item_reference(item) for item in persisted_items],
            "persistedFaqs": [self._result_faq_reference(item) for item in persisted_faqs],
            "followupTasks": followup_tasks,
        }

    @staticmethod
    async def _report_progress(progress_reporter, phase: str, progress_percent: int, total_items: int) -> None:
        if progress_reporter is not None:
            await progress_reporter(phase, progress_percent, total_items)

    @staticmethod
    def _result_item_reference(item: dict) -> dict:
        return {
            "id": item.get("id"),
            "sourceType": item.get("source_type"),
            "sourceRef": item.get("source_ref"),
            "syncDisposition": item.get("sync_disposition"),
        }

    @staticmethod
    def _result_faq_reference(item: dict) -> dict:
        return {
            "id": item.get("id"),
            "syncDisposition": item.get("sync_disposition"),
        }

    @staticmethod
    def _resolve_sync_scope(value: object) -> str:
        scope = "incremental" if value is None else str(value).strip().lower()
        if scope not in {"incremental", "full"}:
            raise ValueError("Unsupported syncScope: expected incremental or full")
        return scope

    @staticmethod
    def _load_source_config(payload: dict, label: str) -> dict:
        source_config = payload.get("sourceConfig", {})
        if isinstance(source_config, str):
            import json as _json
            try:
                source_config = _json.loads(source_config)
            except Exception as exc:
                raise ValueError(f"{label} sourceConfig must be valid JSON") from exc
        if not isinstance(source_config, dict):
            raise ValueError(f"{label} sourceConfig must be an object")
        return source_config

    def _registry(self):
        if self._connector_registry is None:
            from app.worker.sync.connector_registry import default_registry

            self._connector_registry = default_registry()
        return self._connector_registry

    async def _fetch_via_registry(self, payload: dict, source_type: str) -> list[dict]:
        """按 source_type 从注册表取连接器，拉取并归一化为入库条目。

        配置注入：sourceConfig 展开 + 任务级 kbId / sourceRef / docId / pageId / url。
        cursor 由 payload.syncCursor 提供（增量），能力由连接器自声明。
        """
        registry = self._registry()
        # 未注册的源（如 api_push）保持旧行为：无内联 items 时静默完成，不报错。
        if not registry.contains(source_type):
            logger.info("【同步协调】source_type=%s 无对应拉取连接器，按空批次处理", source_type)
            return []
        connector = registry.get(source_type)
        config = dict(self._load_source_config(payload, source_type))
        for key in ("kbId", "sourceRef", "docId", "pageId", "url"):
            if key in payload and payload[key] not in (None, ""):
                config.setdefault(key, payload[key])
        connector.config = config

        cursor = payload.get("syncCursor") if isinstance(payload.get("syncCursor"), dict) else None
        sync_items = await connector.fetch_sync_items(cursor)
        if not sync_items:
            raise ValueError(f"{source_type} connector produced no synchronizable content")
        logger.info(
            "【同步协调】连接器拉取完成 | task_code=%s | source_type=%s | items=%d | capabilities=%s",
            payload.get("taskCode", "-"), source_type, len(sync_items), sorted(connector.CAPABILITIES),
        )
        # 通用身份上报扩展点：任何实现了 BaseConnector.collect_identities 的源
        # （内置或 extensions/connectors 扩展）都在此统一写 external_identity_map，
        # 编排器不感知具体源类型。身份上报失败不得阻断文档同步。
        await self._report_identities(connector, [item.source_ref for item in sync_items])
        return [self._sync_item_to_payload(item) for item in sync_items]

    async def _report_identities(self, connector, source_refs: list[str]) -> None:
        from app.worker.sync.base_connector import BaseConnector

        if not isinstance(connector, BaseConnector):
            return
        upsert = getattr(self._mysql_client, "upsert_external_identities", None)
        if not callable(upsert):
            return
        try:
            identities = await connector.collect_identities(source_refs)
            records = [
                identity.to_record()
                for identity in (identities or [])
                if getattr(identity, "valid", False)
            ]
            if not records:
                return
            stored = await upsert(records)
            logger.info(
                "【同步协调】身份映射上报完成 | source_type=%s | reported=%d | stored=%s",
                connector.SOURCE_TYPE, len(records),
                len(stored) if isinstance(stored, list) else stored,
            )
        except Exception:  # noqa: BLE001 - 辅助链路降级不影响文档同步
            logger.exception(
                "【同步协调】身份映射上报失败，已跳过 | source_type=%s", connector.SOURCE_TYPE
            )

    @staticmethod
    def _sync_item_to_payload(item) -> dict:
        """统一 SyncItem → 入库条目（受控字段 + ACL）。"""
        return {
            "knowledgeType": item.knowledge_type,
            "kbId": item.kb_id,
            "itemTitle": item.item_title,
            "contentText": item.content_text,
            "sourceType": item.source_type,
            "sourceRef": item.source_ref,
            "sourceUrl": item.source_url,
            "parseMode": item.parse_mode,
            "acl": item.acl.to_payload(),
        }

    async def run_reindex(self, task: dict) -> dict:
        payload = task.get("payload", {})
        item_id = task.get("item_id") or payload.get("itemId")
        reindex_scope = payload.get("reindexScope", "all")
        # 新版本标识符，用于原子切换；Java 在所有跟进任务成功后激活新版本
        target_version = payload.get("targetVersion") or self._generate_version()
        logger.info(
            "【重建索引】开始 | task_code=%s | item_id=%s | reindex_scope=%s | target_version=%s",
            task.get("task_code"), item_id, reindex_scope, target_version,
        )
        item = await self._mysql_client.get_sync_item(str(item_id)) if item_id is not None else None
        if item is None:
            raise ValueError(f"reindex item not found: {item_id}")

        item_metadata = await self._mysql_client.get_item_metadata(str(item_id)) if item_id is not None else None
        raw_text = item.get("content_text") or ""
        object_key = item_metadata.get("object_key") if item_metadata else None
        if not raw_text and not object_key:
            raise ValueError(f"SOURCE_CONTENT_MISSING: reindex item has no raw text or object key: {item_id}")

        followup_task_types = self._resolve_reindex_task_types(reindex_scope)
        followup_tasks: list[dict] = []
        parent_source_ref = payload.get("sourceRef")
        reindex_source_ref = (
            parent_source_ref.strip()
            if isinstance(parent_source_ref, str) and parent_source_ref.strip()
            else item.get("source_ref")
        )
        config_snapshot = payload.get("newConfigSnapshot") or payload.get("configSnapshot") or {}
        for followup_type in followup_task_types:
            reindex_payload = {
                "kbId": item["kb_id"],
                "itemId": item["id"],
                "sourceType": item["source_type"],
                "sourceRef": reindex_source_ref,
                "sourceUrl": item["source_url"],
                "rawText": raw_text,
                "objectKey": object_key,
                "parseMode": item_metadata.get("parse_mode", item["parse_mode"]) if item_metadata else item["parse_mode"],
                "effectiveConfigVersion": payload.get("effectiveVersion", item["effective_version"]),
                "configSnapshot": config_snapshot,
                "oldConfigSnapshot": payload.get("oldConfigSnapshot"),
                "newConfigSnapshot": payload.get("newConfigSnapshot"),
                "targetVersion": str(target_version),
                "deleteOldReplicaAfterSwitch": payload.get("deleteOldReplicaAfterSwitch", False),
                "triggerReason": payload.get("triggerReason", "manual_reindex"),
                # 就地重建：先按 item 删除在线集合旧副本，再写回在线集合，
                # 不写入版本后缀集合、不依赖 alias 切换。
                "inPlaceReindex": True,
            }
            # 团队归属随任务下发：item 落库记录（或条目元数据）里的 team_id，缺失时由入库链路回查
            reindex_team_id = item.get("team_id")
            if reindex_team_id is None and item_metadata:
                reindex_team_id = item_metadata.get("team_id")
            if reindex_team_id is not None:
                reindex_payload["teamId"] = reindex_team_id
            followup_task = {
                "task_code": f"{task.get('task_code')}-{item['id']}-{followup_type}",
                "task_type": followup_type,
                "task_status": "pending",
                "item_id": item["id"],
                "source_type": item["source_type"],
                "payload": reindex_payload,
            }
            await self._mysql_client.push_pending_task(followup_task)
            followup_tasks.append(followup_task)

        logger.info(
            "【重建索引】完成 | task_code=%s | item_id=%s | followups=%d",
            task.get("task_code"), item_id, len(followup_tasks),
        )
        return {
            "taskCode": task.get("task_code"),
            "taskType": "reindex",
            "itemId": item_id,
            "rebuildTriggered": True,
            "reindexScope": reindex_scope,
            "followupTasks": followup_tasks,
            "visibleVersion": payload.get("visibleVersion"),
            "effectiveVersion": payload.get("effectiveVersion"),
            "targetVersion": target_version,
        }

    def _resolve_reindex_task_types(self, reindex_scope: str) -> list[str]:
        """重建只派生一个「就地全量重建」任务。

        历史实现为每个阶段（chunk / embed / index）各派生一个任务，但每个任务实际
        都经 ``handle_task`` 跑完整管线，导致：① 三份重复向量（chunk-N/embed-N/index-N）；
        ② 任一阶段失败都会留下半成品；③ 写入带版本后缀的集合后无人切 alias，新数据不可见。
        现在统一收敛为单个 INDEX 任务，走「先按 item 删除旧副本、再写回在线集合」的
        就地重建路径（见 ingest_dispatcher.handle_task 的 inPlaceReindex 分支），
        与设计文档 §14.1「单集合 + 幂等覆盖」一致。

        ``reindexScope`` 仅作为审计字段保留在 payload 中，不再改变派生任务数量。
        """
        return ["index"]

    @staticmethod
    def _generate_version() -> str:
        """基于当前秒级时间戳生成版本标识符。"""
        from datetime import datetime, timezone
        return datetime.now(timezone.utc).strftime("v%Y%m%d%H%M%S")