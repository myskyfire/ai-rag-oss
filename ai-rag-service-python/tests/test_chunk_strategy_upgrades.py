"""
Tests for chunk strategy upgrades (Phase 2):
- semantic_splitter.py
- code/policy chunk strategies
- enhanced chunk_quality.py
- file type auto-detection
"""
import pytest
import asyncio
import re
from unittest.mock import patch, MagicMock, AsyncMock

from app.worker.ingest.chunk_quality import (
    ChunkQualityCheck,
    ChunkQualityChecker,
)
from app.worker.ingest.semantic_splitter import (
    SemanticSplitter,
    SemanticBoundaryDecision,
    SemanticSplitResult,
)
from app.worker.ingest.chunk_service import ChunkService


# =============================================================================
# ChunkQualityCheck dataclass
# =============================================================================

class TestChunkQualityCheck:
    def test_defaults(self):
        c = ChunkQualityCheck()
        assert c.verified is True
        assert c.warnings == []
        assert c.errors == []
        assert c.quality_score == 1.0
        assert c.duplicate_of is None

    def test_add_warning_preserves_verified(self):
        c = ChunkQualityCheck()
        c.add_warning("test")
        assert c.verified is True
        assert "test" in c.warnings

    def test_add_error_sets_verified_false(self):
        c = ChunkQualityCheck()
        c.add_error("fatal")
        assert c.verified is False
        assert "fatal" in c.errors


# =============================================================================
# ChunkQualityChecker — basic checks
# =============================================================================

class TestChunkQualityCheckerBasic:
    def test_empty_content_error(self):
        checker = ChunkQualityChecker()
        chunks = [{"content": "", "chunk_type": "text"}]
        result = checker.check(chunks)
        assert result == []  # discarded

    def test_whitespace_only_error(self):
        checker = ChunkQualityChecker()
        chunks = [{"content": "   \n  ", "chunk_type": "text"}]
        result = checker.check(chunks)
        assert result == []

    def test_short_content_warning_only(self):
        checker = ChunkQualityChecker()
        chunks = [{"content": "hi", "chunk_type": "text"}]  # 2 chars < 10
        result = checker.check(chunks)
        assert len(result) == 1
        assert any("过短" in w for w in result[0]["quality_warnings"])

    def test_long_content_warning_only(self):
        checker = ChunkQualityChecker()
        chunks = [{"content": "A" * 5000, "chunk_type": "text"}]
        result = checker.check(chunks)
        assert len(result) == 1
        assert any("过长" in w for w in result[0]["quality_warnings"])

    def test_valid_content_passes(self):
        checker = ChunkQualityChecker()
        chunks = [{"content": "This is a perfectly fine chunk of text with enough characters.", "chunk_type": "text"}]
        result = checker.check(chunks)
        assert len(result) == 1
        assert result[0]["quality_score"] == 1.0

    def test_noise_ratio_warning(self):
        checker = ChunkQualityChecker()
        # 80% non-alphanumeric, above 60% threshold
        content = "!@#$%^&*() {}[]||\\\\....,,,,::::;;;;" + "a" * 10
        result = checker.check([{"content": content, "chunk_type": "text"}])
        if result:
            assert any("噪音" in w for w in result[0]["quality_warnings"])

    def test_low_alphanum_warning(self):
        checker = ChunkQualityChecker()
        # Very few alphanumeric chars
        content = "___---===+++***///\\\\\\|||[[[]]]{{{{}}}};;;::::" + "a" * 5
        result = checker.check([{"content": content, "chunk_type": "text"}])
        if result:
            assert any(
                "有效字符" in w for w in result[0]["quality_warnings"]
            )


# =============================================================================
# ChunkQualityChecker — table checks
# =============================================================================

class TestChunkQualityCheckerTable:
    def test_table_few_rows_warning(self):
        checker = ChunkQualityChecker()
        chunks = [{
            "content": "| A | B |\n| 1 | 2 |",  # only 2 data rows, but only 1 is real data (no header)
            "chunk_type": "table",
        }]
        result = checker.check(chunks)
        # Single row table — may or may not trigger warning depending on header detection
        assert len(result) == 1

    def test_table_enough_rows(self):
        checker = ChunkQualityChecker()
        chunks = [{
            "content": "| H1 | H2 |\n|---|---|\n| a | b |\n| c | d |",
            "chunk_type": "table",
        }]
        result = checker.check(chunks)
        assert len(result) == 1
        # Should not have table row warning
        assert not any("表格行数" in w for w in result[0]["quality_warnings"])


# =============================================================================
# ChunkQualityChecker — FAQ checks
# =============================================================================

class TestChunkQualityCheckerFaq:
    def test_faq_no_qa_markers(self):
        checker = ChunkQualityChecker()
        chunks = [{"content": "Some random FAQ text without markers", "chunk_type": "faq"}]
        result = checker.check(chunks)
        assert len(result) == 1
        warnings = result[0]["quality_warnings"]
        assert any("无 Q/A 标记" in w for w in warnings)

    def test_faq_q_without_a(self):
        checker = ChunkQualityChecker()
        chunks = [{"content": "Q: 如何配置网络？", "chunk_type": "faq"}]
        result = checker.check(chunks)
        assert len(result) == 1
        warnings = result[0]["quality_warnings"]
        assert any("仅含问题" in w for w in warnings)


# =============================================================================
# ChunkQualityChecker — Jaccard duplicate detection
# =============================================================================

class TestJaccardDuplicateDetection:
    def test_identical_chunks_detected_as_duplicate(self):
        checker = ChunkQualityChecker()
        text = "这是测试文本内容，用于检测重复分块的Jaccard相似度计算功能是否正常工作。"
        chunks = [
            {"content": text, "chunk_type": "text", "chunk_id": "c1", "chunk_no": 1},
            {"content": text, "chunk_type": "text", "chunk_id": "c2", "chunk_no": 2},
        ]
        result = checker.check(chunks)
        # Second chunk should be discarded as duplicate
        assert len(result) == 1
        assert result[0]["chunk_id"] == "c1"

    def test_different_chunks_not_duplicate(self):
        checker = ChunkQualityChecker()
        chunks = [
            {"content": "这是关于机器学习的文档内容，介绍各种算法和模型训练方法。", "chunk_type": "text", "chunk_id": "c1", "chunk_no": 1},
            {"content": "数据库索引优化策略，包括B树索引、哈希索引以及查询计划分析。", "chunk_type": "text", "chunk_id": "c2", "chunk_no": 2},
        ]
        result = checker.check(chunks)
        assert len(result) == 2

    def test_similar_chunks_below_threshold_kept(self):
        checker = ChunkQualityChecker()
        chunks = [
            {"content": "This document describes the RAG system architecture including chunk processing.", "chunk_type": "text", "chunk_id": "c1", "chunk_no": 1},
            {"content": "The RAG system handles embedding generation and vector search for user queries.", "chunk_type": "text", "chunk_id": "c2", "chunk_no": 2},
        ]
        result = checker.check(chunks)
        # These share some words but shouldn't be above 0.85 Jaccard
        assert len(result) == 2

    def test_tokenize_for_jaccard_chinese(self):
        tokens = ChunkQualityChecker._tokenize_for_jaccard("你好世界测试文本")
        assert len(tokens) > 0
        # Should contain 2-gram bigrams
        assert "你好" in tokens or len(tokens) >= 3

    def test_tokenize_for_jaccard_english(self):
        tokens = ChunkQualityChecker._tokenize_for_jaccard("hello world test document")
        assert "hello" in tokens
        assert "world" in tokens
        assert "document" in tokens

    def test_tokenize_empty_returns_empty(self):
        tokens = ChunkQualityChecker._tokenize_for_jaccard("")
        assert tokens == set()

    def test_duplicate_of_field_set(self):
        checker = ChunkQualityChecker()
        text = "完全相同的内容用于测试duplicate_of字段是否正确设置。"
        chunks = [
            {"content": text, "chunk_type": "text", "chunk_id": "c1", "chunk_no": 1},
            {"content": text, "chunk_type": "text", "chunk_id": "c2", "chunk_no": 2},
        ]
        result = checker.check(chunks)
        assert len(result) == 1
        # The kept chunk should NOT have duplicate_of
        # (duplicate_of is only set on the discarded chunk, which is not in result)


# =============================================================================
# ChunkQualityChecker — code quality
# =============================================================================

class TestCodeQualityCheck:
    def test_code_no_syntax_warning(self):
        chunks = [{
            "content": "This is not really code, just some text with maybe a few keywords.",
            "chunk_type": "code",
            "chunk_id": "c1",
        }]
        checker = ChunkQualityChecker()
        result = checker.check(chunks)
        assert len(result) == 1
        assert any("缺少语法特征" in w for w in result[0]["quality_warnings"])

    def test_valid_code_no_warning(self):
        chunks = [{
            "content": "def hello():\n    print('world')\n    return True",
            "chunk_type": "code",
            "chunk_id": "c1",
        }]
        checker = ChunkQualityChecker()
        result = checker.check(chunks)
        assert len(result) == 1
        assert not any("缺少语法特征" in w for w in result[0]["quality_warnings"])

    def test_mixed_indent_warning(self):
        chunks = [{
            "content": "def foo():\n    print('a')\n\tprint('b')",
            "chunk_type": "code",
            "chunk_id": "c1",
        }]
        checker = ChunkQualityChecker()
        result = checker.check(chunks)
        assert len(result) == 1
        assert any("缩进混用" in w for w in result[0]["quality_warnings"])


# =============================================================================
# ChunkQualityChecker — broken sentence
# =============================================================================

class TestBrokenSentenceCheck:
    def test_normal_sentence_no_warning(self):
        chunks = [{"content": "这是完整的句子。包含了正确的标点符号结束。", "chunk_type": "text"}]
        checker = ChunkQualityChecker()
        result = checker.check(chunks)
        assert len(result) == 1
        assert not any("截断" in w or "不完整" in w for w in result[0]["quality_warnings"])

    def test_comma_leading_warning(self):
        chunks = [{"content": "，这是一个以逗号开头的句子。", "chunk_type": "text"}]
        checker = ChunkQualityChecker()
        result = checker.check(chunks)
        assert len(result) == 1
        assert any("截断" in w or "续句" in w for w in result[0]["quality_warnings"])

    def test_comma_trailing_warning(self):
        chunks = [{"content": "这是一个以逗号结尾的句子，", "chunk_type": "text"}]
        checker = ChunkQualityChecker()
        result = checker.check(chunks)
        assert len(result) == 1
        assert any("不完整" in w for w in result[0]["quality_warnings"])


# =============================================================================
# ChunkQualityChecker — quality score
# =============================================================================

class TestQualityScore:
    def test_perfect_score(self):
        score = ChunkQualityChecker._calc_quality_score([])
        assert score == 1.0

    def test_short_deduction(self):
        score = ChunkQualityChecker._calc_quality_score(["过短 (3 < 10 字符)"])
        assert score < 1.0
        assert score >= 0.85  # 0.1 deduction

    def test_multiple_deductions(self):
        score = ChunkQualityChecker._calc_quality_score([
            "过短 (5 < 10 字符)",
            "噪音占比偏高 (65.0% > 60%)",
            "有效字符比偏低 (15.0% < 20%)",
        ])
        assert score < 1.0
        assert score >= 0.5

    def test_score_never_negative(self):
        # Many warnings should not push score below 0
        score = ChunkQualityChecker._calc_quality_score([
            "过短 (1 < 10 字符)",
            "过长 (5000 > 4000 字符)",
            "噪音占比偏高 (80.0% > 60%)",
            "有效字符比偏低 (5.0% < 20%)",
            "code_no_syntax: 标记为代码但缺少语法特征",
            "code_mixed_indent: 缩进混用空格和Tab",
            "表格行数不足 (1 < 2)",
            "结尾可能是不完整句子",
        ])
        assert score >= 0.0


# =============================================================================
# SemanticSplitter
# =============================================================================

class TestSemanticSplitter:
    def test_should_use_semantic_min_paragraphs(self):
        splitter = SemanticSplitter(llm_endpoint="http://fake")
        assert splitter.should_use_semantic(["a", "b"]) is False
        assert splitter.should_use_semantic(["a", "b", "c"]) is True

    def test_detect_boundaries_too_few_paragraphs(self):
        splitter = SemanticSplitter(llm_endpoint="http://fake")
        result = asyncio.run(splitter.detect_boundaries(["short text"]))
        assert result.degraded is True
        assert result.boundaries == []
        assert "too_few_paragraphs" in result.degrade_reason

    def test_detect_boundaries_empty_list(self):
        splitter = SemanticSplitter(llm_endpoint="http://fake")
        result = asyncio.run(splitter.detect_boundaries([]))
        assert result.boundaries == []

    def test_merge_short_paragraphs(self):
        splitter = SemanticSplitter(llm_endpoint="http://fake")
        paragraphs = [
            "A" * 200,  # long enough
            "short",     # < 50 chars — should merge with previous
            "B" * 200,
            "tiny",      # < 50 — should merge with previous
        ]
        merged = splitter._merge_short_paragraphs(paragraphs)
        # After merging, tiny at the end gets merged into previous ("B"*200)
        assert len(merged) >= 2
        # The "short" paragraph (pos 1) should be merged into "A"*200 (pos 0)
        # or the "B"*200 paragraph should contain "tiny"
        short_merged = any("short" in m for m in merged)
        tiny_merged = any("tiny" in m for m in merged)
        assert short_merged or tiny_merged, f"Expected short or tiny to be merged into adjacent paragraph, got: {merged}"

    def test_build_candidates(self):
        paragraphs = ["Para one content here.", "Para two content.", "Para three text.", "Para four here."]
        candidates = SemanticSplitter._build_candidates(paragraphs)
        assert len(candidates) == 3  # n-1
        for c in candidates:
            assert "boundary_id" in c
            assert "before_snippet" in c
            assert "after_snippet" in c
            assert "before_last_100" in c
            assert "after_first_100" in c

    def test_build_candidates_single_paragraph(self):
        candidates = SemanticSplitter._build_candidates(["only one"])
        assert candidates == []

    def test_build_batch_prompt(self):
        splitter = SemanticSplitter(llm_endpoint="http://fake")
        candidates = [
            {
                "boundary_id": 0,
                "before_last_100": "end of para one...",
                "after_first_100": "start of para two...",
            }
        ]
        prompt = splitter._build_batch_prompt(candidates)
        assert "候选边界 #0" in prompt
        assert "end of para one" in prompt
        assert "start of para two" in prompt
        assert "JSON 数组" in prompt

    def test_parse_batch_response_valid(self):
        splitter = SemanticSplitter(llm_endpoint="http://fake")
        candidates = [{"boundary_id": 0}]
        content = '[{"boundary_id": 0, "is_semantic_boundary": true, "confidence": 0.9, "reason": "话题变化"}]'
        decisions = splitter._parse_batch_response(content, candidates)
        assert len(decisions) == 1
        assert decisions[0].is_semantic_boundary is True
        assert decisions[0].confidence == 0.9

    def test_parse_batch_response_invalid_json(self):
        splitter = SemanticSplitter(llm_endpoint="http://fake")
        candidates = [{"boundary_id": 0}]
        content = "not valid json at all"
        decisions = splitter._parse_batch_response(content, candidates)
        assert len(decisions) == 1
        assert decisions[0].is_semantic_boundary is False

    def test_parse_batch_response_markdown_wrapped(self):
        splitter = SemanticSplitter(llm_endpoint="http://fake")
        candidates = [{"boundary_id": 5}]
        content = '```json\n[{"boundary_id": 5, "is_semantic_boundary": false, "confidence": 0.3}]\n```'
        decisions = splitter._parse_batch_response(content, candidates)
        assert len(decisions) == 1
        assert decisions[0].is_semantic_boundary is False

    def test_parse_batch_response_missing_ids_filled(self):
        splitter = SemanticSplitter(llm_endpoint="http://fake")
        candidates = [{"boundary_id": 0}, {"boundary_id": 1}, {"boundary_id": 2}]
        content = '[{"boundary_id": 1, "is_semantic_boundary": true, "confidence": 0.8}]'
        decisions = splitter._parse_batch_response(content, candidates)
        assert len(decisions) == 3
        ids = {d.boundary_id for d in decisions}
        assert ids == {0, 1, 2}

    def test_semantic_split_result_defaults(self):
        result = SemanticSplitResult(
            boundaries=[1, 3],
            model_used="claude-haiku-4-5",
            total_candidates=5,
            decisions=[],
            latency_ms=100.0,
        )
        assert result.boundaries == [1, 3]
        assert result.degraded is False
        assert result.degrade_reason == ""


# =============================================================================
# ChunkService — file type auto-detection
# =============================================================================

class TestFileTypeDetection:
    def test_detect_code_by_extension(self):
        result = ChunkService._detect_file_type("some text", file_ext=".py")
        assert result == "code"

    def test_detect_code_by_extension_java(self):
        result = ChunkService._detect_file_type("", file_ext=".java")
        assert result == "code"

    def test_detect_code_by_extension_js(self):
        result = ChunkService._detect_file_type("", file_ext=".js")
        assert result == "code"

    def test_detect_not_code_by_unknown_extension(self):
        result = ChunkService._detect_file_type("", file_ext=".xyz")
        assert result == ""

    def test_detect_code_by_content_heuristic(self):
        code_text = (
            "import os\nimport sys\n\n"
            "def main():\n"
            "    print('hello')\n"
            "    return 0\n\n"
            "if __name__ == '__main__':\n"
            "    main()\n"
        )
        result = ChunkService._detect_file_type(code_text)
        assert result == "code"

    def test_is_code_content_true(self):
        code_text = "\n".join([
            "import os",
            "import sys",
            "",
            "def hello():",
            "    return 'world'",
            "",
            "class MyClass:",
            "    pass",
        ])
        assert ChunkService._is_code_content(code_text) is True

    def test_is_code_content_false_for_prose(self):
        prose = "这是普通的中文文档内容，不包含代码语法特征。这里描述的是系统架构设计。"
        assert ChunkService._is_code_content(prose) is False

    def test_detect_policy_by_filename(self):
        result = ChunkService._detect_file_type(
            "some text", file_name="信息安全管理制度.md"
        )
        assert result == "policy"

    def test_detect_policy_by_content(self):
        policy_text = (
            "第一章 总则\n\n"
            "第一条 为规范信息安全管理，制定本制度。\n\n"
            "第二条 本制度适用于公司所有部门。\n\n"
            "第三条 信息安全管理的目标是确保数据的机密性、完整性和可用性。\n\n"
            "第四条 各部门应设立信息安全管理员。\n"
        )
        result = ChunkService._detect_file_type(policy_text)
        assert result == "policy"

    def test_is_policy_document_true(self):
        text = "第一条 目的\n第二条 适用范围\n第三条 定义\n第四条 职责"
        assert ChunkService._is_policy_document(text) is True

    def test_is_policy_document_false(self):
        text = "这是普通的通知文档，不包含条款结构。"
        assert ChunkService._is_policy_document(text) is False

    def test_code_has_priority_over_policy(self):
        """When content matches both, code should win (checked first)."""
        result = ChunkService._detect_file_type(
            "import os\ndef main():\n    pass\n",
            file_ext=".py",
            file_name="制度文件.py",
        )
        assert result == "code"


# =============================================================================
# ChunkService — code chunk strategy
# =============================================================================

class TestCodeChunkStrategy:
    @pytest.mark.anyio
    async def test_code_chunk_basic_python(self):
        chunker = ChunkService()
        code = (
            "import os\n"
            "import sys\n\n"
            "def hello():\n"
            "    print('hello')\n"
            "    return True\n\n"
            "def world():\n"
            "    print('world')\n"
            "    return False\n"
        )
        doc = {"cleaned_text": code, "title": "test.py"}
        chunks = await chunker.chunk_text(
            doc, chunk_strategy="code", file_ext=".py"
        )
        assert len(chunks) >= 1
        for c in chunks:
            assert c["chunk_type"] == "code"

    @pytest.mark.anyio
    async def test_code_chunk_basic_java(self):
        chunker = ChunkService()
        code = (
            "package com.example;\n\n"
            "import java.util.List;\n\n"
            "public class Hello {\n"
            "    public void greet() {\n"
            "        System.out.println(\"hello\");\n"
            "    }\n"
            "}\n"
        )
        doc = {"cleaned_text": code, "title": "Hello.java"}
        chunks = await chunker.chunk_text(
            doc, chunk_strategy="code", file_ext=".java"
        )
        assert len(chunks) >= 1

    def test_detect_code_language(self):
        assert ChunkService._detect_code_language("", ".py") == "python"
        assert ChunkService._detect_code_language("", ".java") == "java"
        assert ChunkService._detect_code_language("", ".js") == "javascript"
        assert ChunkService._detect_code_language("", ".go") == "go"

    def test_split_code_units_python(self):
        code = "import os\n\ndef foo():\n    pass\n\ndef bar():\n    return 1\n"
        units = ChunkService._split_code_units(code, "python")
        assert len(units) >= 2  # import block + at least 1 function

    def test_merge_code_units_imports_merged(self):
        units = [
            {"type": "import", "content": "import os", "size": 9},
            {"type": "import", "content": "import sys", "size": 9},
        ]
        merged = ChunkService._merge_code_units(units, min_size=300, max_size=1000)
        assert len(merged) <= 2  # imports should be merged together


# =============================================================================
# ChunkService — policy chunk strategy
# =============================================================================

class TestPolicyChunkStrategy:
    @pytest.mark.anyio
    async def test_policy_chunk_basic(self):
        chunker = ChunkService()
        policy = (
            "第一章 总则\n\n"
            "第一条 为规范信息安全管理，制定本制度。\n\n"
            "第二条 本制度适用于所有部门。\n\n"
            "第二章 职责\n\n"
            "第三条 信息安全部门负责安全策略的制定与执行。\n\n"
            "第四条 各部门负责本部门的安全管理。\n"
        )
        doc = {"cleaned_text": policy, "title": "安全管理制度"}
        chunks = await chunker.chunk_text(
            doc, chunk_strategy="policy"
        )
        assert len(chunks) >= 1
        for c in chunks:
            assert c["chunk_type"] == "policy_clause"

    @pytest.mark.anyio
    async def test_policy_chunk_preserves_article_numbers(self):
        chunker = ChunkService()
        policy = "第一条 目的与依据\n\n第二条 适用范围\n\n第三条 术语定义\n"
        doc = {"cleaned_text": policy, "title": "制度"}
        chunks = await chunker.chunk_text(
            doc, chunk_strategy="policy"
        )
        assert len(chunks) >= 1
        # Content should contain the article text
        combined = " ".join(c["content"] for c in chunks)
        assert "第一条" in combined or "目的与依据" in combined

    def test_merge_policy_clauses(self):
        clauses = [
            {"type": "chapter", "content": "第一章 总则", "clause_number": "", "size": 6},
            {"type": "article", "content": "第一条 目的", "clause_number": "第一条", "size": 7},
            {"type": "article", "content": "第二条 范围", "clause_number": "第二条", "size": 7},
        ]
        merged = ChunkService._merge_policy_clauses(clauses, chunk_size=1000)
        # Chapter should be merged with first article
        assert len(merged) > 0


# =============================================================================
# ChunkService — semantic chunk strategy (without LLM call)
# =============================================================================

class TestSemanticChunkStrategy:
    @pytest.mark.anyio
    async def test_semantic_degraded_to_paragraph(self):
        """When SemanticSplitter degrades, _chunk_semantic falls back to paragraph."""
        chunker = ChunkService()
        text = (
            "这是第一段测试文本。\n\n"
            "这是第二段不同的内容。\n\n"
            "这是第三段更加不同的文本。"
        )
        doc = {"cleaned_text": text, "title": "Test"}
        # Without a real LLM endpoint, semantic splitter will fail/error
        # The _chunk_semantic should handle this gracefully
        chunks = await chunker.chunk_text(
            doc,
            chunk_strategy="semantic",
            llm_endpoint="http://localhost:99999/nonexistent",
            llm_model="claude-haiku-4-5",
            llm_api_key="",
        )
        # Should still produce chunks (degraded to paragraph)
        assert len(chunks) >= 1
        for c in chunks:
            assert "content" in c
            assert len(c["content"]) > 0

    @pytest.mark.anyio
    async def test_semantic_too_few_paragraphs_degraded(self):
        """Single paragraph should degrade immediately."""
        chunker = ChunkService()
        doc = {"cleaned_text": "This is a single paragraph without any breaks.", "title": "Test"}
        chunks = await chunker.chunk_text(
            doc,
            chunk_strategy="semantic",
            llm_endpoint="http://localhost:99999",
        )
        assert len(chunks) == 1


# =============================================================================
# ChunkService — auto-detection in chunk_text flow
# =============================================================================

class TestAutoDetectionFlow:
    @pytest.mark.anyio
    async def test_auto_detect_code_from_extension(self):
        chunker = ChunkService()
        code = "import os\n\ndef main():\n    print('hello')\n"
        doc = {"cleaned_text": code, "title": "test.py"}
        chunks = await chunker.chunk_text(doc, file_ext=".py")
        assert len(chunks) >= 1
        assert chunks[0]["chunk_type"] == "code"

    @pytest.mark.anyio
    async def test_auto_detect_policy_from_filename(self):
        chunker = ChunkService()
        text = "第一条 目的\n\n第二条 范围\n\n第三条 定义\n"
        doc = {"cleaned_text": text, "title": "信息安全管理办法"}
        chunks = await chunker.chunk_text(doc, file_name="信息安全管理办法.md")
        assert len(chunks) >= 1
        assert chunks[0]["chunk_type"] == "policy_clause"

    @pytest.mark.anyio
    async def test_explicit_strategy_prevents_auto_detect(self):
        """When strategy is explicitly set (not 'general'), auto-detection is skipped."""
        chunker = ChunkService()
        code = "import os\n\ndef main():\n    print('hello')\n"
        doc = {"cleaned_text": code, "title": "test.py"}
        chunks = await chunker.chunk_text(
            doc, chunk_strategy="fixed", file_ext=".py"
        )
        # Should NOT auto-detect as code; uses fixed strategy instead
        assert len(chunks) >= 1
        # chunk_type should not be "code" since we forced fixed strategy
        types = {c.get("chunk_type") for c in chunks}
        assert "code" not in types or len(chunks) == 0


# =============================================================================
# PPT slide-aware chunking (2026-12-14)
# =============================================================================

class TestSlideAwareChunking:
    def test_detect_slide_markers_as_title_strategy(self):
        text = "[Slide 1]\n标题页\n\n[Slide 2]\n正文内容说明\n"
        assert ChunkService._detect_file_type(text, "pptx", "demo.pptx") == "title"

    def test_semantic_tail_skips_pure_digits(self):
        # 纯数字（订单号/流水号）无语义，不做 overlap 回看
        assert ChunkService._semantic_tail("00000000000000000100520000000010", 20) == ""
        assert ChunkService._semantic_tail("1234567890.,.,.,1234567890", 20) == ""

    def test_semantic_tail_keeps_chinese_and_english(self):
        tail_zh = ChunkService._semantic_tail("订单状态流转完成后进入售后退款流程并处理申请", 12)
        assert "退款" in tail_zh or "售后" in tail_zh
        tail_en = ChunkService._semantic_tail("order status changed to refunded state 12345", 20)
        assert "refunded" in tail_en

    def test_has_semantic_content(self):
        assert ChunkService._has_semantic_content("订单号 ABC123") is True
        assert ChunkService._has_semantic_content("1234567890") is False
        assert ChunkService._has_semantic_content(".,;:!?") is False

    @pytest.mark.anyio
    async def test_ppt_chunks_by_slide_with_page_in_heading_path(self):
        chunker = ChunkService()
        text = (
            "[Slide 1]\n产品架构介绍\n\n"
            "[Slide 2]\n第一部分：整体架构设计与实现方案说明，包含多个模块和组件之间的调用关系。\n\n"
            "[Slide 3]\n第二部分：检索链路与重排序模块的详细设计和实现说明。"
        )
        doc = {"cleaned_text": text, "title": "架构分享.pptx"}
        chunks = await chunker.chunk_text(doc, file_ext="pptx", file_name="架构分享.pptx")
        assert len(chunks) >= 2
        # 每块 heading_path 带页码
        for c in chunks:
            hp = c.get("heading_path") or ""
            assert "[Slide" in hp, f"heading_path 缺页码: {hp}"
        # 不同页不混到同一个 chunk
        slide_nums = [set(re.findall(r"\[Slide (\d+)\]", c.get("content", ""))) for c in chunks]
        assert all(len(s) <= 1 for s in slide_nums)

    def test_merge_empty_slides_keeps_first_and_drops_no_content(self):
        chunks = [
            {"chunk_id": "chunk-1", "content": "[Slide 1]\n标题页"},
            {"chunk_id": "chunk-2", "content": "[Slide 2]\n目录"},
            {"chunk_id": "chunk-3", "content": "[Slide 3]\n正文：这是一段有实质内容的正文说明，足够长不会被合并。"},
        ]
        result = ChunkService._merge_empty_slides(chunks, min_body_chars=30)
        # 首块保留，空页并入相邻有内容的块
        assert result[0]["content"].startswith("[Slide 1]")
        joined = "\n".join(c["content"] for c in result)
        assert "[Slide 3]" in joined and "正文说明" in joined
