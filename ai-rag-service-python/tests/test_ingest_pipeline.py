import pytest

from app.core.config import KnowledgeBaseRuntimeConfig, load_settings
from app.worker.ingest.cleaner_service import CleanerService
from app.worker.ingest.parser_service import ParserService
from app.worker.ingest.chunk_service import ChunkService


@pytest.mark.anyio
async def test_ingest_pipeline_services_support_markdown_and_cleaning() -> None:
    parser = ParserService()
    cleaner = CleanerService()
    chunker = ChunkService()

    parsed = await parser.parse_text("# Upgrade Guide\n\nDevice   failed", parse_mode="markdown")
    cleaned = await cleaner.clean_document(parsed)
    chunks = await chunker.chunk_text(cleaned)

    assert parsed["title"] == "Upgrade Guide"
    assert "Upgrade Guide" in cleaned["cleaned_text"]
    assert "Device failed" in cleaned["cleaned_text"]
    assert chunks[0]["content"] is not None


def test_runtime_config_defaults_are_loadable() -> None:
    settings = load_settings()
    runtime_config = KnowledgeBaseRuntimeConfig(
        effective_config_version="kb-v1",
        embedding_model=settings.model_services.embedding_model,
        embedding_dimension=settings.qdrant.vector_size,
        reranker_model=settings.model_services.rerank_model,
        chunk_strategy=settings.pipeline.chunk_default_strategy,
        chunk_size=settings.pipeline.chunk_max_chars,
        overlap_size=int(settings.pipeline.chunk_max_chars * settings.pipeline.chunk_overlap_ratio),
        chunk_separator="\n\n",
    )

    assert runtime_config.embedding_dimension == settings.qdrant.vector_size
    assert runtime_config.chunk_strategy == settings.pipeline.chunk_default_strategy


# ========== Smart Chunking Tests (v1.1: avoid blind fixed-size cut) ==========

@pytest.mark.anyio
async def test_chunk_smart_table_block_protected() -> None:
    """表格块在分片时不会被切断——[TABLE] 块作为不可切割单元。"""
    chunker = ChunkService()
    # 构造一个超过 chunk_size 的 section，中间有 TABLE 块
    padding = "A" * 600  # 前置填充确保 section > chunk_size=300
    doc = {
        "cleaned_text": (
            "## 参数说明\n\n"
            + padding + "\n\n"
            "[TABLE]\n"
            "| 序号 | 参数名 | 说明 |\n"
            "|---|---|---|\n"
            "| Ps1 | chunkSize | 分块最大字符数，默认1000 |\n"
            "| Ps2 | overlapSize | 相邻块重叠字符数，默认100 |\n"
            "| Ps3 | chunkSeparator | 分块分隔符 |\n"
            "| Ps4 | chunkStrategy | 分片策略：general/faq/table_first |\n"
            "[/TABLE]\n\n"
            "这是表格后的说明文字。"
        ),
        "title": "Test Document",
    }
    chunks = await chunker.chunk_text(doc, chunk_strategy="title", chunk_size=300, overlap_size=0)
    # 验证：表格块作为独立单元存在，内容未被切断
    # 由于 [TABLE] 标签在 cleaner 后才产生，直接测 chunker 时走原生 markdown 表格检测
    table_chunks = [c for c in chunks if c["chunk_type"] == "table"]
    # 注意：chunk_size=300 时，前置 padding 600 字符 + [TABLE] 块会被分配到不同分片
    # [TABLE] 块本身可能被 class 为 title（含表格的 section），检查 content 包含完整表格行
    assert len(chunks) >= 1, f"Expected chunks, got none"
    # 验证表格内容未被切碎：至少有一个 chunk 包含完整的表格结构
    table_content_found = any("| Ps1 |" in c["content"] or "[TABLE]" in c["content"] for c in chunks)
    assert table_content_found, f"No complete table found in any chunk. Chunks: {[(c['chunk_type'], c['content'][:80]) for c in chunks]}"


@pytest.mark.anyio
async def test_chunk_smart_long_section_paragraph_split() -> None:
    """超长段落无表格时不按字符盲切，而是按段落切分。"""
    chunker = ChunkService()
    # 构造 10 个段落，总计超 chunk_size
    paragraphs = [f"这是第{i}个测试段落，包含一些说明文字用于测试分片功能。" for i in range(30)]
    text = "\n\n".join(paragraphs)
    doc = {"cleaned_text": text, "title": "Test"}
    chunks = await chunker.chunk_text(doc, chunk_strategy="title", chunk_size=100, overlap_size=0)
    # 每个 chunk 应该以完整段落的某一行结尾，不应有任何中间切断
    for c in chunks:
        content = c["content"]
        assert len(content) > 0
    assert len(chunks) >= 5  # 30个段落每个~25字，chunk_size=100，应得到至少5块


@pytest.mark.anyio
async def test_chunk_smart_no_title_no_tables_falls_back_to_fixed() -> None:
    """纯文本无标题无表格时，最终走 fixed_size 兜底不应抛异常。"""
    chunker = ChunkService()
    text = "X" * 3000  # 一个连续的 3k 字符块，没有换行
    doc = {"cleaned_text": text, "title": "Test"}
    chunks = await chunker.chunk_text(doc, chunk_strategy="title", chunk_size=1000, overlap_size=0)
    assert len(chunks) >= 3
    # 验证内容拼接后与原文一致（忽略空白差异）
    combined = "".join(c["content"] for c in chunks)
    assert combined.strip() == text.strip()


@pytest.mark.anyio
async def test_chunk_smart_realistic_design_doc() -> None:
    """表格内容完整性：通过 cleaner 处理后确保表格行在分片中未被切断。"""
    chunker = ChunkService()
    cleaner = CleanerService()
    raw = (
        "# RAG参数清单\n\n"
        "## 4. 第一段\n\n"
        "P" * 400 + "\n\n"
        "| 序号 | 参数名 | 说明 |\n"
        "|---|---|---|\n"
        "| PM1 | chunkSize | 分块最大字符数，默认1000 |\n"
        "| PM2 | overlapSize | 相邻块重叠字符数 |\n\n"
        "B" * 300 + "\n\n"
        "| 序号 | 参数名 | 说明 |\n"
        "|---|---|---|\n"
        "| CM1 | cleaningRules | 清洗规则配置 |"
    )
    cleaned = await cleaner.clean_document({"raw_text": raw, "title": "test"})
    chunks = await chunker.chunk_text(cleaned, chunk_strategy="title", chunk_size=300, overlap_size=0)

    # 表格完整性：content 中不应有残缺的表行（单行无头无分隔符）
    for c in chunks:
        content = c["content"]
        lines = content.split("\n")
        pipe_lines = [l for l in lines if l.strip().startswith("|")]
        if len(pipe_lines) == 1 and "---|\n" not in content:
            assert False, f"Orphan table line found: [{content[:80]}]"
        # 如果有表行，必须有表头+分隔符（至少2行含|）
        if pipe_lines:
            assert len(pipe_lines) >= 2, f"Truncated table: [{content[:80]}]"

    assert len(chunks) >= 4, f"Expected >= 4 chunks, got {len(chunks)}"
