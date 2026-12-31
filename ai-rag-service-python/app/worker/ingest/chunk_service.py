"""
文档分块服务。

设计依据：
- RAG文档处理链路设计文档（解析-清洗-分片）.md — 分块策略与参数
"""

import logging
import re

logger = logging.getLogger(__name__)

_STRATEGY_ALIAS = {
    "general": "title",
    "faq": "faq",
    "table_first": "table_first",
    "title": "title",
    "heading": "title",
    "section": "title",
    "paragraph": "paragraph",
    "para": "paragraph",
    "sentence": "paragraph",
    "qa": "faq",
    "table": "table",
    "fixed": "fixed",
    "fixed_size": "fixed",
    "whole_document": "whole_document",
    "semantic": "semantic",
    "code": "code",
    "policy": "policy",
}

# 代码文件扩展名白名单
CODE_EXTENSIONS = {
    '.py', '.java', '.js', '.ts', '.go', '.rs', '.c', '.cpp', '.h',
    '.cs', '.rb', '.php', '.swift', '.kt', '.scala', '.sql', '.sh', '.ps1',
    '.yaml', '.yml', '.toml', '.xml', '.json', '.proto', '.vue', '.css', '.html',
    '.jsx', '.tsx', '.m', '.mm', '.dart', '.r', '.pl', '.lua', '.groovy',
}

# 制度文件检测关键词（文件名）
POLICY_FILENAME_KEYWORDS = [
    "制度", "办法", "规定", "规范", "通知", "标准", "指南", "手册", "细则",
    "流程", "操作手册", "管理规程", "管理办法", "管理条例", "管理办法",
    "操作规程", "作业指导书", "应急预案",
]

# 制度文件内容模式（章节条款编号）
POLICY_CONTENT_PATTERNS = [
    r'^第[一二三四五六七八九十百千]+[章节条款]',
    r'^\d+[\.\、\)）]',
    r'^[（\(][一二三四五六七八九十]+[）\)]',
    r'^[（\(]\d+[）\)]',
]


class ChunkService:
    async def chunk_text(
        self,
        parsed_document: dict,
        chunk_strategy: str = "general",
        chunk_size: int = 1000,
        overlap_size: int = 100,
        chunk_separator: str = "\n\n",
        table_chunk_strategy: str = "",
        faq_chunk_strategy: str = "",
        title_priority_enabled: bool = True,
        file_ext: str = "",
        file_name: str = "",
        llm_endpoint: str = "",
        llm_model: str = "claude-haiku-4-5",
        llm_api_key: str = "",
        source_page_backfill: bool = False,
    ) -> list[dict]:
        source_text = parsed_document.get("cleaned_text") or parsed_document.get("raw_text", "")
        if not source_text:
            logger.warning("【分块】跳过（原文为空）")
            return []

        doc_title = parsed_document.get("title", "Imported Document")

        # 自动检测文件类型（仅当未显式指定专用策略时）
        detected_strategy = self._detect_file_type(source_text, file_ext, file_name)
        if chunk_strategy == "general" and detected_strategy:
            logger.info("【分块】自动检测文件类型 → %s | file_ext=%s | file_name=%s",
                        detected_strategy, file_ext, file_name)
            chunk_strategy = detected_strategy

        strategy = _STRATEGY_ALIAS.get(chunk_strategy.lower(), "fixed")
        separators = self._parse_separator(chunk_separator) if chunk_separator != "\n\n" else ["\n\n"]

        logger.info(
            "【分块】开始 | 策略=%s → %s | chunk_size=%d | overlap=%d | 源文本长度=%d",
            chunk_strategy, strategy, chunk_size, overlap_size, len(source_text),
        )

        if strategy == "table_first":
            table_strat = _STRATEGY_ALIAS.get(table_chunk_strategy.lower(), "table") if table_chunk_strategy else "table"
            general_strat = "title" if title_priority_enabled else "paragraph"
            result = self._chunk_table_first(
                source_text, doc_title, chunk_size, overlap_size,
                separators, table_strat, general_strat,
            )
        elif strategy == "title":
            if title_priority_enabled:
                result = self._chunk_by_title(source_text, doc_title, chunk_size, overlap_size)
            else:
                result = self._chunk_by_separator(source_text, doc_title, chunk_size, overlap_size, separators)
        elif strategy == "paragraph":
            result = self._chunk_by_separator(source_text, doc_title, chunk_size, overlap_size, separators)
        elif strategy == "faq":
            faq_strat = _STRATEGY_ALIAS.get(faq_chunk_strategy.lower(), "faq") if faq_chunk_strategy else "faq"
            result = self._chunk_by_faq(source_text, doc_title)
        elif strategy == "table":
            result = self._chunk_by_table(source_text, doc_title)
        elif strategy == "fixed":
            result = self._chunk_fixed_size(source_text, doc_title, chunk_size, overlap_size)
        elif strategy == "whole_document":
            result = self._chunk_whole_document(source_text, doc_title, chunk_size)
        elif strategy == "semantic":
            result = await self._chunk_semantic(
                source_text, doc_title, chunk_size, overlap_size,
                llm_endpoint=llm_endpoint, llm_model=llm_model, llm_api_key=llm_api_key,
            )
        elif strategy == "code":
            result = self._chunk_code(source_text, doc_title, chunk_size, overlap_size, file_ext)
        elif strategy == "policy":
            result = self._chunk_policy(source_text, doc_title, chunk_size, overlap_size)
        else:
            result = self._chunk_fixed_size(source_text, doc_title, chunk_size, overlap_size)

        # 统计各类型数量
        type_counts: dict[str, int] = {}
        for c in result:
            t = c.get("chunk_type", "text")
            type_counts[t] = type_counts.get(t, 0) + 1
        logger.info(
            "【分块】完成 | 总块数=%d | 类型分布=%s",
            len(result), type_counts,
        )

        # A2 原文位置定位（灰度开关）：为正文 chunk 回填 source_page。
        # 解析阶段已产出 page_ranges（页码→原文字符区间），此处按 chunk 正文
        # 在原文中的位置匹配页码。失败或关闭时静默跳过，不影响分块与检索。
        if source_page_backfill:
            try:
                filled = ChunkService._backfill_source_page(result, parsed_document)
                if filled:
                    logger.info("【分块】原文页码回填完成 | 回填块数=%d", filled)
            except Exception as exc:  # 防御性：元数据增强不得中断入库主链路
                logger.warning("【分块】原文页码回填跳过（内部错误）: %s", exc)

        return result

    @staticmethod
    def _backfill_source_page(chunks: list[dict], parsed_document: dict) -> int:
        """按 chunk 正文在原文中的位置回填 source_page（页码级，不改文本与分块）。

        解析产物 ``page_ranges`` 形如 ``[{"page": 1, "start": 0, "end": 820}, ...]``，
        基于 ``raw_text`` 的字符区间。分块文本来自清洗后的 ``cleaned_text``，
        字符偏移可能与原文错位，故不直接用偏移，而是取 chunk 正文的稳定片段
        在归一化后的原文中查找，再按命中位置落入的页区间确定页码。

        - 仅回填尚无 ``source_page`` 的 chunk（图片分片/结构化行已有精确页码，不覆盖）；
        - 全角→半角归一以兼容清洗步骤的字符变换；
        - 任一环节失败时跳过该 chunk，不影响其余。

        @return 实际回填的 chunk 数。
        """
        page_ranges = parsed_document.get("page_ranges") or []
        raw_text = parsed_document.get("raw_text") or ""
        if not page_ranges or not raw_text:
            return 0

        import unicodedata

        def normalize(s: str) -> str:
            # NFKC 统一全角/半角；去空白提升跨清洗步骤的匹配稳健性
            return re.sub(r"\s+", "", unicodedata.normalize("NFKC", s))

        norm_raw = normalize(raw_text)

        # 顺序扫描：每页文本按出现次序在归一化原文中定位，得到 (起点, 终点, 页码) 区间。
        # 用递增游标而非每次从头 find，避免重复文本导致定位到错误页。
        page_intervals: list[tuple[int, int, int]] = []
        cursor = 0
        for pr in page_ranges:
            page_text = raw_text[int(pr.get("start", 0)):int(pr.get("end", 0))]
            norm_page = normalize(page_text)
            if not norm_page:
                continue
            found = norm_raw.find(norm_page, cursor)
            if found < 0:
                continue
            end = found + len(norm_page)
            page_intervals.append((found, end, int(pr.get("page", 0))))
            cursor = end

        if not page_intervals:
            return 0

        filled = 0
        for chunk in chunks:
            if chunk.get("source_page") is not None:
                continue  # 图片分片/结构化行已有精确页码，不覆盖
            content = chunk.get("content") or ""
            if not content:
                continue
            anchor = normalize(content)[:60]
            if len(anchor) < 8:
                continue
            pos = norm_raw.find(anchor)
            if pos < 0:
                continue
            for start, end, page in page_intervals:
                if start <= pos < end:
                    chunk["source_page"] = page or None
                    if chunk["source_page"] is not None:
                        filled += 1
                    break
        return filled

    @staticmethod
    def _parse_separator(separator_spec: str) -> list[str]:
        if not separator_spec:
            return ["\n\n"]
        raw_parts = separator_spec.split("|")
        separators: list[str] = []
        for part in raw_parts:
            if not part:
                continue
            part = part.replace("\\n", "\n").replace("\\t", "\t").replace("\\r", "\r")
            separators.append(part)
        return separators or ["\n\n"]

    @staticmethod
    def _chunk_by_separator(text: str, doc_title: str, chunk_size: int, overlap_size: int, separators: list[str]) -> list[dict]:
        if len(separators) == 1:
            return ChunkService._chunk_by_single_separator(text, doc_title, chunk_size, overlap_size, separators[0])
        escaped = [re.escape(sep) for sep in separators]
        pattern = re.compile("|".join(f"({s})" for s in escaped))
        segments = pattern.split(text)
        segments = [s for s in segments if s is not None and s.strip()]
        return ChunkService._merge_segments(segments, doc_title, chunk_size, overlap_size, "text")

    @staticmethod
    def _chunk_by_single_separator(text: str, doc_title: str, chunk_size: int, overlap_size: int, separator: str) -> list[dict]:
        parts = text.split(separator)
        parts = [p.strip() for p in parts if p.strip()]
        if not parts:
            return [{"chunk_id": "chunk-1", "chunk_type": "text", "title": doc_title, "content": text.strip()}]
        return ChunkService._merge_segments(parts, doc_title, chunk_size, overlap_size, "text")

    @staticmethod
    def _merge_segments(segments: list[str], doc_title: str, chunk_size: int, overlap_size: int, chunk_type: str = "text") -> list[dict]:
        chunks: list[dict] = []
        idx = 1
        buffer: list[str] = []
        buffer_len = 0
        last_tail = ""
        for seg in segments:
            seg_len = len(seg)
            if buffer_len + seg_len <= chunk_size:
                buffer.append(seg)
                buffer_len += seg_len
            else:
                if buffer:
                    content = "\n\n".join(buffer)
                    chunks.append({"chunk_id": f"chunk-{idx}", "chunk_type": chunk_type, "title": doc_title, "content": content})
                    idx += 1
                # 语义回看：把上一段尾部的完整句子放到下一段开头，不再机械截 N 字符
                if last_tail and overlap_size > 0:
                    buffer = [last_tail, seg]
                else:
                    buffer = [seg]
                buffer_len = len(seg)
            # 段落本身不比 overlap 长多少时不回看，避免整段被重复到下一块
            last_tail = (ChunkService._semantic_tail(seg, overlap_size)
                         if (overlap_size > 0 and seg_len > overlap_size * 2) else "")
        if buffer:
            content = "\n\n".join(buffer)
            chunks.append({"chunk_id": f"chunk-{idx}", "chunk_type": chunk_type, "title": doc_title, "content": content})
        return chunks

    @staticmethod
    def _chunk_table_first(text: str, doc_title: str, chunk_size: int, overlap_size: int, separators: list[str], table_strat: str, general_strat: str) -> list[dict]:
        table_pattern = re.compile(r"\[TABLE\]\n(.*?)\n\[/TABLE\]", re.DOTALL)
        chunks: list[dict] = []
        idx = 1
        last_end = 0
        for m in table_pattern.finditer(text):
            before = text[last_end : m.start()].strip()
            if before:
                if general_strat == "title":
                    sub = ChunkService._chunk_by_title(before, doc_title, chunk_size, overlap_size)
                else:
                    sub = ChunkService._chunk_by_separator(before, doc_title, chunk_size, overlap_size, separators)
                for sc in sub:
                    sc["chunk_id"] = f"chunk-{idx}"
                    chunks.append(sc)
                    idx += 1
            table_content = m.group(1).strip()
            # 长表格按行拆分
            table_chunks = ChunkService._split_long_table(table_content, doc_title, idx)
            for tc in table_chunks:
                tc["chunk_id"] = f"chunk-{idx}"
                chunks.append(tc)
                idx += 1
            last_end = m.end()
        remaining = text[last_end:].strip()
        if remaining:
            if general_strat == "title":
                sub = ChunkService._chunk_by_title(remaining, doc_title, chunk_size, overlap_size)
            else:
                sub = ChunkService._chunk_by_separator(remaining, doc_title, chunk_size, overlap_size, separators)
            for sc in sub:
                sc["chunk_id"] = f"chunk-{idx}"
                chunks.append(sc)
                idx += 1
        if not chunks:
            return ChunkService._chunk_fixed_size(text, doc_title, 1000, 100)
        return chunks

    # 句末标点：句号/问号/叹号/分号/换行（含中英文），语义边界回退依据
    _SENTENCE_ENDINGS = "。！？!?；;\n"

    @staticmethod
    def _semantic_cut(text: str, floor: int, desired_end: int) -> int:
        """在 [floor, desired_end] 内找最后一个句末边界作为切点；找不到退回 desired_end。

        避免固定长度切分在句子中间硬断。floor 保证切点不会离目标太近导致块过小。
        """
        if desired_end >= len(text):
            return len(text)
        last_break = -1
        for i in range(floor, desired_end):
            if text[i] in ChunkService._SENTENCE_ENDINGS:
                last_break = i + 1
        return last_break if last_break > floor else desired_end

    @staticmethod
    def _semantic_tail(text: str, max_len: int) -> str:
        """取 text 尾部不超过 max_len 的语义完整片段（从一个句子开头起）。

        用于 overlap：不再机械地 `text[-max_len:]` 拦腰截断句子。策略：
        1. 取尾部 max_len 窗口，收集窗口内所有句末标点位置；
        2. 从后往前找第一个「其后仍有实质内容(≥4字符)」的标点，返回其后的句子；
           ——这样即使窗口以句号结尾（其后为空），也会回退到上一句的完整结尾；
        3. 窗口内无句末标点时，按空白/词边界回退；最后才按字符兜底。
        """
        if max_len <= 0 or not text:
            return ""
        if len(text) <= max_len:
            return text
        window = text[-max_len:]
        break_positions = [i for i, ch in enumerate(window) if ch in ChunkService._SENTENCE_ENDINGS]
        # 从后往前找第一个「后面还有至少 4 个字符」的句末标点
        for pos in reversed(break_positions):
            tail = window[pos + 1:].strip()
            if len(tail) >= 4:
                return tail
        # 窗口内无合适的句末边界：按空白取最后一段（英文/带空格文本）
        space_pos = max(window.rfind(" "), window.rfind("\t"))
        if space_pos > 0 and len(window) - space_pos >= 4:
            candidate = window[space_pos + 1:].strip()
            if ChunkService._has_semantic_content(candidate):
                return candidate
        # 纯数字/符号串（如订单号、流水号）无语义，不回看，避免原样 overlap 到下一块
        if not ChunkService._has_semantic_content(window):
            return ""
        # 纯中文长句无任何标点：无法对齐句子边界，按字符兜底（保持行为可预期）
        return window

    @staticmethod
    def _has_semantic_content(text: str) -> bool:
        """窗口是否含可检索语义：至少一个中文汉字或字母。纯数字/标点/空白视为无语义。"""
        for ch in text:
            if "\u4e00" <= ch <= "\u9fff" or ch.isalpha():
                return True
        return False

    @staticmethod
    def _chunk_fixed_size(text: str, doc_title: str, chunk_size: int, overlap_size: int) -> list[dict]:
        if len(text) <= chunk_size:
            return [{"chunk_id": "chunk-1", "chunk_type": "text", "title": doc_title, "content": text}]
        chunks: list[dict] = []
        idx = 1
        start = 0
        while start < len(text):
            desired_end = min(start + chunk_size, len(text))
            # 按句末边界收尾（只在后半段找，避免块过短）
            floor = start + max(chunk_size // 2, 1)
            end = ChunkService._semantic_cut(text, floor, desired_end) if desired_end < len(text) else desired_end
            content = text[start:end].strip()
            if content:
                chunks.append({"chunk_id": f"chunk-{idx}", "chunk_type": "text", "title": doc_title, "content": content})
                idx += 1
            if end >= len(text):
                break
            # 下一块起点 = 上一块尾部语义片段的起始位置，而非机械后退 overlap_size 个字符
            tail = ChunkService._semantic_tail(text[start:end], overlap_size)
            next_start = end - len(tail) if tail else end
            start = next_start if start < next_start < end else end
        return chunks

    # 平台级 whole_document 硬上限：128KB，与主流 embedding 模型 token 上限联动
    _WHOLE_DOCUMENT_SYSTEM_MAX_CHARS: int = 128 * 1024

    # whole_document 告警阈值：超过此值打 warn 日志
    _WHOLE_DOCUMENT_WARN_CHARS: int = 64 * 1024

    @staticmethod
    def _chunk_whole_document(text: str, doc_title: str, max_chars: int) -> list[dict]:
        """整文档不拆分：一文档 = 一知识单元 = 一向量。

        语义：分割会破坏知识完整性（如故障案例、业务规则），非"调大 chunkSize"。

        max_chars（来自 chunkSize 参数）重语义为"最大允许字符数"：
        - 超过 max_chars 则拒绝处理（返回空列表 + 错误日志，不做截断/切分）
        - 超过系统硬上限 _WHOLE_DOCUMENT_SYSTEM_MAX_CHARS 同样拒绝
        - 超过 _WHOLE_DOCUMENT_WARN_CHARS 打 warn 日志（提醒可能影响检索精度）
        """
        effective_max = min(max_chars, ChunkService._WHOLE_DOCUMENT_SYSTEM_MAX_CHARS)
        text_len = len(text)

        if text_len > effective_max:
            logger.error(
                "【whole_document】拒绝处理：文档过大 %d > %d chars | title=%s",
                text_len, effective_max, doc_title,
            )
            raise ValueError(
                f"Document too large for whole_document strategy: "
                f"{text_len} chars exceeds limit {effective_max} chars. "
                f"Reduce content size or use a different chunkStrategy. "
                f"title={doc_title}"
            )

        if text_len > ChunkService._WHOLE_DOCUMENT_WARN_CHARS:
            logger.warning(
                "【whole_document】文档较大，可能影响检索精度 | chars=%d | title=%s",
                text_len, doc_title,
            )

        logger.info(
            "【whole_document】整文档作为一个 chunk | chars=%d | title=%s",
            text_len, doc_title,
        )
        return [{"chunk_id": "chunk-1", "chunk_type": "text", "title": doc_title, "content": text}]

    @staticmethod
    def _chunk_by_title(text: str, doc_title: str, chunk_size: int, overlap_size: int) -> list[dict]:
        """按 Markdown 标题层级切分，并为每个 chunk 记录完整标题路径。

        与旧实现的差别：
        - 识别 #/##/### 三级标题（### 作为小节，仍归入其父节路径）；
        - 维护 (level, title) 标题栈，产出 heading_path，如「系统概述 > 核心模块 > 鉴权」；
        - 每个 chunk 带 heading_level / heading_path，供 embed 拼标题与元数据提取复用。
        """
        heading_pattern = re.compile(r"^(#{1,3})\s+(.+?)\s*#*\s*$", re.MULTILINE)
        # PPT 解析产物用 [Slide N] 标记页边界（见 PptParser）。把它识别为一级标题，
        # 让每页成为语义完整的独立 chunk，并让 heading_path 带上页码。
        slide_pattern = re.compile(r"^\[Slide\s+\d+\][ \t]*$", re.MULTILINE)
        positions: list[tuple[int, int, int, str]] = []  # (start, end, level, title)
        for m in heading_pattern.finditer(text):
            level = len(m.group(1))
            title = m.group(2).strip()
            if title:
                positions.append((m.start(), m.end(), level, title))
        for m in slide_pattern.finditer(text):
            # 该行若同时被 markdown 正则命中（不会，但防御性去重）
            if any(p[0] == m.start() for p in positions):
                continue
            label = m.group(0).strip()  # e.g. "[Slide 2]"
            positions.append((m.start(), m.end(), 1, label))
        # 所有边界必须按出现位置有序，供后续 content_end 切片使用
        positions.sort(key=lambda p: p[0])
        if not positions:
            result = ChunkService._chunk_smart(text, doc_title, chunk_size, overlap_size, "title")
            for c in result:
                c.setdefault("title", doc_title)
                c.setdefault("heading_level", 0)
                c.setdefault("heading_path", doc_title)
            return result

        def attach(chunk: dict, heading: str, path: str, level: int) -> dict:
            chunk["chunk_type"] = "title"
            chunk["title"] = heading or doc_title
            chunk["heading_level"] = level
            chunk["heading_path"] = path or doc_title
            return chunk

        chunks: list[dict] = []
        idx = 1
        heading_stack: list[tuple[int, str]] = []  # (level, title)

        def path_from_stack() -> str:
            return " > ".join(t for _, t in heading_stack) if heading_stack else doc_title

        for i, (sec_start, sec_end, level, heading) in enumerate(positions):
            # 维护标题栈：弹出层级 >= 当前级的旧标题
            while heading_stack and heading_stack[-1][0] >= level:
                heading_stack.pop()
            # 一级标题与文档标题同名时不入栈（避免「订单系统 > 订单系统 > 超时处理」）
            if not (level == 1 and heading.strip() == doc_title.strip()):
                heading_stack.append((level, heading))
            full_path = doc_title + " > " + path_from_stack() if heading_stack else doc_title

            content_end = positions[i + 1][0] if i + 1 < len(positions) else len(text)
            section_text = text[sec_end:content_end].strip()
            if not section_text:
                continue

            # 超长节：按语义切分后再逐块挂标题；表格节保持表格完整性
            need_split = len(section_text) > chunk_size or ChunkService._has_table_blocks(section_text)
            sub_chunks = (ChunkService._chunk_smart(section_text, heading, chunk_size, overlap_size, "title")
                          if need_split
                          else [{"chunk_id": f"chunk-{idx}", "chunk_type": "title",
                                 "title": heading, "content": section_text}])
            for sc in sub_chunks:
                sc["chunk_id"] = f"chunk-{idx}"
                attach(sc, heading, full_path, level)
                chunks.append(sc)
                idx += 1

        # 首个标题前的序言
        if positions[0][0] > 0:
            preamble = text[: positions[0][0]].strip()
            if preamble:
                preamble_chunks = ChunkService._chunk_smart(preamble, doc_title, chunk_size, overlap_size, "title")
                for pc in preamble_chunks:
                    pc["chunk_id"] = f"chunk-{idx}"
                    attach(pc, doc_title, doc_title, 0)
                    chunks.insert(0, pc)
                    idx += 1

        # 合并过小相邻块：仅同标题路径的才合并，保留独立小节
        chunks = ChunkService._merge_small_chunks(chunks, min_size=50, chunk_size=chunk_size,
                                                  respect_heading=True)
        # PPT：把「只有标题、几乎没有正文」的页（如「目录」「感谢观看」）并入前一块，
        # 避免按页切后产生大量无检索价值的碎片块。保留 [Slide N] 标记作为来源线索。
        if any(p[3].startswith("[Slide") for p in positions):
            chunks = ChunkService._merge_empty_slides(chunks, min_body_chars=30,
                                                      chunk_size=chunk_size)
        # 合并后重新编号，保证 chunk_id 连续
        for new_idx, c in enumerate(chunks, start=1):
            c["chunk_id"] = f"chunk-{new_idx}"
        return chunks

    @staticmethod
    def _merge_empty_slides(chunks: list[dict], min_body_chars: int = 30,
                            chunk_size: int = 1000) -> list[dict]:
        """合并 PPT 中只有标题、正文极少的幻灯片到前一个有效块。

        判定：块内容去掉首行 [Slide N] 标记与标题行后，剩余正文少于 min_body_chars，
        视为「空页」。空页并入前一块（若前块合并后不超 chunk_size 上限），并在内容中
        保留 [Slide N] 作为来源线索；页首为空页时保留原样不做丢弃。
        """
        if len(chunks) <= 1:
            return chunks

        def body_len(chunk: dict) -> int:
            lines = [l.strip() for l in chunk.get("content", "").split("\n") if l.strip()]
            # 去掉 [Slide N] 标记行与紧随其后的一行标题
            if lines and re.fullmatch(r"\[Slide\s+\d+\]", lines[0]):
                lines = lines[2:] if len(lines) > 1 else []
            return len("".join(lines))

        merged: list[dict] = []
        for c in chunks:
            if body_len(c) < min_body_chars and merged:
                prev = merged[-1]
                combined = prev["content"] + "\n\n" + c.get("content", "")
                if len(combined) <= chunk_size * 1.5:
                    prev["content"] = combined
                    continue
            merged.append(c)
        return merged

    @staticmethod
    def _merge_small_chunks(chunks: list[dict], min_size: int = 50, chunk_size: int = 1000,
                            respect_heading: bool = False) -> list[dict]:
        """合并过小的相邻块到前一个块，避免碎片。

        Args:
            respect_heading: 为 True 时只合并同一 heading_path 的相邻小块，
                             避免把不同标题小节（如 ### 鉴权 / ### 检索）吞进上一节。
        """
        if len(chunks) <= 1:
            return chunks
        merged: list[dict] = []
        for c in chunks:
            content = c.get("content", "")
            if len(content) < min_size and merged:
                prev = merged[-1]
                same_heading = (not respect_heading
                                or prev.get("heading_path") == c.get("heading_path"))
                combined = prev["content"] + "\n\n" + content
                if same_heading and len(combined) <= chunk_size * 1.5:
                    prev["content"] = combined
                    continue
            merged.append(c)
        return merged

    @staticmethod
    def _chunk_smart(text: str, doc_title: str, chunk_size: int, overlap_size: int, chunk_type: str = "text") -> list[dict]:
        """智能分片：表格优先 → 段落切分 → 行切分 → 固定长度兜底。

        避免 _chunk_fixed_size 的盲切问题——不会在表格行中间、代码块中间切断。
        """
        # Step 1: 按表格边界拆分（[TABLE] 或原生 markdown 表格），表格作为不可切割单元
        if ChunkService._has_table_blocks(text):
            return ChunkService._chunk_with_table_blocks(text, doc_title, chunk_size, overlap_size, chunk_type)

        # Step 2: 按段落切分，再合并到 chunk_size
        paragraphs = [p.strip() for p in text.split("\n\n") if p.strip()]
        if len(paragraphs) > 1:
            return ChunkService._merge_segments(paragraphs, doc_title, chunk_size, overlap_size, chunk_type)

        # Step 3: 按行切分，再合并到 chunk_size
        lines = [l.strip() for l in text.split("\n") if l.strip()]
        if len(lines) > 1:
            return ChunkService._merge_segments(lines, doc_title, chunk_size, overlap_size, chunk_type)

        # Step 4: 最后兜底——固定长度切分
        return ChunkService._chunk_fixed_size(text, doc_title, chunk_size, overlap_size)

    @staticmethod
    def _has_table_blocks(text: str) -> bool:
        """检测是否包含表格块：[TABLE] 标签或原生 markdown 表格。"""
        if "[TABLE]" in text and "[/TABLE]" in text:
            return True
        # 原生 markdown 表格: 至少 2 行含 |，其中一行含 ---
        lines = text.split("\n")
        pipe_count = 0
        has_separator = False
        for l in lines:
            if "|" in l:
                pipe_count += 1
                if "---" in l:
                    has_separator = True
        return pipe_count >= 3 and has_separator

    @staticmethod
    def _chunk_with_table_blocks(text: str, doc_title: str, chunk_size: int, overlap_size: int, chunk_type: str = "text") -> list[dict]:
        """将文本按表格边界拆分，表格作为不可切单元，文本部分按段落切分。

        支持两种表格格式：
        1. [TABLE]...[/TABLE] 标签（来自 DocxParser 等）
        2. 原生 markdown 表格（| ... | ... | 含 --- 分隔行）
        """
        # 统一提取所有表格区域（label + markdown）
        table_regions = ChunkService._find_table_regions(text)

        if not table_regions:
            # 无表格：按段落切
            return ChunkService._chunk_by_paragraph(text, doc_title, chunk_size, overlap_size, chunk_type)

        chunks: list[dict] = []
        idx = 1
        last_end = 0

        for region in table_regions:
            # 表格之前的普通文本
            before = text[last_end:region["start"]].strip()
            if before:
                before_chunks = ChunkService._chunk_by_paragraph(before, doc_title, chunk_size, overlap_size, chunk_type)
                for bc in before_chunks:
                    bc["chunk_id"] = f"chunk-{idx}"
                    chunks.append(bc)
                    idx += 1

            # 表格块
            table_content = region["content"].strip()
            table_chunks = ChunkService._split_long_table(table_content, doc_title, idx)
            for tc in table_chunks:
                tc["chunk_id"] = f"chunk-{idx}"
                chunks.append(tc)
                idx += 1

            last_end = region["end"]

        # 最后一个表格之后的剩余文本
        remaining = text[last_end:].strip()
        if remaining:
            rem_chunks = ChunkService._chunk_by_paragraph(remaining, doc_title, chunk_size, overlap_size, chunk_type)
            for rc in rem_chunks:
                rc["chunk_id"] = f"chunk-{idx}"
                chunks.append(rc)
                idx += 1

        if not chunks:
            return ChunkService._chunk_fixed_size(text, doc_title, chunk_size, overlap_size)
        return chunks

    @staticmethod
    def _find_table_regions(text: str) -> list[dict]:
        """找到文本中所有表格区域（[TABLE] 标签 + 原生 markdown 表格），返回 [(start, end, content), ...]"""
        regions: list[dict] = []

        # 1. 找 [TABLE]...[/TABLE] 区域
        tag_re = re.compile(r"\[TABLE\]\n(.*?)\n\[/TABLE\]", re.DOTALL)
        for m in tag_re.finditer(text):
            regions.append({"start": m.start(), "end": m.end(), "content": m.group(1)})

        # 2. 找原生 markdown 表格（不在 [TABLE] 内的）
        # 特征：连续行都含 |，且至少一行含 ---
        taken = set()
        for r in regions:
            taken.update(range(r["start"], r["end"]))

        lines = text.split("\n")
        line_starts: list[int] = []
        pos = 0
        for l in lines:
            line_starts.append(pos)
            pos += len(l) + 1  # +1 for \n

        i = 0
        while i < len(lines):
            # 跳过已占用的行
            line_pos = line_starts[i]
            if any(line_pos <= p < line_pos + len(lines[i]) for p in taken):
                i += 1
                continue

            if "|" in lines[i] and "---" not in lines[i]:
                # 可能是表格起始行或数据行
                # 向后找 --- 分隔行
                sep_idx = -1
                for j in range(i + 1, min(i + 3, len(lines))):
                    if "|" in lines[j] and "---" in lines[j]:
                        sep_idx = j
                        break
                if sep_idx == -1:
                    i += 1
                    continue

                # 找到分隔行，向前找表头
                header_idx = sep_idx - 1
                while header_idx >= 0 and "|" in lines[header_idx] and "---" not in lines[header_idx]:
                    header_idx -= 1
                header_idx += 1

                # 向后找表尾
                end_idx = sep_idx + 1
                while end_idx < len(lines) and "|" in lines[end_idx]:
                    end_idx += 1

                # 必须是至少 3 行（表头 + 分隔 + 数据）
                if end_idx - header_idx >= 3:
                    start_pos = line_starts[header_idx]
                    end_pos = line_starts[end_idx - 1] + len(lines[end_idx - 1])
                    content = text[start_pos:end_pos]
                    regions.append({"start": start_pos, "end": end_pos, "content": content})
                    # 标记这些行为已占用
                    for k in range(header_idx, end_idx):
                        taken.add(line_starts[k])
                    i = end_idx
                    continue
            i += 1

        # 按位置排序
        regions.sort(key=lambda r: r["start"])
        return regions

    @staticmethod
    def _chunk_by_paragraph(text: str, doc_title: str, chunk_size: int, overlap_size: int, chunk_type: str = "text") -> list[dict]:
        """按段落切分再合并。"""
        paragraphs = [p.strip() for p in text.split("\n\n") if p.strip()]
        if len(paragraphs) > 1:
            return ChunkService._merge_segments(paragraphs, doc_title, chunk_size, overlap_size, chunk_type)
        lines = [l.strip() for l in text.split("\n") if l.strip()]
        if len(lines) > 1:
            return ChunkService._merge_segments(lines, doc_title, chunk_size, overlap_size, chunk_type)
        return ChunkService._chunk_fixed_size(text, doc_title, chunk_size, overlap_size)

    @staticmethod
    def _chunk_by_faq(text: str, doc_title: str) -> list[dict]:
        qa_split = re.split(r"\n(?=(?:Q[:：]|Question[:：]|问[:：]|【[问Q]】))", text, flags=re.IGNORECASE)
        chunks: list[dict] = []
        idx = 1
        for block in qa_split:
            block = block.strip()
            if not block:
                continue
            q_match = re.match(
                r"(?:Q[:：]|Question[:：]|问[:：]|【[问Q]】)\s*(.+?)(?:\n(?:A[:：]|Answer[:：]|答[:：]|【[答A]】)\s*(.+))?$",
                block, re.DOTALL | re.IGNORECASE,
            )
            if q_match:
                question = q_match.group(1).strip()
                answer = q_match.group(2).strip() if q_match.group(2) else ""
                content = f"Q: {question}\nA: {answer}" if answer else f"Q: {question}"
                chunks.append({"chunk_id": f"chunk-{idx}", "chunk_type": "faq", "title": question[:80], "content": content})
            else:
                chunks.append({"chunk_id": f"chunk-{idx}", "chunk_type": "faq", "title": block[:80], "content": block})
            idx += 1
        if not chunks:
            return ChunkService._chunk_fixed_size(text, doc_title, 1000, 100)
        return chunks

    @staticmethod
    def _chunk_by_table(text: str, doc_title: str) -> list[dict]:
        """表格专项分片：长表格按行拆分，避免超过 chunk_size 导致 embedding 质量下降。"""
        table_pattern = re.compile(r"\[TABLE\]\n(.*?)\n\[/TABLE\]", re.DOTALL)
        chunks: list[dict] = []
        idx = 1
        last_end = 0
        for m in table_pattern.finditer(text):
            before = text[last_end : m.start()].strip()
            if before:
                for para in before.split("\n\n"):
                    para = para.strip()
                    if para:
                        chunks.append({"chunk_id": f"chunk-{idx}", "chunk_type": "text", "title": doc_title, "content": para})
                        idx += 1
            table_content = m.group(1).strip()
            # 长表格按行拆分（每行带表头）
            table_chunks = ChunkService._split_long_table(table_content, doc_title, idx)
            for tc in table_chunks:
                tc["chunk_id"] = f"chunk-{idx}"
                chunks.append(tc)
                idx += 1
            last_end = m.end()
        remaining = text[last_end:].strip()
        if remaining:
            for para in remaining.split("\n\n"):
                para = para.strip()
                if para:
                    chunks.append({"chunk_id": f"chunk-{idx}", "chunk_type": "text", "title": doc_title, "content": para})
                    idx += 1
        if not chunks:
            return ChunkService._chunk_fixed_size(text, doc_title, 1000, 100)
        return chunks

    @staticmethod
    def _split_long_table(table_text: str, doc_title: str, start_idx: int) -> list[dict]:
        """长表格智能拆分：超过 800 字符的表格按行切割，每行携带列名。"""
        MAX_TABLE_CHARS = 800
        if len(table_text) <= MAX_TABLE_CHARS:
            return [{"chunk_id": f"chunk-{start_idx}", "chunk_type": "table", "title": f"{doc_title} - Table", "content": table_text}]

        rows = table_text.strip().split("\n")
        if len(rows) <= 2:
            return [{"chunk_id": f"chunk-{start_idx}", "chunk_type": "table", "title": f"{doc_title} - Table", "content": table_text}]

        # 拆分行：检测表头行（首行或含 | 的行作为列名）
        header_row = rows[0]
        # 检查是否为 markdown 表头分隔行（| --- | --- |）
        is_markdown = "---" in rows[1] if len(rows) > 1 else False
        data_start = 2 if is_markdown else 1

        chunks: list[dict] = []
        buffer: list[str] = [header_row]
        if is_markdown:
            buffer.append(rows[1])  # 保留分隔行
        buffer_len = sum(len(r) for r in buffer)
        idx = start_idx

        for i in range(data_start, len(rows)):
            row = rows[i]
            row_len = len(row)
            if buffer_len + row_len > MAX_TABLE_CHARS and len(buffer) > (2 if is_markdown else 1):
                content = "\n".join(buffer)
                chunks.append({"chunk_id": f"chunk-{idx}", "chunk_type": "table",
                               "title": f"{doc_title} - Table (rows {i - len(buffer) + (2 if is_markdown else 1)}-{i - 1})",
                               "content": content})
                idx += 1
                # 新分片保留表头
                buffer = [header_row]
                if is_markdown:
                    buffer.append(rows[1])
                buffer_len = sum(len(r) for r in buffer)
            buffer.append(row)
            buffer_len += row_len

        if len(buffer) > (2 if is_markdown else 1):
            content = "\n".join(buffer)
            chunks.append({"chunk_id": f"chunk-{idx}", "chunk_type": "table",
                           "title": f"{doc_title} - Table (rows {data_start + 1}-{len(rows)})",
                           "content": content})

        return chunks if chunks else [
            {"chunk_id": f"chunk-{start_idx}", "chunk_type": "table", "title": f"{doc_title} - Table", "content": table_text}
        ]

    # ═══════════════════════════════════════════════════════════
    # 文件类型自动检测
    # ═══════════════════════════════════════════════════════════

    @staticmethod
    def _detect_file_type(text: str, file_ext: str = "", file_name: str = "") -> str:
        """检测文件类型，返回 'code'、'policy'、'title' 或空字符串。

        检测优先级：结构标记（[Slide N]） > 扩展名 > 内容启发式 > 文件名关键词。
        """
        ext = file_ext.lower() if file_ext else ""
        fname = file_name.lower() if file_name else ""

        # 0. PPT 解析器产出的 [Slide N] 是强结构标记：优先按标题（页）切分，
        #    避免被内容里的"参数/限流"等词误判成 policy/faq 而丢掉页边界。
        if re.search(r"^\[Slide\s+\d+\][ \t]*$", text, re.MULTILINE):
            return "title"

        # 1. 扩展名匹配代码文件
        if ext in CODE_EXTENSIONS:
            # 二次确认：内容确实像代码
            if ChunkService._is_code_content(text):
                return "code"
            # 即使内容不像代码，扩展名是代码扩展名也按代码处理
            return "code"

        # 2. 内容启发式检测代码
        if ChunkService._is_code_content(text) and ext not in ('.md', '.txt', '.rst', '.adoc'):
            return "code"

        # 3. 制度文件检测
        if ChunkService._is_policy_document(text, fname):
            return "policy"

        return ""

    @staticmethod
    def _is_code_content(text: str) -> bool:
        """启发式判断文本是否为代码内容。

        规则：超过 40% 的非空行匹配代码特征模式。
        """
        if not text:
            return False

        code_patterns = [
            r'^\s*(import\s+|from\s+\S+\s+import\s+|package\s+|#include\s+|using\s+namespace\s+|'
            r'def\s+|class\s+|public\s+|private\s+|protected\s+|function\s+|const\s+|let\s+|'
            r'var\s+|export\s+|require\s*\(|module\.exports|@Override|@Autowired)',
            r'^\s*//', r'^\s*/\*', r'^\s*\}', r'^\s*\{',
            r'^\s*</', r'^\s*/>', r'^\s*<[A-Z]',
            r'^\s*@\w+',
            r'^\s*return\s',
        ]

        lines = text.split('\n')
        if len(lines) < 3:
            return False

        non_empty = [l for l in lines if l.strip()]
        if not non_empty:
            return False

        code_lines = 0
        for line in non_empty:
            for pat in code_patterns:
                if re.match(pat, line):
                    code_lines += 1
                    break

        ratio = code_lines / len(non_empty)
        return ratio > 0.4

    @staticmethod
    def _is_policy_document(text: str, file_name: str = "") -> bool:
        """检测是否为制度文件。

        条件：文件名包含制度关键词，或内容中有 >= 3 处章节条款编号。
        """
        # 文件名关键词匹配
        if file_name:
            for kw in POLICY_FILENAME_KEYWORDS:
                if kw in file_name:
                    return True

        # 内容模式匹配：章节条款编号
        match_count = 0
        for line in text.split('\n')[:200]:  # 只检查前 200 行
            for pat in POLICY_CONTENT_PATTERNS:
                if re.match(pat, line.strip()):
                    match_count += 1
                    break
            if match_count >= 3:
                return True

        return False

    # ═══════════════════════════════════════════════════════════
    # 语义边界切片 (Phase 2 item 8.10)
    # ═══════════════════════════════════════════════════════════

    @staticmethod
    async def _chunk_semantic(
        text: str,
        doc_title: str,
        chunk_size: int,
        overlap_size: int,
        llm_endpoint: str = "",
        llm_model: str = "claude-haiku-4-5",
        llm_api_key: str = "",
    ) -> list[dict]:
        """基于 LLM 的语义边界切片。

        流程：
        1. 按段落切分 → 合并超短段落
        2. SemanticSplitter 调用 LLM 检测语义边界
        3. 按语义边界收集段落组 → 超长组递归 _chunk_by_title 子分割
        4. LLM 不可用时自动降级为 paragraph 策略
        """
        # Step 1: 按双换行切段落
        paragraphs = [p.strip() for p in text.split("\n\n") if p.strip()]
        if len(paragraphs) < 3:
            logger.info("【语义切分】段落数 < 3，降级为 paragraph 策略")
            return ChunkService._chunk_by_paragraph(text, doc_title, chunk_size, overlap_size, "text")

        # Step 2: 语义边界检测
        if not llm_endpoint:
            logger.info("【语义切分】未配置 LLM endpoint，降级为 paragraph 策略")
            return ChunkService._chunk_by_paragraph(text, doc_title, chunk_size, overlap_size, "text")

        try:
            from app.worker.ingest.semantic_splitter import SemanticSplitter
            splitter = SemanticSplitter(
                llm_endpoint=llm_endpoint,
                llm_model=llm_model,
                llm_api_key=llm_api_key,
            )
            result = await splitter.detect_boundaries(paragraphs)
        except Exception as e:
            logger.warning("【语义切分】SemanticSplitter 初始化/调用失败，降级为 paragraph | error=%s",
                           str(e)[:200])
            return ChunkService._chunk_by_paragraph(text, doc_title, chunk_size, overlap_size, "text")

        if result.degraded:
            logger.info("【语义切分】降级: %s，使用 paragraph 策略", result.degrade_reason)
            return ChunkService._chunk_by_paragraph(text, doc_title, chunk_size, overlap_size, "text")

        # Step 3: 按语义边界分组段落
        boundaries = sorted(result.boundaries)
        groups: list[list[str]] = []
        start = 0
        for b in boundaries:
            if b + 1 > start:  # b 是"在 b 之后切分"的位置
                groups.append(paragraphs[start : b + 1])
                start = b + 1
        if start < len(paragraphs):
            groups.append(paragraphs[start:])

        if not groups:
            return ChunkService._chunk_by_paragraph(text, doc_title, chunk_size, overlap_size, "text")

        # Step 4: 每组生成 chunk，超长组递归子分割
        chunks: list[dict] = []
        idx = 1

        for group in groups:
            group_text = "\n\n".join(group)
            if len(group_text) <= chunk_size:
                # 过小的语义块合并处理在 _merge_small_chunks 中统一处理
                chunks.append({
                    "chunk_id": f"chunk-{idx}",
                    "chunk_type": "semantic",
                    "title": doc_title,
                    "content": group_text,
                })
                idx += 1
            else:
                # 超长语义块：递归按标题子分割
                sub_chunks = ChunkService._chunk_by_title(group_text, doc_title, chunk_size, overlap_size)
                for sc in sub_chunks:
                    sc["chunk_id"] = f"chunk-{idx}"
                    sc["chunk_type"] = "semantic"
                    chunks.append(sc)
                    idx += 1

        # 后处理：合并过小的块
        chunks = ChunkService._merge_small_chunks(chunks, min_size=50, chunk_size=chunk_size)

        # 修正 chunk_id 使序号连续
        for i, c in enumerate(chunks):
            c["chunk_id"] = f"chunk-{i + 1}"

        if not chunks:
            return ChunkService._chunk_by_paragraph(text, doc_title, chunk_size, overlap_size, "text")

        return chunks

    # ═══════════════════════════════════════════════════════════
    # 代码文件专项切片 (Phase 2 item 8.11)
    # ═══════════════════════════════════════════════════════════

    @staticmethod
    def _chunk_code(
        text: str,
        doc_title: str,
        chunk_size: int,
        overlap_size: int,
        file_ext: str = "",
    ) -> list[dict]:
        """代码文件专项切片：按函数/类边界切分，保留缩进和空行。

        流程：
        1. 检测语言
        2. 按函数/类定义行边界 + 空行分隔切分代码块
        3. 合并小块（import 块、小函数）
        4. 超长函数按行子分割（带上下文）
        """
        language = ChunkService._detect_code_language(text, file_ext)

        # Step 1: 切分代码单元
        code_units = ChunkService._split_code_units(text, language)

        if not code_units:
            # Fallback: 按空行切分
            blocks = [b.strip() for b in re.split(r'\n\n+', text) if b.strip()]
            if blocks:
                return ChunkService._merge_segments(blocks, doc_title, chunk_size, overlap_size, "code")
            return ChunkService._chunk_fixed_size(text, doc_title, chunk_size, overlap_size)

        # Step 2: 合并小块（import 块、小函数 < chunk_size/3）
        min_unit_size = max(chunk_size // 3, 1)
        merged_units = ChunkService._merge_code_units(code_units, min_unit_size, chunk_size)

        # Step 3: 生成 chunks
        chunks: list[dict] = []
        idx = 1
        for unit in merged_units:
            unit_text = unit["content"]
            if len(unit_text) <= chunk_size:
                chunks.append({
                    "chunk_id": f"chunk-{idx}",
                    "chunk_type": "code",
                    "title": f"{doc_title} - {unit.get('code_block_type', 'block')}",
                    "content": unit_text,
                    "language": language,
                    "code_block_type": unit.get("code_block_type", "block"),
                })
                idx += 1
            else:
                # 超长函数：按行子分割，每段带缩进上下文
                sub_chunks = ChunkService._split_long_code_block(
                    unit_text, f"{doc_title} - {unit.get('code_block_type', 'block')}",
                    chunk_size, overlap_size, language,
                )
                for sc in sub_chunks:
                    sc["chunk_id"] = f"chunk-{idx}"
                    sc["chunk_type"] = "code"
                    sc["language"] = language
                    sc["code_block_type"] = unit.get("code_block_type", "block")
                    chunks.append(sc)
                    idx += 1

        # 修正 chunk_id
        for i, c in enumerate(chunks):
            c["chunk_id"] = f"chunk-{i + 1}"

        if not chunks:
            return ChunkService._chunk_fixed_size(text, doc_title, chunk_size, overlap_size)

        return chunks

    @staticmethod
    def _detect_code_language(text: str, file_ext: str = "") -> str:
        """从扩展名检测编程语言。"""
        lang_map = {
            '.py': 'python', '.java': 'java', '.js': 'javascript', '.ts': 'typescript',
            '.go': 'go', '.rs': 'rust', '.c': 'c', '.cpp': 'cpp', '.h': 'c',
            '.cs': 'csharp', '.rb': 'ruby', '.php': 'php', '.swift': 'swift',
            '.kt': 'kotlin', '.scala': 'scala', '.sql': 'sql', '.sh': 'bash',
            '.ps1': 'powershell', '.yaml': 'yaml', '.yml': 'yaml', '.toml': 'toml',
            '.xml': 'xml', '.json': 'json', '.proto': 'protobuf', '.vue': 'vue',
            '.css': 'css', '.html': 'html', '.jsx': 'jsx', '.tsx': 'tsx',
            '.m': 'objc', '.mm': 'objc', '.dart': 'dart', '.r': 'r',
            '.pl': 'perl', '.lua': 'lua', '.groovy': 'groovy',
        }
        if file_ext:
            return lang_map.get(file_ext, 'unknown')
        return 'unknown'

    @staticmethod
    def _split_code_units(text: str, language: str) -> list[dict]:
        """按函数/类/import 边界切分代码。

        检测行首的 def/class/public/private/function 等关键声明。
        """
        lines = text.split('\n')

        # 语言特定的声明模式
        declaration_patterns = {
            'python': re.compile(r'^(def\s+|class\s+|@\w+|import\s+|from\s+\S+\s+import\s+)'),
            'java': re.compile(r'^\s*(public\s+|private\s+|protected\s+|class\s+|interface\s+|'
                               r'@\w+|import\s+|package\s+)'),
            'javascript': re.compile(r'^\s*(function\s+|class\s+|const\s+\w+\s*=\s*(\(|function|class)|'
                                     r'export\s+|import\s+|module\.exports)'),
            'typescript': re.compile(r'^\s*(function\s+|class\s+|interface\s+|type\s+|enum\s+|'
                                     r'export\s+|import\s+|const\s+\w+\s*:\s*.*=)'),
            'go': re.compile(r'^\s*(func\s+|type\s+|import\s+|package\s+|var\s+|const\s+)'),
            'rust': re.compile(r'^\s*(fn\s+|struct\s+|impl\s+|trait\s+|enum\s+|mod\s+|use\s+|pub\s+)'),
        }

        # 通用 fallback 模式
        generic_pattern = re.compile(
            r'^\s*(def\s+|class\s+|public\s+|private\s+|protected\s+|function\s+|'
            r'export\s+|import\s+|package\s+|interface\s+|#include\s+|using\s+|'
            r'@\w+|func\s+|fn\s+|struct\s+|impl\s+|trait\s+)'
        )

        decl_pattern = declaration_patterns.get(language, generic_pattern)

        # 找声明行位置
        decl_positions: list[tuple[int, str]] = []  # (line_index, block_type)
        for i, line in enumerate(lines):
            m = decl_pattern.match(line)
            if m:
                matched = m.group(1).strip().rstrip(':')
                # 分类
                if matched in ('import', 'from', 'package', 'using', 'use', '#include', 'require'):
                    block_type = 'import'
                elif matched in ('class', 'interface', 'struct', 'trait', 'impl', 'enum'):
                    block_type = 'class'
                elif matched.startswith('@'):
                    block_type = 'decorator'
                elif matched in ('export', 'module.exports'):
                    block_type = 'export'
                else:
                    block_type = 'function'
                decl_positions.append((i, block_type))

        if not decl_positions:
            # 无声明行，整段作为一个单元
            return [{"content": text, "code_block_type": "block"}]

        # 按声明边界切分
        units: list[dict] = []

        # 第一个声明之前的代码（通常是 shebang、注释、或空白）
        if decl_positions[0][0] > 0:
            preamble = '\n'.join(lines[:decl_positions[0][0]]).strip()
            if preamble:
                units.append({"content": preamble, "code_block_type": "preamble"})

        for i, (line_idx, block_type) in enumerate(decl_positions):
            next_line_idx = decl_positions[i + 1][0] if i + 1 < len(decl_positions) else len(lines)
            block_lines = lines[line_idx:next_line_idx]
            block_text = '\n'.join(block_lines)

            # 装饰器行合并到下一个声明
            if block_type == 'decorator' and i + 1 < len(decl_positions):
                continue

            units.append({"content": block_text, "code_block_type": block_type})

        return units

    @staticmethod
    def _merge_code_units(units: list[dict], min_size: int, max_size: int) -> list[dict]:
        """合并代码单元：import 块合并、小函数合并到相邻块。"""
        if len(units) <= 1:
            return units

        merged: list[dict] = []
        buffer: list[str] = []
        buffer_type = "text"
        buffer_len = 0

        def _flush_buffer():
            nonlocal buffer, buffer_type, buffer_len
            if buffer:
                merged.append({
                    "content": "\n\n".join(buffer),
                    "code_block_type": buffer_type,
                })
                buffer = []
                buffer_type = "text"
                buffer_len = 0

        for unit in units:
            content = unit["content"]
            block_type = unit.get("code_block_type", "block")
            content_len = len(content)

            # Import 块总是合并到一起
            if block_type in ('import', 'preamble'):
                if buffer_type in ('import', 'preamble'):
                    buffer.append(content)
                    buffer_len += content_len
                    buffer_type = 'import'
                else:
                    _flush_buffer()
                    buffer.append(content)
                    buffer_len = content_len
                    buffer_type = 'import'
                continue

            # 小函数/类：合并到前一个块
            if content_len < min_size and merged:
                prev = merged[-1]
                combined = prev["content"] + "\n\n" + content
                if len(combined) <= max_size:
                    prev["content"] = combined
                    continue

            _flush_buffer()
            buffer.append(content)
            buffer_len = content_len
            buffer_type = block_type

        _flush_buffer()
        return merged

    @staticmethod
    def _split_long_code_block(
        text: str, title: str, chunk_size: int, overlap_size: int, language: str = "unknown",
    ) -> list[dict]:
        """超长代码块按行子分割，保留缩进上下文。"""
        lines = text.split('\n')
        if len(lines) <= 1 or len(text) <= chunk_size:
            return [{"chunk_id": "chunk-1", "chunk_type": "code",
                     "title": title, "content": text, "language": language}]

        # 检测公共缩进（最小行首空白数）
        indent_sizes = []
        for line in lines:
            if line.strip():
                indent_sizes.append(len(line) - len(line.lstrip()))
        base_indent = min(indent_sizes) if indent_sizes else 0

        # 首行作为上下文保留（通常是声明行）
        header_lines = [lines[0]]
        header_len = len(lines[0])

        chunks: list[dict] = []
        buffer: list[str] = list(header_lines)
        buffer_len = header_len
        idx = 1

        for line in lines[1:]:
            line_len = len(line)
            if buffer_len + line_len + 1 <= chunk_size - 50:  # 预留 50 字符余量
                buffer.append(line)
                buffer_len += line_len + 1
            else:
                content = "\n".join(buffer)
                chunks.append({
                    "chunk_id": f"chunk-{idx}",
                    "chunk_type": "code",
                    "title": title,
                    "content": content,
                    "language": language,
                })
                idx += 1
                # 新缓冲区：保留声明行 + 续行
                buffer = list(header_lines)
                if overlap_size > 0:
                    # 重叠：前一块的最后几行
                    overlap_lines = buffer[:-max(1, chunk_size // 10)][-max(1, overlap_size // 80):]
                    buffer = list(header_lines) + overlap_lines
                buffer.append(line)
                buffer_len = sum(len(l) for l in buffer) + len(buffer) - 1

        if len(buffer) > len(header_lines):
            content = "\n".join(buffer)
            chunks.append({
                "chunk_id": f"chunk-{idx}",
                "chunk_type": "code",
                "title": title,
                "content": content,
                "language": language,
            })

        return chunks if chunks else [
            {"chunk_id": "chunk-1", "chunk_type": "code",
             "title": title, "content": text, "language": language}
        ]

    # ═══════════════════════════════════════════════════════════
    # 制度文件专项切片 (Phase 2 item 8.11)
    # ═══════════════════════════════════════════════════════════

    @staticmethod
    def _chunk_policy(
        text: str,
        doc_title: str,
        chunk_size: int,
        overlap_size: int,
    ) -> list[dict]:
        """制度文件专项切片：按"第X条/章/节"边界切分。

        识别层级：第X章 > 第X节 > 第X条 > 款/项。
        每个"第X条"作为基本单元，连续多条合并至接近 chunk_size。
        章标题与第一条合并，款/项与所属条款合并。
        """
        # Step 1: 识别条款边界
        clause_pattern = re.compile(
            r'((?:^|\n)\s*(?:第[一二三四五六七八九十百千]+[章节条款]|'
            r'\d+[\.\、\)）]\s*\S+|'
            r'[（\(][一二三四五六七八九十\d]+[）\)]\s*\S+))',
        )

        # 找到所有条款边界位置
        positions: list[tuple[int, str]] = []  # (char_position, clause_text)
        for m in clause_pattern.finditer(text):
            clause_text = m.group(1).strip()
            # 去掉开头的换行
            clause_text = clause_text.lstrip('\n').strip()
            positions.append((m.start(), clause_text))

        if not positions:
            # 无条款结构，退化为 paragraph 策略
            logger.info("【制度文件切分】未识别到条款结构，降级为 paragraph 策略")
            return ChunkService._chunk_by_paragraph(text, doc_title, chunk_size, overlap_size, "policy_clause")

        # Step 2: 按条款边界切分段落
        clauses: list[dict] = []  # {clause_type, clause_number, content}
        for i, (pos, heading) in enumerate(positions):
            content_start = text.find('\n', pos) if i < len(positions) else pos
            if content_start == -1:
                content_start = pos + len(heading)
            else:
                content_start = content_start + 1  # 跳过换行符

            content_end = positions[i + 1][0] if i + 1 < len(positions) else len(text)
            content = text[content_start:content_end].strip()

            # 判定层级
            if '章' in heading:
                clause_type = 'chapter'
            elif '节' in heading:
                clause_type = 'section'
            elif '条' in heading:
                clause_type = 'article'
            else:
                clause_type = 'clause'

            clauses.append({
                "clause_type": clause_type,
                "clause_number": heading,
                "content": content,
            })

        if not clauses:
            return ChunkService._chunk_by_paragraph(text, doc_title, chunk_size, overlap_size, "policy_clause")

        # Step 3: 合并：章标题 + 第一条，款/项 + 所属条款
        merged_clauses = ChunkService._merge_policy_clauses(clauses, chunk_size)

        # Step 4: 生成 chunks
        chunks: list[dict] = []
        idx = 1

        for mc in merged_clauses:
            clause_text_parts = [mc["clause_number"]]
            if mc.get("content"):
                clause_text_parts.append(mc["content"])
            full_text = "\n".join(clause_text_parts)

            if len(full_text) <= chunk_size:
                chunks.append({
                    "chunk_id": f"chunk-{idx}",
                    "chunk_type": "policy_clause",
                    "title": f"{doc_title} - {mc['clause_number']}",
                    "content": full_text,
                    "clause_type": mc.get("clause_type", "article"),
                    "clause_number": mc.get("clause_number", ""),
                })
                idx += 1
            else:
                # 超长条款：按段落子分割
                sub_paras = [p.strip() for p in mc.get("content", "").split("\n\n") if p.strip()]
                if len(sub_paras) > 1:
                    sub_units = [f"{mc['clause_number']}\n{p}" for p in sub_paras]
                    sub_chunks = ChunkService._merge_segments(
                        sub_units, doc_title, chunk_size, overlap_size, "policy_clause",
                    )
                else:
                    # 单段超长：按固定大小切
                    sub_chunks = ChunkService._chunk_fixed_size(
                        full_text, doc_title, chunk_size, overlap_size,
                    )
                    for sc in sub_chunks:
                        sc["chunk_type"] = "policy_clause"

                for sc in sub_chunks:
                    sc["chunk_id"] = f"chunk-{idx}"
                    sc["clause_type"] = mc.get("clause_type", "article")
                    sc["clause_number"] = mc.get("clause_number", "")
                    chunks.append(sc)
                    idx += 1

        # 修正 chunk_id
        for i, c in enumerate(chunks):
            c["chunk_id"] = f"chunk-{i + 1}"

        if not chunks:
            return ChunkService._chunk_by_paragraph(text, doc_title, chunk_size, overlap_size, "policy_clause")

        return chunks

    @staticmethod
    def _merge_policy_clauses(clauses: list[dict], chunk_size: int) -> list[dict]:
        """合并制度条款：章标题与第一条合并，连续多条合并至接近 chunk_size。"""
        if not clauses:
            return []

        merged: list[dict] = []
        buffer = None  # 当前累积的条款 {clause_number, clause_type, content, parts}

        def _flush():
            nonlocal buffer
            if buffer:
                parts_text = "\n".join(buffer["parts"])
                merged.append({
                    "clause_number": buffer["clause_number"],
                    "clause_type": buffer["clause_type"],
                    "content": parts_text,
                })
                buffer = None

        for clause in clauses:
            clause_num = clause.get("clause_number", "")
            clause_type = clause.get("clause_type", "article")
            clause_content = clause.get("content", "")

            part_text = f"{clause_num}\n{clause_content}" if clause_content else clause_num
            part_len = len(part_text)

            # 章标题：总是与下一条合并（不独立成块）
            if clause_type == 'chapter':
                if buffer:
                    _flush()
                buffer = {
                    "clause_number": clause_num,
                    "clause_type": "chapter",
                    "content": clause_content,
                    "parts": [part_text],
                }
                continue

            # 节标题：总是与下一条合并
            if clause_type == 'section':
                if buffer and buffer["clause_type"] in ('chapter', 'section'):
                    # 合并到前面的章/节
                    buffer["parts"].append(part_text)
                    buffer["clause_number"] = f"{buffer['clause_number']} {clause_num}"
                    buffer["clause_type"] = "section"
                    continue
                elif buffer:
                    _flush()
                buffer = {
                    "clause_number": clause_num,
                    "clause_type": "section",
                    "content": clause_content,
                    "parts": [part_text],
                }
                continue

            # 条/款/项：尝试合并到 buffer
            if buffer:
                current_total = sum(len(p) for p in buffer["parts"])
                if current_total + part_len + 1 <= chunk_size:
                    buffer["parts"].append(part_text)
                    # 更新标题为第一条 + 最后一条
                    first_num = buffer["clause_number"].split(' ')[0] if ' ' in buffer["clause_number"] else buffer["clause_number"]
                    # 保持 clause_number 覆盖范围
                    buffer["clause_number"] = f"{first_num} ~ {clause_num}"
                    continue
                else:
                    _flush()

            # 单个条款就超过 chunk_size：独立成块
            buffer = {
                "clause_number": clause_num,
                "clause_type": clause_type,
                "content": clause_content,
                "parts": [part_text],
            }
            _flush()

        _flush()
        return merged
