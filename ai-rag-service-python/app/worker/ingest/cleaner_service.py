"""
文档清洗服务。

设计依据：
- RAG文档处理链路设计文档（解析-清洗-分片）.md — 清洗规则与策略
- RAG平台参数需求文档.md §5 cleaning_rules — 内联代码保护、emoji标记保留、分隔线移除
"""

import logging
import re
import uuid

logger = logging.getLogger(__name__)

_INLINE_CODE_RE = re.compile(r"`([^`]+)`")


class CleanerService:
    async def clean_document(
        self,
        parsed_document: dict,
        remove_extra_whitespace: bool = True,
        cleaning_rules: dict | None = None,
        preserve_markers: list[str] | None = None,
        remove_headers_footers: bool = True,
        remove_toc_noise: bool = True,
        fix_broken_lines: bool = True,
        unify_fullwidth_chars: bool = True,
        remove_special_symbols: bool = True,
        normalize_list_markers: bool = True,
        remove_duplicate_paragraphs: bool = True,
    ) -> dict:
        """
        Args:
            cleaning_rules: {"inline_code": {"action": "keep_and_mark", "marker": "code_entity"},
                              "separator_lines": {"action": "remove"}}
            preserve_markers: emoji chars that should survive cleaning, e.g. ["✅", "⚠️", "❌"]
            其余 7 个 bool 对应模板清洗开关：默认全开，与历史无条件全量清洗行为一致；
            显式传 False 时跳过对应步骤。表格块/内联代码的保护与还原、噪声行清理、
            图片占位符替换属于结构性处理，不受开关控制，始终执行。
        """
        raw_text = parsed_document.get("raw_text", "")

        if not raw_text.strip():
            logger.warning("【清洗】跳过（原文为空）")
            cleaned_document = dict(parsed_document)
            cleaned_document["cleaned_text"] = ""
            return cleaned_document

        logger.info("【清洗】开始 | 原文长度=%d", len(raw_text))

        cleaned = raw_text

        # Pre-0: Protect inline code blocks (keep raw code paths intact)
        code_blocks: dict[str, str] = {}
        if cleaning_rules and cleaning_rules.get("inline_code", {}).get("action") == "keep_and_mark":
            cleaned, code_blocks = self._extract_inline_code(cleaned)

        # 0. Extract and protect [TABLE]...[/TABLE] blocks
        cleaned, table_blocks = self._extract_table_blocks(cleaned)

        # 1. Fix broken lines
        if fix_broken_lines:
            cleaned = self._fix_broken_lines(cleaned)

        # 2. Remove common header/footer patterns
        if remove_headers_footers:
            cleaned = self._remove_headers_footers(cleaned)

        # 3. Remove table-of-contents / directory noise
        if remove_toc_noise:
            cleaned = self._remove_toc_noise(cleaned)

        # 3b. Remove inline confidential/watermark markers（安全相关，始终执行）
        cleaned = self._remove_confidential_markers(cleaned)

        # 4. Unify full-width → half-width characters
        if unify_fullwidth_chars:
            cleaned = self._unify_fullwidth_chars(cleaned)

        # 5. Normalize whitespace
        if remove_extra_whitespace:
            cleaned = self._normalize_whitespace(cleaned)

        # 6. Remove special symbols / invisible chars / watermark artifacts
        if remove_special_symbols:
            cleaned = self._remove_special_symbols(cleaned, preserve_markers=preserve_markers)

        # 7. Normalize bullet/numbered list markers
        if normalize_list_markers:
            cleaned = self._normalize_list_markers(cleaned)

        # 8. Remove duplicate paragraphs
        if remove_duplicate_paragraphs:
            cleaned = self._remove_duplicate_paragraphs(cleaned)

        # 9. Remove empty lines that are clearly noise (watermarks, copyright, separator lines)
        cleaned = self._remove_noise_lines(cleaned, cleaning_rules=cleaning_rules)

        # 10. Replace image placeholders with descriptive markers
        cleaned = self._replace_image_placeholders(cleaned)

        # 11. Restore table blocks
        cleaned = self._restore_table_blocks(cleaned, table_blocks)

        # 12. Restore inline code blocks
        if code_blocks:
            cleaned = self._restore_inline_code(cleaned, code_blocks)

        logger.info(
            "【清洗】完成 | 清洗前=%d | 清洗后=%d | 表格块保护=%d | 内联代码保护=%d",
            len(raw_text), len(cleaned.strip()), len(table_blocks), len(code_blocks),
        )

        cleaned_document = dict(parsed_document)
        cleaned_document["cleaned_text"] = cleaned.strip()
        return cleaned_document

    # ==================== Inline Code Protection ====================

    @staticmethod
    def _extract_inline_code(text: str) -> tuple[str, dict[str, str]]:
        """Extract inline `` `code` `` blocks to placeholders, protect from downstream cleaning."""
        blocks: dict[str, str] = {}

        def replacer(m: re.Match) -> str:
            key = f"__INLINE_CODE_{uuid.uuid4().hex[:8]}__"
            code_content = m.group(1)
            blocks[key] = code_content
            return key

        return _INLINE_CODE_RE.sub(replacer, text), blocks

    @staticmethod
    def _restore_inline_code(text: str, blocks: dict[str, str]) -> str:
        """Restore inline code placeholders to original backtick-wrapped form."""
        result = text
        for key, content in blocks.items():
            result = result.replace(key, f"`{content}`")
        return result

    # ==================== Table Block Protection ====================

    _TABLE_RE = re.compile(r"\[TABLE\](.*?)\[/TABLE\]", re.DOTALL)

    @staticmethod
    def _extract_table_blocks(text: str) -> tuple[str, dict[str, str]]:
        blocks: dict[str, str] = {}
        idx = [0]

        def replacer(m: re.Match) -> str:
            key = f"__TABLE_BLOCK_{idx[0]}__"
            idx[0] += 1
            table_content = m.group(1).strip()
            blocks[key] = table_content
            return f"\n{key}\n"

        return CleanerService._TABLE_RE.sub(replacer, text), blocks

    @staticmethod
    def _restore_table_blocks(text: str, blocks: dict[str, str]) -> str:
        result = text
        for key, content in blocks.items():
            wrapped = f"\n[TABLE]\n{content}\n[/TABLE]\n"
            result = result.replace(key, wrapped)
        return result

    # ==================== Cleaning Steps ====================

    @staticmethod
    def _fix_broken_lines(text: str) -> str:
        text = text.replace("\r\n", "\n").replace("\r", "\n")
        lines = text.split("\n")
        result: list[str] = []
        buffer: list[str] = []

        for line in lines:
            stripped = line.strip()
            if not stripped:
                if buffer:
                    result.append(" ".join(buffer))
                    buffer.clear()
                result.append("")
                continue
            # 表格行（含 |）不参与行合并，保持表格结构完整
            is_table_line = "|" in stripped
            if is_table_line:
                if buffer:
                    result.append(" ".join(buffer))
                    buffer.clear()
                result.append(stripped)
                continue
            is_new_block = bool(
                re.match(r"^(?:[#]{1,6}\s|[-\*\+]\s|\d+[\.\)]\s|[A-Z][A-Z\s]{2,}$)", stripped)
                or len(stripped) < 30 and stripped.isupper()
            )
            if is_new_block and buffer:
                result.append(" ".join(buffer))
                buffer.clear()
            buffer.append(stripped)

        if buffer:
            result.append(" ".join(buffer))
        return "\n".join(result)

    @staticmethod
    def _remove_headers_footers(text: str) -> str:
        lines = text.split("\n")
        if len(lines) < 3:
            return text

        # 页码模式
        page_num_pattern = re.compile(
            r"^\s*(?:\-?\s*\d{1,4}\s*\-?|Page\s+\d+\s+of\s+\d+|第\s*\d*\s*页\s*/\s*共\s*\d*\s*页)\s*$"
        )

        # 常见页眉模式（公司名+文档编号、版权声明、文档标题重复等）
        header_patterns = [
            # 公司名称 + 文档编号: "Example Corp  DOC-002-V1.2"
            re.compile(r"^[\w\s]+\s+[A-Z]{2,}[\-\s]*[A-Z]*[\-\s]*\d{2,}[\-\s]*[Vv]?[\d\.]*\s*$"),
            # 纯文档编号: "DOC-2024-001" / "VER-3.2.1"
            re.compile(r"^[A-Z]{2,}[\-\s]\d{2,}[\-\s]*(?:[Vv]\d+[\d\.]*)?\s*$"),
            # 版权行: "Copyright © 2024 Example Corp"
            re.compile(r"^\s*(?:Copyright|©|All\s+Rights?\s+Reserved)\s*.*$", re.IGNORECASE),
            # "第X页" 独立行
            re.compile(r"^\s*第\s*\d+\s*页\s*$"),
            # 文档标题行重复（如一二级标题在页眉重复）：纯大写短行（≤60字符），无标点
            re.compile(r"^[A-Z][A-Z\s\-_/]{3,60}$"),
        ]

        filtered: list[str] = []
        for line in lines:
            stripped = line.strip()

            # 页码行
            if page_num_pattern.match(stripped):
                continue

            # 超长URL（>50字符），通常是页脚链接
            if re.match(r"^https?://\S+$", stripped) and len(stripped) > 50:
                continue

            # 常见页眉页脚模式
            is_header_footer = False
            for pat in header_patterns:
                if pat.match(stripped):
                    is_header_footer = True
                    break
            if is_header_footer:
                continue

            # 纯分隔装饰行（如 "◆ ◆ ◆"）
            if re.match(r"^[\s◆◇○●◎☆★▪▸►\-_=~*#▲△▼▽]{5,}$", stripped):
                continue

            filtered.append(line)

        return "\n".join(filtered)

    @staticmethod
    def _remove_confidential_markers(text: str) -> str:
        """移除内联保密/水印标记词（不限于行首），替换为空白。"""
        patterns = [
            re.compile(r"机密文件", re.IGNORECASE),
            re.compile(r"内部资料", re.IGNORECASE),
            re.compile(r"仅供[内参]", re.IGNORECASE),
            re.compile(r"请勿外传", re.IGNORECASE),
            re.compile(r"DO\s*NOT\s*(COPY|DISTRIBUTE)", re.IGNORECASE),
            re.compile(r"DRAFT\s*VERSION", re.IGNORECASE),
            re.compile(r"CONFIDENTIAL", re.IGNORECASE),
            re.compile(r"©\s*\d{4}\s+\S+", re.IGNORECASE),
        ]
        for pattern in patterns:
            text = pattern.sub("", text)
        # 清理可能留下的多余空白
        text = re.sub(r" {2,}", " ", text)
        return text.strip()

    @staticmethod
    def _remove_duplicate_paragraphs(text: str) -> str:
        paragraphs = text.split("\n\n")
        if len(paragraphs) <= 1:
            return text
        seen: set[str] = set()
        result: list[str] = []
        for para in paragraphs:
            stripped = para.strip()
            if not stripped:
                result.append(para)
                continue
            if len(stripped) < 20:
                result.append(para)
                continue
            norm = re.sub(r"\s+", " ", stripped).lower()
            if norm in seen:
                continue
            seen.add(norm)
            result.append(para)
        return "\n\n".join(result)

    @staticmethod
    def _remove_toc_noise(text: str) -> str:
        """移除目录噪声。

        策略改进（v2）：
        - 检测"目录"标题行开始进入 TOC 区域
        - 连续超过 3 条 TOC 特征行 → 全部移除（不只保留前 3 条）
        - TOC 特征行：含点线+页码、数字编号+点线、纯数字章节号
        - TOC 结束条件：遇到明显的正文标题（非编号行）或空行后内容变化
        """
        lines = text.split("\n")
        # 更强的目录行匹配
        toc_line_patterns = [
            # 点线 + 页码: "1.1 概述 ........... 3"
            re.compile(r"\.{3,}\s*\d+$"),
            # 前导编号 + 点线: "1.1.1  ......"
            re.compile(r"^\s*\d+(\.\d+)*\s+\.{3,}"),
            # 编号 + 空格 + 标题 + 页码: "1. 引言  5" / "1.1 概述  12"
            re.compile(r"^\s*\d+(\.\d+)*\s+\S.*\d+\s*$"),
            # 数字编号开头（短行，像目录条目）: "1.1 系统架构设计"
            re.compile(r"^\s*\d+(\.\d+){1,3}\s+\S"),
            # 罗马数字编号: "IV. Appendix"
            re.compile(r"^\s*[IVX]+\.\s+"),
        ]

        filtered: list[str] = []
        in_toc = False
        toc_buffer: list[str] = []  # 暂存目录行，确认后再决定保留/丢弃

        for line in lines:
            stripped = line.strip()

            # 检测 TOC 标题（进入目录区）
            if re.match(r"^\s*(目\s*录|Table\s+of\s+Contents|CONTENTS|目次|TOC)\s*$", stripped, re.IGNORECASE):
                in_toc = True
                toc_buffer = []
                continue

            if in_toc:
                is_toc_line = any(p.search(stripped) for p in toc_line_patterns)
                if is_toc_line:
                    toc_buffer.append(line)
                    continue
                elif stripped == "":
                    # 空行：如果已有足够多的目录行，则认为目录区结束
                    if len(toc_buffer) > 3:
                        in_toc = False
                        toc_buffer.clear()
                        # 不加这一行（空白分隔）
                        continue
                    else:
                        # 少量目录行+空行 → 可能不是真目录，保留
                        filtered.extend(toc_buffer)
                        filtered.append(line)
                        toc_buffer.clear()
                        in_toc = False
                        continue
                elif len(toc_buffer) > 3:
                    # 遇到非目录行，且之前积累了大量目录行 → 目录结束，丢弃缓冲区
                    in_toc = False
                    toc_buffer.clear()
                    filtered.append(line)
                    continue
                else:
                    # 少量疑似目录行 + 遇到明显正文 → 可能是误判，保留
                    filtered.extend(toc_buffer)
                    toc_buffer.clear()
                    in_toc = False
                    filtered.append(line)
                    continue
            else:
                # 不在目录区，但检查单行是否像孤立目录条目（少量噪声）
                is_toc_like = any(p.search(stripped) for p in toc_line_patterns[:2])  # 只用点线模式
                # 连续目录特征行计数（检测没有"目录"标题的隐式目录）
                # 单行不处理，保持原有逻辑不变
                filtered.append(line)

        # 处理末尾残留
        if toc_buffer:
            if len(toc_buffer) <= 3:
                filtered.extend(toc_buffer)
            # else: 丢弃长目录

        return "\n".join(filtered)

    @staticmethod
    def _unify_fullwidth_chars(text: str) -> str:
        result: list[str] = []
        for ch in text:
            code = ord(ch)
            if 0xFF01 <= code <= 0xFF5E:
                result.append(chr(code - 0xFEE0))
            elif code == 0x3000:
                result.append(" ")
            else:
                result.append(ch)
        return "".join(result)

    @staticmethod
    def _normalize_whitespace(text: str) -> str:
        lines = text.split("\n")
        result: list[str] = []
        for line in lines:
            normalized = re.sub(r"[ \t]+", " ", line).strip()
            result.append(normalized)
        return "\n".join(result)

    @staticmethod
    def _normalize_list_markers(text: str) -> str:
        lines = text.split("\n")
        result: list[str] = []
        for line in lines:
            stripped = line.strip()
            stripped = re.sub(r"^[•●○■□▪▫◆◇►▸]\s*", "- ", stripped)
            stripped = re.sub(r"^[–—―]\s*", "- ", stripped)
            result.append(stripped)
        return "\n".join(result)

    @staticmethod
    def _remove_noise_lines(text: str, cleaning_rules: dict | None = None) -> str:
        lines = text.split("\n")
        filtered: list[str] = []
        noise_patterns = [
            re.compile(r"^[\s_\-=~*#]{10,}$"),
            re.compile(r"^[Cc]onfidential\s*$"),
            re.compile(r"^All\s+[Rr]ights?\s+[Rr]eserved\.?\s*$"),
            # 水印/免责常见模式
            re.compile(r"^(机密|内部资料|仅供|请勿|DO\s*NOT|DRAFT|CONFIDENTIAL|内部|秘密)\s*.*$"),
            re.compile(r"^©\s*\d{4}\s*.*$"),
        ]
        # Separator lines removal (e.g. "---")
        separator_enabled = True
        if cleaning_rules and cleaning_rules.get("separator_lines", {}).get("action") != "remove":
            separator_enabled = False
        if separator_enabled:
            noise_patterns.append(re.compile(r"^[-]{3,}$"))
        for line in lines:
            stripped = line.strip()
            if any(p.match(stripped) for p in noise_patterns):
                continue
            filtered.append(line)
        return "\n".join(filtered)

    @staticmethod
    def _remove_special_symbols(text: str, preserve_markers: list[str] | None = None) -> str:
        """清理不可见字符、零宽字符、异常控制字符和无关特殊符号。

        Args:
            preserve_markers: 需要保留的 emoji 标记列表，不会被清理。如 ["✅", "⚠️", "❌"]
        """
        # 零宽字符（Zero-Width Space / Non-Joiner / Joiner 等）
        text = re.sub(r"[\u200b-\u200f\u2028-\u202f\u2060\u2061-\u2064\uFEFF]", "", text)
        # 软连字符、不间断连字符
        text = text.replace("\u00AD", "").replace("\u2011", "-")
        # 全角空格统一
        text = text.replace("\u3000", " ")
        # 常见装饰性符号（❖ ◆ ⋆ 等），保留 bullet 和用户指定的 markers
        decorative_pattern = r"[❖◆⋆☆★▪▸►◉○●◎◇]"
        if preserve_markers:
            # Remove user-specified markers from the regex set to preserve them
            safe_markers = [re.escape(m) for m in preserve_markers]
            decorative_pattern = "[" + "".join(
                ch for ch in r"❖◆⋆☆★▪▸►◉○●◎◇" if ch not in preserve_markers
            ) + "]"
            if not decorative_pattern or decorative_pattern == "[]":
                decorative_pattern = None
        if decorative_pattern:
            text = re.sub(decorative_pattern, "", text)
        # 非标准引号统一为半角双引号
        text = re.sub(r"[\u201c\u201d\u201e\u00ab\u00bb]", '"', text)
        text = re.sub(r"[\u2018\u2019\u201a\u2039\u203a]", "'", text)
        # 多余连续空格合并
        text = re.sub(r" {2,}", " ", text)
        return text

    @staticmethod
    def _replace_image_placeholders(text: str) -> str:
        """将图片占位标记替换为可检索的文本描述。"""
        # 常见的图片标记：{img} [IMAGE] [图片] Figure 1: 等
        text = re.sub(
            r"(\{img\}|\[IMAGE\]|\[图片\]|\[Figure\s*\d+\]|\[Fig\.\s*\d+\])",
            "[图片]",
            text,
            flags=re.IGNORECASE,
        )
        # Markdown 图片语法 ![...](...) → [图片: alt text]
        text = re.sub(r"!\[(.*?)\]\(.*?\)", r"[图片: \1]", text)
        # HTML img 标签
        text = re.sub(r"<img[^>]*>", "[图片]", text, flags=re.IGNORECASE)
        return text

    # ==================== Table-to-Text Conversion ====================

    @staticmethod
    def convert_table_to_text(table_text: str) -> str:
        """将结构化表格转为自然语言描述。

        支持两种输入格式：
        1. Markdown 表格（| 分隔符）
        2. [TABLE]...[/TABLE] 包裹的表格

        转换策略：
        - 提取表头行作为字段名
        - 每行数据转为 "字段名=值, ..." 格式
        - 对短表格（≤5行）逐行展开；长表格取首尾行+统计

        Returns:
            自然语言描述的表格文本，转换失败时返回原文本。
        """
        # 尝试 Markdown 表格格式
        lines = table_text.strip().split("\n")
        # 过滤空行
        lines = [l.strip() for l in lines if l.strip()]

        if len(lines) < 2:
            return table_text

        # 检测是否为表格格式（至少包含一行带 | 的行）
        has_pipes = sum(1 for l in lines if "|" in l)
        if has_pipes < 2:
            return table_text

        # 提取表头和数据行（跳过纯分隔行如 |---|---|）
        header_line = None
        data_lines: list[str] = []
        for line in lines:
            if "|" not in line:
                continue
            cells = [c.strip() for c in line.split("|")]
            cells = [c for c in cells if c]  # 去掉首尾空元素
            if not cells:
                continue
            # 判断是否为分隔行（全由 - : 空格组成）
            is_separator = all(re.match(r"^[\-:\s]+$", c) for c in cells)
            if is_separator:
                continue
            if header_line is None:
                header_line = cells
            else:
                data_lines.append(" | ".join(
                    f"{header_line[i] if i < len(header_line) else '?'}={cell}"
                    for i, cell in enumerate(cells)
                ))

        if not data_lines:
            return table_text

        # 构建自然语言描述
        header_desc = "、".join(header_line) if header_line else "字段"
        if len(data_lines) <= 5:
            rows_text = "；".join(data_lines)
            return f"[表格：{header_desc}] {rows_text}"
        else:
            first_rows = "；".join(data_lines[:2])
            last_rows = "；".join(data_lines[-2:])
            return f"[表格：{header_desc}，共{len(data_lines)}行] 前2行：{first_rows}；... 末2行：{last_rows}"
