"""稳定 chunk_id 生成规则测试。

核心断言：chunk_id 只由 item + 序号 + 标题/正文决定，
与任务码/时间戳无关 —— 这是重建幂等、评测可比的基础。
"""
from app.worker.ingest.ingest_dispatcher import build_stable_chunk_id


def test_同内容不同任务码产生相同_id():
    first = build_stable_chunk_id("item-1", 21, "语义召回", "向量库用 Qdrant")
    second = build_stable_chunk_id("item-1", 21, "语义召回", "向量库用 Qdrant")
    assert first == second


def test_id_不含任务码或时间戳片段():
    chunk_id = build_stable_chunk_id("item-1", 21, "标题", "正文")
    assert "reindex" not in chunk_id
    assert "chunk" not in chunk_id
    assert chunk_id.startswith("item-1-c0021-")


def test_内容变化导致_id_变化():
    old = build_stable_chunk_id("item-1", 21, "标题", "正文A")
    new = build_stable_chunk_id("item-1", 21, "标题", "正文B")
    assert old != new


def test_标题变化导致_id_变化():
    old = build_stable_chunk_id("item-1", 21, "标题A", "正文")
    new = build_stable_chunk_id("item-1", 21, "标题B", "正文")
    assert old != new


def test_不同序号产生不同_id():
    a = build_stable_chunk_id("item-1", 21, "标题", "正文")
    b = build_stable_chunk_id("item-1", 22, "标题", "正文")
    assert a != b


def test_不同文档产生不同_id():
    a = build_stable_chunk_id("item-1", 21, "标题", "正文")
    b = build_stable_chunk_id("item-2", 21, "标题", "正文")
    assert a != b


def test_标题截断到500与mysql列对齐():
    """主入库与 reembed 从 MySQL 读回的 section_title 都被截到 500，hash 必须一致。"""
    long_title = "标" * 800
    truncated = long_title[:500]
    full = build_stable_chunk_id("item-1", 1, long_title, "正文")
    from_db = build_stable_chunk_id("item-1", 1, truncated, "正文")
    assert full == from_db


def test_v1默认格式保持存量兼容():
    """不传 version 或 version=1 都必须是历史格式，零改动存量 chunk_id。"""
    default = build_stable_chunk_id("item-1", 21, "标题", "正文")
    explicit_v1 = build_stable_chunk_id("item-1", 21, "标题", "正文", version=1)
    assert default == explicit_v1
    assert default.startswith("item-1-c0021-")
    assert "-v1-" not in default


def test_v2带版本段且同内容跨版本id不同():
    """同序号同内容，v1 与 v2 必须产生不同 chunk_id，避免历史版本向量被覆盖。"""
    v1 = build_stable_chunk_id("item-1", 21, "标题", "正文", version=1)
    v2 = build_stable_chunk_id("item-1", 21, "标题", "正文", version=2)
    assert v1 != v2
    assert "-v2-" in v2
    assert v2.startswith("item-1-v2-c0021-")


def test_版本号递增产生不同id():
    v2 = build_stable_chunk_id("item-1", 21, "标题", "正文", version=2)
    v3 = build_stable_chunk_id("item-1", 21, "标题", "正文", version=3)
    assert v2 != v3
    assert "-v3-" in v3


def test_同版本重建幂等():
    """同一版本、同一内容多次生成必须一致（幂等覆盖）。"""
    a = build_stable_chunk_id("item-1", 21, "标题", "正文", version=3)
    b = build_stable_chunk_id("item-1", 21, "标题", "正文", version=3)
    assert a == b
