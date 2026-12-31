"""断点续跑（embed checkpoint resume）测试。

设计依据：RAG异步任务与状态机设计文档 §9.5 特点3（失败时可记录已成功范围）、§20.2-2（断点续跑）。
"""
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock

import pytest

from app.worker.ingest.ingest_dispatcher import IngestDispatcher


def _make_dispatcher(embedding_model: str = "m"):
    """按 test_graph_delete_compensation.py 的方式构造 mock dispatcher。"""
    dispatcher = IngestDispatcher.__new__(IngestDispatcher)
    dispatcher._graph_rag_enabled = False
    dispatcher._qdrant_client = MagicMock()
    dispatcher._qdrant_client.ensure_dimension = AsyncMock()
    dispatcher._qdrant_client.delete_by_item_id = AsyncMock()
    dispatcher._opensearch_client = MagicMock()
    dispatcher._opensearch_client.delete_by_item_id = AsyncMock()
    dispatcher._embedding_client = MagicMock()
    dispatcher._embedding_client.embed = AsyncMock(return_value=[[0.1, 0.2]])

    runtime_config = MagicMock()
    runtime_config.embedding_model = embedding_model
    runtime_config.effective_config_version = "v1"
    runtime_config.raw_extra = {}
    runtime_config.model_dump.return_value = {}
    dispatcher._resolve_runtime_config = MagicMock(return_value=runtime_config)
    dispatcher._protected_dual_write = AsyncMock(return_value=SimpleNamespace(
        qdrant_chunk_ids=["c"], opensearch_chunk_ids=["c"],
        qdrant_degraded=False, opensearch_degraded=False,
    ))
    return dispatcher


def _make_mysql(chunks):
    mysql_client = MagicMock()
    mysql_client.get_chunks = AsyncMock(return_value=chunks)
    mysql_client.get_item_metadata = AsyncMock(return_value={"title": "doc", "knowledge_type": "document"})
    mysql_client.save_chunks = AsyncMock(return_value=len(chunks))
    mysql_client.update_task_progress = AsyncMock(return_value=True)
    return mysql_client


def _chunk_rows(n: int):
    return [
        {"chunk_no": i, "chunk_type": "text", "section_title": f"s{i}",
         "chunk_text": f"text-{i}", "version_no": 1}
        for i in range(1, n + 1)
    ]


@pytest.mark.anyio
async def test_首次执行无checkpoint时应全量嵌入并写入完整checkpoint():
    dispatcher = _make_dispatcher()
    mysql_client = _make_mysql(_chunk_rows(3))

    result = await dispatcher._reembed_from_chunks(
        {"task_code": "t1", "task_type": "reembed",
         "payload": {"itemId": "1", "kbId": "kb-1", "targetVersion": "v9"}},
        mysql_client,
    )

    assert result["chunks"] == 3
    # 3 个 chunk 全部送入 embedding
    texts = dispatcher._embedding_client.embed.await_args.args[0]
    assert len(texts) == 3
    # 完整执行后清除 checkpoint（最后一次调用 progress 为空 dict）
    progress_calls = mysql_client.update_task_progress.await_args_list
    assert progress_calls[-1].args[1] == {}
    # 每批成功后都写入了带 doneChunkNos 的 checkpoint
    assert any(c.args[1].get("doneChunkNos") == [1, 2, 3] for c in progress_calls)
    # 无 checkpoint 时执行旧副本清理
    dispatcher._qdrant_client.delete_by_item_id.assert_awaited_once_with("1")


@pytest.mark.anyio
async def test_断点续跑应跳过已完成chunk且不清理旧副本():
    dispatcher = _make_dispatcher()
    rows = _chunk_rows(4)
    mysql_client = _make_mysql(rows)
    payload = {
        "itemId": "1",
        "kbId": "kb-1",
        "targetVersion": "v9",
        # 上次失败留下的断点：chunk 1、2 已完成
        "embedCheckpoint": {"targetVersion": "v9", "embeddingModel": "m", "doneChunkNos": [1, 2]},
    }

    result = await dispatcher._reembed_from_chunks(
        {"task_code": "t2", "task_type": "reembed", "payload": payload}, mysql_client,
    )

    assert result["chunks"] == 4
    # 仅嵌入剩余 chunk 3、4；embedding 输入按设计拼上 section_title（见 _embedding_text）
    texts = dispatcher._embedding_client.embed.await_args.args[0]
    assert texts == ["s3\ntext-3", "s4\ntext-4"]
    # 续跑模式跳过旧副本清理
    dispatcher._qdrant_client.delete_by_item_id.assert_not_awaited()
    dispatcher._opensearch_client.delete_by_item_id.assert_not_awaited()


@pytest.mark.anyio
async def test_模型或版本变化时checkpoint应失效全量重跑():
    dispatcher = _make_dispatcher(embedding_model="model-new")
    mysql_client = _make_mysql(_chunk_rows(2))
    payload = {
        "itemId": "1",
        "kbId": "kb-1",
        "targetVersion": "v10",
        # 断点记录的是旧模型 + 旧版本 → 不可续跑
        "embedCheckpoint": {"targetVersion": "v9", "embeddingModel": "m", "doneChunkNos": [1]},
    }

    await dispatcher._reembed_from_chunks(
        {"task_code": "t3", "task_type": "reembed", "payload": payload}, mysql_client,
    )

    # checkpoint 失效 → 全量重嵌入 + 执行清理
    texts = dispatcher._embedding_client.embed.await_args.args[0]
    assert len(texts) == 2
    dispatcher._qdrant_client.delete_by_item_id.assert_awaited_once_with("1")


@pytest.mark.anyio
async def test_双写按批次执行并逐批持久化进度():
    dispatcher = _make_dispatcher()
    dispatcher._resolve_embed_batch_size = AsyncMock(return_value=2)  # 批大小 2（动态配置读取为异步）
    mysql_client = _make_mysql(_chunk_rows(4))

    await dispatcher._reembed_from_chunks(
        {"task_code": "t4", "task_type": "reembed",
         "payload": {"itemId": "1", "kbId": "kb-1", "targetVersion": "v9"}},
        mysql_client,
    )

    # 4 chunk / 批 2 → 双写 2 次
    assert dispatcher._protected_dual_write.await_count == 2
    # 每批后持久化 + 完成后清除 = 3 次调用
    progress_calls = mysql_client.update_task_progress.await_args_list
    assert len(progress_calls) == 3
    assert progress_calls[0].args[1]["doneChunkNos"] == [1, 2]
    assert progress_calls[1].args[1]["doneChunkNos"] == [1, 2, 3, 4]
    assert progress_calls[2].args[1] == {}


@pytest.mark.anyio
async def test_批次失败时应保留checkpoint供重试():
    dispatcher = _make_dispatcher()
    dispatcher._resolve_embed_batch_size = AsyncMock(return_value=2)
    mysql_client = _make_mysql(_chunk_rows(4))
    # 第 2 批双写失败（模拟中途崩溃）
    dispatcher._protected_dual_write = AsyncMock(side_effect=[
        SimpleNamespace(qdrant_chunk_ids=["c"], opensearch_chunk_ids=["c"],
                        qdrant_degraded=False, opensearch_degraded=False),
        RuntimeError("qdrant down"),
    ])

    with pytest.raises(RuntimeError, match="qdrant down"):
        await dispatcher._reembed_from_chunks(
            {"task_code": "t5", "task_type": "reembed",
             "payload": {"itemId": "1", "kbId": "kb-1", "targetVersion": "v9"}},
            mysql_client,
        )

    # 第 1 批的 checkpoint 已持久化，重试时 chunk 1、2 可跳过
    progress_calls = mysql_client.update_task_progress.await_args_list
    assert progress_calls[-1].args[1]["doneChunkNos"] == [1, 2]
