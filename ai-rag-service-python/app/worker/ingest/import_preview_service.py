"""
导入前真实解析预览服务。

设计依据：
- RAG文档处理链路设计文档（解析-清洗-分片）.md — 解析/清洗/分块/质量检查
- 导入预览复用与正式入库完全相同的 Parser → Cleaner → Chunk → Quality 链路，
  但绝不写入 kb_item、kb_chunk、Qdrant、OpenSearch 或 MinIO 正式对象路径。

产出受控 resultSummary，仅包含可展示的样本与规则化告警，不含完整正文、
凭据或解析器内部错误栈。
"""

import hashlib
import logging

from app.worker.ingest.parser_service import ParserService
from app.worker.ingest.cleaner_service import CleanerService
from app.worker.ingest.chunk_service import ChunkService
from app.worker.ingest.chunk_quality import ChunkQualityChecker

logger = logging.getLogger(__name__)

# 预览样本截断长度，避免把正文完整回传
_SAMPLE_MAX_CHARS = 500


class ImportPreviewService:
    """组合既有解析/清洗/分块/质量组件，产出不落库的预览报告。"""

    def __init__(self) -> None:
        self._parser_service = ParserService()
        self._cleaner_service = CleanerService()
        self._chunk_service = ChunkService()
        self._quality_checker = ChunkQualityChecker()

    async def preview(
        self,
        *,
        parse_mode: str,
        filename: str = "",
        raw_text: str | None = None,
        raw_bytes: bytes | None = None,
        runtime_config: dict | None = None,
        cleaning_rules: dict | None = None,
        preserve_markers: list[str] | None = None,
    ) -> dict:
        """解析并分块，返回受控预览报告。

        返回的 resultSummary 结构：
        {
          "schemaVersion": "v1",
          "decision": "pass|warn|block",
          "title": ...,
          "parser": {"name":..., "charset":..., "fallbackUsed":...},
          "content": {"charCount":..., "pageCount":..., "sectionCount":...,
                      "tableCount":..., "imageCount":...},
          "chunks": {"estimatedCount":..., "samples":[...]},
          "quality": {"score":..., "warnings":[{"ruleId","severity","message"}], "errors":[...]}
        }
        """
        cfg = runtime_config or {}
        chunk_strategy = cfg.get("chunkStrategy", "title")
        chunk_size = int(cfg.get("chunkSize", 800))
        overlap_size = int(cfg.get("overlapSize", 120))
        chunk_separator = cfg.get("chunkSeparator", "\n")

        # 与正式入库链路一致：按文件扩展名修正 text 模式（pdf/docx/xlsx/html/图片等）。
        # 前端对非图片文件一律传 text，缺这一步会让二进制文件预览也拿到空正文。
        parse_mode = ParserService.fix_parse_mode(parse_mode, filename)

        # 与正式入库一致：音频预览使用同一 KB 级 ASR 配置
        asr_config = cfg.get("asrConfig")
        if isinstance(asr_config, dict) and ParserService.is_audio_mode(parse_mode):
            self._parser_service.apply_asr_overrides(asr_config)

        if raw_bytes is not None and ParserService.is_binary_mode(parse_mode):
            parsed = await self._parser_service.parse_bytes(raw_bytes, parse_mode=parse_mode, filename=filename)
        elif raw_text is not None:
            parsed = await self._parser_service.parse_text(raw_text, parse_mode=parse_mode, filename=filename)
        elif raw_bytes is not None:
            # md/txt/csv 等纯文本文件：前端按文件上传，字节在手但没有 raw_text。
            # 解码成正文再走同一条文本解析链路；缺这个分支会直接命中 EMPTY_CONTENT 被误阻断。
            text = raw_bytes.decode("utf-8", errors="replace")
            parsed = await self._parser_service.parse_text(text, parse_mode=parse_mode, filename=filename)
        else:
            parsed = {"title": filename or "预览文档", "raw_text": "", "sections": []}

        raw_text_for_hash = parsed.get("raw_text", "") or ""
        content_hash = hashlib.sha256(raw_text_for_hash.encode("utf-8")).hexdigest()

        cleaned = await self._cleaner_service.clean_document(
            parsed,
            cleaning_rules=cleaning_rules,
            preserve_markers=preserve_markers,
            remove_headers_footers=cfg.get("removeHeadersFooters", True),
            remove_toc_noise=cfg.get("removeTocNoise", True),
            fix_broken_lines=cfg.get("fixBrokenLines", True),
            unify_fullwidth_chars=cfg.get("unifyFullwidthChars", True),
            remove_special_symbols=cfg.get("removeSpecialSymbols", True),
            normalize_list_markers=cfg.get("normalizeListMarkers", True),
            remove_duplicate_paragraphs=cfg.get("removeDuplicateParagraphs", True),
        )
        cleaned_text = cleaned.get("cleaned_text", "") or ""

        # 空/近空正文直接 block，不进入分块
        if len(cleaned_text.strip()) < 20:
            return self._summary(
                parsed, cleaned_text, content_hash, [], parse_mode,
                decision="block",
                block_rule={"ruleId": "EMPTY_CONTENT", "severity": "error", "message": "正文为空或过短"},
            )

        semantic_config = cfg.get("semanticChunkConfig") or {}
        semantic_enabled = bool(semantic_config.get("enabled")) if isinstance(semantic_config, dict) else False
        chunks = await self._chunk_service.chunk_text(
            cleaned,
            chunk_strategy=chunk_strategy,
            chunk_size=chunk_size,
            overlap_size=overlap_size,
            chunk_separator=chunk_separator,
            table_chunk_strategy=cfg.get("tableChunkStrategy", ""),
            faq_chunk_strategy=cfg.get("faqChunkStrategy", ""),
            title_priority_enabled=cfg.get("titlePriorityEnabled", True),
            file_ext=filename.rsplit(".", 1)[-1].lower() if "." in filename else "",
            file_name=filename,
            llm_endpoint=(semantic_config.get("apiUrl") or "") if semantic_enabled else "",
            llm_model=(semantic_config.get("model") or "") if semantic_enabled else "",
            llm_api_key=(semantic_config.get("apiKey") or "") if semantic_enabled else "",
            source_page_backfill=cfg.get("sourcePageBackfillEnabled", False),
        )
        valid_chunks = self._quality_checker.check(chunks)
        if not valid_chunks:
            return self._summary(
                parsed, cleaned_text, content_hash, [], parse_mode,
                decision="block",
                block_rule={"ruleId": "NO_VALID_CHUNKS", "severity": "error", "message": "质量检查后无有效分块"},
            )

        decision, quality = self._assess(valid_chunks)
        return self._summary(
            parsed, cleaned_text, content_hash, valid_chunks, parse_mode,
            decision=decision, quality=quality,
        )

    def _summary(self, parsed: dict, cleaned_text: str, content_hash: str,
                 chunks: list[dict], parse_mode: str, decision: str,
                 block_rule: dict | None = None, quality: dict | None = None) -> dict:
        raw_text = parsed.get("raw_text", "") or ""
        sections = parsed.get("sections", []) or []
        tables = parsed.get("tables", []) or []
        images = parsed.get("images", []) or []
        page_ranges = parsed.get("page_ranges", []) or []

        warnings: list[dict] = []
        errors: list[dict] = []
        score = 1.0
        if block_rule:
            errors.append(block_rule)
            score = 0.0
        elif quality:
            warnings = quality.get("warnings", [])
            score = quality.get("score", 1.0)

        chunk_samples = []
        for i, ch in enumerate(chunks[:3]):
            text = (ch.get("content") or "")[: _SAMPLE_MAX_CHARS]
            chunk_samples.append({
                "chunkNo": i + 1,
                "charCount": len(ch.get("content") or ""),
                "chunkType": ch.get("chunk_type", "text"),
                "sourcePage": ch.get("source_page") if ch.get("source_page") is not None else None,
                "text": text,
            })

        return {
            "schemaVersion": "v1",
            "decision": decision,
            "title": parsed.get("title", ""),
            "contentHash": content_hash,
            "parser": {
                "name": parse_mode,
                "fallbackUsed": bool(page_ranges) and len(parsed.get("raw_text", "")) == 0,
            },
            "content": {
                "charCount": len(cleaned_text),
                "pageCount": len(page_ranges),
                "sectionCount": len(sections),
                "tableCount": len(tables),
                "imageCount": len(images),
            },
            "chunks": {
                "estimatedCount": len(chunks),
                "samples": chunk_samples,
            },
            "quality": {
                "score": round(score, 4),
                "warnings": warnings,
                "errors": errors,
            },
        }

    @staticmethod
    def _assess(chunks: list[dict]) -> tuple[str, dict]:
        """基于质量检查结果给出 pass / warn / block 决策。

        预览阶段仅对明确无法有效入库的场景给 block；其余警告只观察不阻断。
        """
        warnings: list[dict] = []
        total_warning_count = 0
        for ch in chunks:
            for w in ch.get("quality_warnings", []) or []:
                total_warning_count += 1
                warnings.append(_normalize_warning(w, "warn"))
        score = sum(ch.get("quality_score", 1.0) for ch in chunks) / len(chunks)

        decision = "pass"
        if warnings:
            decision = "warn"
        return decision, {
            "score": score,
            "warnings": warnings[:20],
            "totalWarnings": total_warning_count,
        }


_WARNING_RULES = {
    "过短": "CHUNK_TOO_SHORT",
    "过长": "CHUNK_TOO_LONG",
    "噪音": "HIGH_NOISE_RATIO",
    "有效字符": "LOW_TEXT_DENSITY",
    "缺少语法特征": "CODE_NO_SYNTAX",
    "缩进混用": "CODE_MIXED_INDENT",
    "截断": "BROKEN_SENTENCE",
    "不完整": "BROKEN_SENTENCE",
    "表格行数": "FEW_TABLE_ROWS",
    "仅含问题": "FAQ_Q_WITHOUT_A",
    "重复": "DUPLICATE_CONTENT",
}


def _normalize_warning(message: str, severity: str) -> dict:
    rule_id = "QUALITY_WARNING"
    for key, value in _WARNING_RULES.items():
        if key in message:
            rule_id = value
            break
    return {"ruleId": rule_id, "severity": severity, "message": message}
