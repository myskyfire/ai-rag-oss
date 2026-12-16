"""
真实文档切分质量测试脚本。
遍历 ai-rag-doc 下所有 .md 文件，跑 解析→清洗→分块 全管道，统计质量指标。
"""
import asyncio
import sys
import os
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app.worker.ingest.parser_service import ParserService
from app.worker.ingest.cleaner_service import CleanerService
from app.worker.ingest.chunk_service import ChunkService

DOC_DIR = Path(__file__).resolve().parent.parent.parent.parent / "ai-rag-doc"
if not DOC_DIR.exists():
    # fallback: from project root
    DOC_DIR = Path("d:/idea_workspace/ai-rag/ai-rag-doc")

# ====== 可调参数 ======
CHUNK_SIZE = 1000
OVERLAP_SIZE = 100
STRATEGY = "title"


def _has_markdown_table(text: str) -> bool:
    """检测文本是否包含 markdown 表格（| ... | ... | 模式，至少2行且含分隔行 |---|）。"""
    lines = text.split("\n")
    pipe_lines = [l for l in lines if "|" in l]
    if len(pipe_lines) < 2:
        return False
    for l in pipe_lines:
        if "---" in l and "|" in l:
            return True
    return False


def _has_heading(text: str) -> bool:
    return bool(re.match(r"^\s*#{1,6}\s", text))


async def analyze_one_file(filepath: Path) -> dict:
    parser = ParserService()
    cleaner = CleanerService()
    chunker = ChunkService()

    raw = filepath.read_text(encoding="utf-8", errors="replace")
    file_name = filepath.name
    raw_len = len(raw)

    try:
        parsed = await parser.parse_text(raw, parse_mode="markdown", filename=file_name)
    except Exception as e:
        return {"file": file_name, "error": f"parse: {e}", "raw_len": raw_len}

    try:
        cleaned = await cleaner.clean_document(parsed)
    except Exception as e:
        return {"file": file_name, "error": f"clean: {e}", "raw_len": raw_len}

    cleaned_text = cleaned.get("cleaned_text", "")
    cleaned_len = len(cleaned_text)

    try:
        chunks = await chunker.chunk_text(
            cleaned, chunk_strategy=STRATEGY,
            chunk_size=CHUNK_SIZE, overlap_size=OVERLAP_SIZE,
        )
    except Exception as e:
        return {"file": file_name, "error": f"chunk: {e}", "raw_len": raw_len, "cleaned_len": cleaned_len}

    # 质量指标
    total = len(chunks)
    if total == 0:
        return {"file": file_name, "raw_len": raw_len, "cleaned_len": cleaned_len, "total_chunks": 0, "warning": "empty"}

    sizes = [len(c["content"]) for c in chunks]
    min_sz = min(sizes)
    max_sz = max(sizes)
    avg_sz = sum(sizes) / total

    type_counts: dict[str, int] = {}
    for c in chunks:
        t = c.get("chunk_type", "text")
        type_counts[t] = type_counts.get(t, 0) + 1

    # 检测问题
    broken_table_chunks = 0  # 非 table chunk 含 [TABLE]
    orphan_table_chunks = 0  # table chunk 不含完整 [TABLE]...[/TABLE]
    empty_chunks = 0
    tiny_chunks = 0  # < 50 chars
    huge_chunks = 0  # > 2000 chars

    for c in chunks:
        content = c["content"]
        ctype = c.get("chunk_type", "text")
        if not content.strip():
            empty_chunks += 1
        if len(content) < 50:
            tiny_chunks += 1
        if len(content) > 2000:
            huge_chunks += 1
        if ctype != "table":
            if "[TABLE]" in content or "[/TABLE]" in content:
                broken_table_chunks += 1
        if ctype == "table":
            if "[TABLE]" not in content or "[/TABLE]" not in content:
                orphan_table_chunks += 1

    # 检测原始文档中的表格数（从 cleaned_text 统计 [TABLE] 块数）
    original_table_blocks = cleaned_text.count("[TABLE]")

    return {
        "file": file_name,
        "raw_len": raw_len,
        "cleaned_len": cleaned_len,
        "total_chunks": total,
        "chunk_types": type_counts,
        "min_size": min_sz,
        "max_size": max_sz,
        "avg_size": round(avg_sz, 1),
        "original_tables": original_table_blocks,
        "broken_table_chunks": broken_table_chunks,
        "orphan_table_chunks": orphan_table_chunks,
        "empty_chunks": empty_chunks,
        "tiny_chunks": tiny_chunks,
        "huge_chunks": huge_chunks,
    }


async def main():
    md_files = sorted(DOC_DIR.rglob("*.md"))
    print(f"=== RAG 文档切分质量测试 ===")
    print(f"文档目录: {DOC_DIR}")
    print(f"文档总数: {len(md_files)}")
    print(f"策略: {STRATEGY}, chunk_size={CHUNK_SIZE}, overlap={OVERLAP_SIZE}")
    print()

    results = []
    for fp in md_files:
        r = await analyze_one_file(fp)
        results.append(r)

    # 汇总
    errored = [r for r in results if "error" in r]
    empty = [r for r in results if r.get("total_chunks", 1) == 0]
    ok = [r for r in results if "error" not in r and r.get("total_chunks", 0) > 0]

    total_docs = len(results)
    total_chunks = sum(r["total_chunks"] for r in ok)
    total_broken = sum(r["broken_table_chunks"] for r in ok)
    total_tiny = sum(r["tiny_chunks"] for r in ok)
    total_huge = sum(r["huge_chunks"] for r in ok)
    total_original_tables = sum(r.get("original_tables", 0) for r in ok)
    total_table_chunks = sum(r.get("chunk_types", {}).get("table", 0) for r in ok)

    print(f"{'='*80}")
    print(f"【汇总】")
    print(f"{'='*80}")
    print(f"总文档数: {total_docs}")
    print(f"  成功处理: {len(ok)}")
    print(f"  错误: {len(errored)}")
    print(f"  空文档: {len(empty)}")
    print(f"总 chunk 数: {total_chunks}")
    print(f"  其中 table chunks: {total_table_chunks}")
    print(f"原始文档表格标记数: {total_original_tables}")
    print(f"表格切碎数 (非table含[TABLE]): {total_broken}")
    print(f"孤儿table块 (table不含[TABLE]): {sum(r.get('orphan_table_chunks', 0) for r in ok)}")
    print(f"小碎片 (< 50 字符): {total_tiny}")
    print(f"超大块 (> 2000 字符): {total_huge}")
    print()

    # 明细
    print(f"{'='*80}")
    print(f"【明细】")
    print(f"{'='*80}")
    hdr = f"{'文件':<45} {'原文':>6} {'清洗':>6} {'块数':>4} {'min':>5} {'avg':>6} {'max':>6} {'TAB':>4} {'碎表':>4} {'碎片':>4}"
    print(hdr)
    print("-" * len(hdr))
    for r in results:
        if "error" in r:
            print(f"{r['file']:<45} ERROR: {r['error'][:60]}")
            continue
        if r.get("total_chunks", 0) == 0:
            print(f"{r['file']:<45} {'-':>6} {'-':>6} 0     (空)")
            continue
        tabs = r.get("chunk_types", {}).get("table", 0)
        print(
            f"{r['file']:<45} "
            f"{r['raw_len']:>6} {r['cleaned_len']:>6} {r['total_chunks']:>4} "
            f"{r['min_size']:>5} {r['avg_size']:>6} {r['max_size']:>6} "
            f"{tabs:>4} {r['broken_table_chunks']:>4} {r['tiny_chunks']:>4}"
        )

    print()
    print(f"{'='*80}")
    print(f"【详细分片预览（每个文档前5块）】")
    print(f"{'='*80}")
    for r in ok[:10]:  # 只展示前10个文档的详细预览
        fp = DOC_DIR / r["file"]
        # find the file
        matches = list(DOC_DIR.rglob(r["file"]))
        if not matches:
            continue
        fp = matches[0]
        print(f"\n--- {r['file']} ---")
        # re-run to get chunk details
        parser = ParserService()
        cleaner = CleanerService()
        chunker = ChunkService()
        raw = fp.read_text(encoding="utf-8", errors="replace")
        parsed = await parser.parse_text(raw, parse_mode="markdown", filename=r["file"])
        cleaned = await cleaner.clean_document(parsed)
        chunks = await chunker.chunk_text(cleaned, chunk_strategy=STRATEGY, chunk_size=CHUNK_SIZE, overlap_size=OVERLAP_SIZE)
        for i, c in enumerate(chunks[:5]):
            snippet = c["content"][:120].replace("\n", "\\n")
            print(f"  [{i+1}] type={c['chunk_type']} size={len(c['content'])} title={c.get('title','')[:50]}")
            print(f"       {snippet}...")


if __name__ == "__main__":
    import re
    asyncio.run(main())
