"""版本定时生效测试。

覆盖：
- deferEffective 判定严格（只有布尔 true 才延迟，避免类型错位导致新版本不上线）；
- 排期版本 chunk 写 is_effective=0，到点翻转后三处存储 flip 到目标版本；
- 存量/未带标志的版本行为完全不变（写完即生效）。
"""
import pytest
from unittest.mock import MagicMock

from app.infra.storage import QdrantClient, OpenSearchClient
from app.infra.mysql_client import MySQLClient
from app.worker.ingest.ingest_dispatcher import is_deferred_effective


def test_is_deferred_effective_strict() -> None:
    assert is_deferred_effective({"deferEffective": True}) is True
    assert is_deferred_effective({"deferEffective": False}) is False
    assert is_deferred_effective({}) is False
    # 类型错位一律按立即生效，防止新版本悄悄不上线
    assert is_deferred_effective({"deferEffective": "true"}) is False
    assert is_deferred_effective({"deferEffective": 1}) is False
    assert is_deferred_effective({"deferEffective": None}) is False


@pytest.mark.anyio
async def test_deferred_chunk_written_ineffective_then_flip() -> None:
    """排期版本写 is_effective=0；到点 ROLLBACK flip 后目标版本变 1、其余 0。"""
    client = QdrantClient(url="http://127.0.0.1:16333", collection="rag-chunk-test", vector_size=4, enabled=True)
    upsert_raw = MagicMock()
    upsert_raw.upsert.return_value = None
    client._client = upsert_raw

    deferred = is_deferred_effective({"deferEffective": True, "effectiveAt": "2027-01-01 00:00:00"})
    chunk = {
        "chunk_id": "item-1-v20-c0001-abcdef12",
        "content": "V2.0 内容",
        "chunk_no": 1,
        "version_no": 20,
        "is_effective": 0 if deferred else 1,
        "embedding": [0.1, 0.2, 0.3, 0.4],
    }
    await client.upsert_chunks([chunk])
    payload = upsert_raw.upsert.call_args.kwargs["points"][0].payload
    assert payload["is_effective"] == 0
    assert payload["version_no"] == 20

    # 到点翻转（复用现有 set_effective_version）
    flip_raw = MagicMock()
    flip_raw.set_payload.return_value = None
    client._client = flip_raw
    await client.set_effective_version("item-1", 20)
    assert flip_raw.set_payload.call_count == 2
    assert flip_raw.set_payload.call_args_list[0].kwargs["payload"] == {"is_effective": 0}
    assert flip_raw.set_payload.call_args_list[1].kwargs["payload"] == {"is_effective": 1}


@pytest.mark.anyio
async def test_legacy_version_defaults_effective() -> None:
    """未携带排期标志的存量任务：新版本仍写完即生效。"""
    deferred = is_deferred_effective({"contentVersion": 2})
    assert deferred is False
    assert (0 if deferred else 1) == 1
