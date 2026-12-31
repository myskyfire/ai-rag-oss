import importlib.util
import inspect
import logging
import os
import re
from collections.abc import Mapping
from pathlib import Path

logger = logging.getLogger(__name__)

# L2 扩展点：外部解析器可放入该目录（环境变量覆盖），构造 ParserRegistry 时自动发现。
# 约定：模块内定义 BaseParser 子类，并用类属性 SUPPORTED_MODES = ("mode1", "mode2") 声明支持的解析模式。
DEFAULT_EXTENSIONS_DIR = "extensions/parsers"


# ============ PDF 扫描页判定（借鉴 WeKnora pdf_parser.py）============
# 核心：判定"是不是扫描页"的主信号是**图片覆盖面积占比**，不是字符数。
# 扫描件常带一层低质量/OCR 生成的嵌入文字层；只看 extract_text() 是否为空
# 会把乱码文字层当正文入库。原生数字页图片占比 ~0.0-0.05，扫描页 ~1.0，
# 0.5 留出足够安全边界。逐页独立判定，天然支持混合 PDF。
def _env_float(name: str, default: float) -> float:
    try:
        return float(os.getenv(name, "").strip() or default)
    except (ValueError, TypeError):
        return default


def _env_bool(name: str, default: bool) -> bool:
    raw = os.getenv(name)
    if raw is None:
        return default
    return raw.strip().lower() in ("1", "true", "yes", "on")


SCAN_IMAGE_AREA_RATIO = _env_float("RAG_PDF_SCAN_IMAGE_RATIO", 0.5)
SCAN_MIN_CHARS_PER_PAGE = 10
LOW_TEXT_IMAGE_RATIO = 0.1


def page_image_area_ratio(page) -> float:
    """页面中被图片对象覆盖的面积占比（pdfplumber page）。

    重叠图片可能让占比 > 1.0；调用方只与阈值比较，无碍。
    任何异常都按 0.0 处理（判为文本页），绝不因判定失败阻断解析。
    """
    try:
        page_area = float(page.width) * float(page.height)
        if page_area <= 0:
            return 0.0
        image_area = 0.0
        for im in (getattr(page, "images", None) or []):
            try:
                x0 = float(im.get("x0", 0) or 0)
                x1 = float(im.get("x1", 0) or 0)
                top = float(im.get("top", 0) or 0)
                bottom = float(im.get("bottom", 0) or 0)
                image_area += abs((x1 - x0) * (bottom - top))
            except Exception:  # noqa: BLE001 - 单张图片几何异常跳过
                continue
        return image_area / page_area
    except Exception:  # noqa: BLE001 - 判定失败保守判为文本页
        return 0.0


def classify_pdf_page(image_area_ratio: float, text_len: int) -> str:
    """把单个 PDF 页判为 "scanned" 或 "text"。

    - 图片面积占比 >= SCAN_IMAGE_AREA_RATIO  → scanned（主信号）
    - 文字层稀疏(< SCAN_MIN_CHARS_PER_PAGE) 且有一定图片(>= LOW_TEXT_IMAGE_RATIO) → scanned
    - 其余 → text
    """
    if image_area_ratio >= SCAN_IMAGE_AREA_RATIO:
        return "scanned"
    if text_len < SCAN_MIN_CHARS_PER_PAGE and image_area_ratio >= LOW_TEXT_IMAGE_RATIO:
        return "scanned"
    return "text"


# 跨页段落续接 / 相邻页续表合并：默认开启，可按环境回退旧行为
CROSS_PAGE_ENABLED = _env_bool("RAG_PDF_CROSS_PAGE_ENABLED", True)
CROSS_PAGE_HEADER_SIMILARITY = _env_float("RAG_PDF_CROSS_PAGE_HEADER_SIMILARITY", 0.8)

_PAGE_NOISE_PATTERNS = (
    re.compile(
        r"^\s*(?:\-?\s*\d{1,4}\s*\-?|Page\s+\d+\s+of\s+\d+|第\s*\d*\s*页(?:\s*/\s*共\s*\d*\s*页)?)\s*$",
        re.IGNORECASE,
    ),
    re.compile(r"^\s*(?:Copyright|©|All\s+Rights?\s+Reserved)\s*.*$", re.IGNORECASE),
    re.compile(r"^[\s◆◇○●◎☆★▪▸►\-_=~*#▲△▼▽]{5,}$"),
)
_SENTENCE_END_CHARS = frozenset("。！？.!?）)]》」』\"'")
_BLOCK_START_RE = re.compile(
    r"^(?:#{1,6}\s|[-\*\+]\s|\d+[\.\)]\s|\[TABLE\]|\[/TABLE\]|\[Image on page\s+\d+\]|\[图片)"
)


def _is_page_noise_line(line: str) -> bool:
    """页码 / 页眉页脚候选行，仅用于跨页边界判定，不修改原文。"""
    stripped = line.strip()
    if not stripped:
        return True
    if len(stripped) > 50 and re.match(r"^https?://\S+$", stripped):
        return True
    return any(pat.match(stripped) for pat in _PAGE_NOISE_PATTERNS)


def _body_boundary_lines(text: str) -> tuple[str, str]:
    """返回正文段的有效首行与末行（跳过页码/页眉页脚噪声）。"""
    lines = [ln.strip() for ln in text.splitlines()]
    first = next((ln for ln in lines if not _is_page_noise_line(ln)), "")
    last = next((ln for ln in reversed(lines) if not _is_page_noise_line(ln)), "")
    return first, last


def _can_join_cross_page_body(prev_text: str, next_text: str) -> bool:
    """保守判定上页末段与下页首段是否为同一句的跨页续接。"""
    if not CROSS_PAGE_ENABLED or not prev_text or not next_text:
        return False
    next_first, _ = _body_boundary_lines(next_text)
    _, prev_last = _body_boundary_lines(prev_text)
    if not next_first or not prev_last:
        return False
    if _BLOCK_START_RE.match(next_first) or "|" in next_first:
        return False
    if _BLOCK_START_RE.match(prev_last) or "|" in prev_last:
        return False
    if prev_last[-1] in _SENTENCE_END_CHARS or len(prev_last) < 8:
        return False
    return True


def _render_table_markdown(rows: list[list[str]]) -> str:
    """把规整后的二维行渲染成 Markdown 表格。"""
    width = max(len(row) for row in rows)
    padded = [row + [""] * (width - len(row)) for row in rows]
    md_lines = ["| " + " | ".join(padded[0]) + " |", "| " + " | ".join(["---"] * width) + " |"]
    md_lines += ["| " + " | ".join(row) + " |" for row in padded[1:]]
    return "\n".join(md_lines)


def _can_merge_cross_page_tables(
    prev: dict | None, curr: dict | None, prev_page: int, curr_page: int
) -> bool:
    """保守判定相邻页首尾两张表是否为同一张表的跨页续表。"""
    if not CROSS_PAGE_ENABLED or not prev or not curr:
        return False
    if curr_page != prev_page + 1:
        return False
    prev_rows, curr_rows = prev.get("rows") or [], curr.get("rows") or []
    if len(prev_rows) < 2 or len(curr_rows) < 2:
        return False
    if len(prev_rows[0]) != len(curr_rows[0]):
        return False
    pairs = [(a, b) for a, b in zip(prev_rows[0], curr_rows[0]) if a.strip() and b.strip()]
    if not pairs:
        return False
    matches = sum(1 for a, b in pairs if a.strip() == b.strip())
    return matches / len(pairs) >= CROSS_PAGE_HEADER_SIMILARITY


class BaseParser:
    async def parse(self, raw_text: str) -> dict:
        raise NotImplementedError

    async def parse_bytes(self, raw_bytes: bytes, filename: str = "") -> dict:
        """二进制格式解析器（pdf, docx, xlsx）需覆盖此方法。"""
        raise NotImplementedError


class TextParser(BaseParser):
    async def parse(self, raw_text: str) -> dict:
        import re
        normalized_text = raw_text.strip()
        # 提取标题：优先 # 开头的 Markdown 标题，否则用第一行（去空白）
        title = "未命名文档"
        lines = normalized_text.split("\n")
        for line in lines:
            stripped = line.strip()
            if not stripped:
                continue
            # Markdown 标题 # ## ###
            m = re.match(r"^#{1,6}\s+(.+)", stripped)
            if m:
                title = m.group(1).strip()
                break
            else:
                # 第一行非空行作为标题，限制长度
                title = stripped[:100]
                break
        return {
            "title": title,
            "raw_text": normalized_text,
            "sections": [
                {
                    "level": 1,
                    "title": "Main",
                    "content": normalized_text,
                }
            ],
        }


class MarkdownParser(BaseParser):
    async def parse(self, raw_text: str) -> dict:
        normalized_text = raw_text.strip()
        title = "Imported Markdown"
        for line in normalized_text.splitlines():
            if line.startswith("#"):
                title = line.lstrip("# ") or title
                break
        return {
            "title": title,
            "raw_text": normalized_text,
            "sections": [
                {
                    "level": 1,
                    "title": title,
                    "content": normalized_text,
                }
            ],
        }


# ============ PDF Parser ============
class PdfParser(BaseParser):
    def __init__(self, config=None) -> None:
        # P2-11: PDF 表格结构化开关，默认关闭；从 pipeline config 读取。
        self._enable_table = False
        self._config = config
        self._task_multimodal_config: dict | None = None
        pipeline = getattr(config, "pipeline", None) if config is not None else None
        if pipeline is not None:
            self._enable_table = bool(getattr(pipeline, "enable_pdf_table", False))

    def apply_multimodal_overrides(self, multimodal_config: dict | None) -> None:
        """注入任务级多模态配置（供扫描页 OCR 使用），单次任务后立即清空。"""
        self._task_multimodal_config = multimodal_config or {}

    @staticmethod
    def _as_open_input(source):
        """把 PDF 字节包装成 file-like；文件路径原样透传，避免整份读入内存。"""
        from io import BytesIO
        return BytesIO(source) if isinstance(source, (bytes, bytearray, memoryview)) else source

    @staticmethod
    def _open_fitz(source):
        """PyMuPDF 打开字节或文件路径。"""
        import fitz
        if isinstance(source, (bytes, bytearray, memoryview)):
            return fitz.open(stream=source, filetype="pdf")
        return fitz.open(source)

    async def _ocr_scanned_page(self, source, page_num: int) -> str | None:
        """把扫描页渲染成图片并调用多模态模型 OCR；未配置或失败返回 None。"""
        from app.worker.ingest.vision_ocr import (
            OCR_PROMPT, call_vision, resolve_vision_config,
        )

        cfg = resolve_vision_config(self._task_multimodal_config, getattr(self._config, "pipeline", None))
        if not cfg["enabled"]:
            return None

        try:
            import fitz
            pdf = self._open_fitz(source)
            try:
                page = pdf[page_num - 1]
                pix = page.get_pixmap(matrix=fitz.Matrix(1.5, 1.5))
                image_bytes = pix.tobytes("png")
            finally:
                pdf.close()
        except Exception as exc:  # noqa: BLE001
            logger.warning("【解析】扫描页渲染失败，跳过OCR | page=%s | 原因=%s", page_num, exc)
            return None

        return await call_vision(
            image_bytes, f"page-{page_num}.png",
            api_url=cfg["api_url"], model=cfg["model"], api_key=cfg["api_key"],
            timeout=cfg["timeout"], prompt=OCR_PROMPT, max_tokens=2048,
        )

    async def parse(self, raw_text: str) -> dict:
        return await self._build_document(raw_text, "Imported PDF")

    async def parse_bytes(self, raw_bytes: bytes, filename: str = "") -> dict:
        """兼容旧调用：字节入参。大文件请用 parse_source 传临时文件路径。"""
        return await self.parse_source(raw_bytes, filename=filename)

    async def parse_source(self, source, filename: str = "") -> dict:
        """解析 PDF：source 支持原始字节或本地文件路径（大文件推荐路径）。"""
        pdfium_doc = None
        try:
            import pdfplumber

            # 大文件逐页版面增强复用同一个 pypdfium2 文档，避免每页重开整份 PDF。
            try:
                from app.worker.ingest import pdf_layout
                if pdf_layout.ENABLE_PDF_LAYOUT:
                    import pypdfium2 as pdfium
                    pdfium_doc = pdfium.PdfDocument(source)
            except Exception as exc:  # noqa: BLE001 - 增强不阻断主链路
                logger.warning("【解析】PDF 版面增强初始化跳过 | err=%s", exc)

            # 只在多模态 OCR 真启用时，才让"面积占比"信号覆盖文字层判定。
            # 未配置多模态的部署行为完全不变（继续用 extract_text），避免回归。
            from app.worker.ingest.vision_ocr import resolve_vision_config
            vision_cfg = resolve_vision_config(
                self._task_multimodal_config, getattr(self._config, "pipeline", None),
            )
            ocr_enabled = bool(vision_cfg["enabled"])

            text_parts: list[str] = []
            page_ranges: list[dict] = []  # [{page, start, end}]，与 text_parts 一一对应
            image_placeholders: list[dict] = []
            structured_tables: list[dict] = []  # P2-11: PDF 表格结构化
            char_offset = 0
            # 跨页状态：记录最后追加的正文/表格段，供下一页续接或续表合并
            pending_body: dict | None = None
            pending_table: dict | None = None

            def _append_part(segment: str, page: int) -> dict:
                """追加一段文本并同步 page_ranges；返回段元信息。"""
                nonlocal char_offset
                prefix = "\n\n" if text_parts else ""
                start = char_offset + len(prefix)
                text_parts.append(prefix + segment)
                char_offset = start + len(segment)
                page_ranges.append({"page": page, "start": start, "end": char_offset})
                return {"part_index": len(text_parts) - 1, "page": page, "text": segment}

            def _extend_part(info: dict, extra: str, *, separator: str = "\n") -> None:
                """把续接片段并入上一段（必须是最后一段），同步扩展 page_range。"""
                nonlocal char_offset
                idx = info["part_index"]
                if idx != len(text_parts) - 1:
                    return
                text_parts[idx] = text_parts[idx] + separator + extra
                char_offset += len(separator) + len(extra)
                info["text"] = info["text"] + separator + extra
                page_ranges[idx]["end"] = char_offset

            def _replace_part(info: dict, segment: str) -> None:
                """替换最后一段内容（续表合并去掉重复表头），同步 char_offset。"""
                nonlocal char_offset
                idx = info["part_index"]
                if idx != len(text_parts) - 1:
                    return
                prefix = "\n\n" if idx > 0 else ""
                old_len = len(text_parts[idx])
                new_text = prefix + segment
                text_parts[idx] = new_text
                char_offset += len(new_text) - old_len
                info["text"] = segment
                page_ranges[idx]["end"] = char_offset

            with pdfplumber.open(self._as_open_input(source)) as pdf:
                for page in pdf.pages:
                    page_num = page.page_number
                    page_text = self._drop_unmapped_glyph_text(
                        page.extract_text(), page_num, filename,
                    )
                    # PDF 版面增强（默认开启）：隐藏文本过滤 + 多栏阅读顺序。
                    # 只替换正文文本，表格抽取/扫描页判定仍走原 pdfplumber page。
                    try:
                        from app.worker.ingest import pdf_layout
                        if pdf_layout.ENABLE_PDF_LAYOUT and page_text:
                            if pdfium_doc is not None:
                                enhanced, applied = pdf_layout.extract_page_text_from_pdfium(
                                    pdfium_doc, page_num - 1, fallback_text=page_text,
                                )
                            else:
                                enhanced, applied = pdf_layout.extract_page_text_from_source(
                                    source, page_num - 1, fallback_text=page_text,
                                )
                            if applied:
                                page_text = enhanced
                    except Exception as exc:  # noqa: BLE001 - 增强不阻断主链路
                        logger.warning("【解析】PDF 版面增强跳过 | page=%s | err=%s", page_num, exc)
                    text_len = len(page_text.strip()) if page_text else 0

                    # 借鉴 WeKnora：图片面积占比为主信号判定扫描页。
                    # 关键收益：扫描件若带一层低质量嵌入文字层（乱码），
                    # 旧逻辑只看 page_text 非空就当正文；现在识别为扫描页走 OCR。
                    area_ratio = page_image_area_ratio(page)
                    page_kind = classify_pdf_page(area_ratio, text_len)
                    is_scanned = bool(ocr_enabled and page_kind == "scanned")

                    body_text: str | None = None
                    if page_text and not is_scanned:
                        # PDF 文本层后处理（默认开启）：图表碎片/图注上方标签/孤立标点/字形伪影。
                        # 位于扫描页判定之后，不改变扫描页分类与 OCR 回填行为。
                        from app.worker.ingest.pdf_text_postprocess import postprocess_page_text
                        body_text = postprocess_page_text(page_text)
                    elif is_scanned:
                        # 扫描页（含"有乱码文字层"的扫描件）：走多模态 OCR。
                        # OCR 成功后用识别结果替换文字层；失败/未配置时保留占位符，
                        # 走下游 EMPTY_CONTENT / OCR 链路。
                        logger.info(
                            "【解析】判定为扫描页 | page=%s | 图片面积占比=%.3f | 文字层字符数=%d",
                            page_num, area_ratio, text_len,
                        )
                        ocr_text = await self._ocr_scanned_page(source, page_num)
                        if ocr_text and ocr_text.strip():
                            body_text = ocr_text.strip()
                            logger.info(
                                "【解析】扫描页 OCR 回填成功 | page=%s | 字符数=%d",
                                page_num, len(body_text),
                            )
                        else:
                            image_placeholders.append({
                                "page": page_num,
                                "type": "image",
                                "description": f"[Image on page {page_num}]",
                            })
                    else:
                        # 无文字层、且非扫描页（如纯空白页）→ 占位符
                        image_placeholders.append({
                            "page": page_num,
                            "type": "image",
                            "description": f"[Image on page {page_num}]",
                        })

                    # P2-11: 表格结构化（默认关闭，开关开启才执行；失败不影响正文）
                    tables_for_page: list[dict] = []
                    if self._enable_table:
                        try:
                            tables_for_page = self._extract_tables_from_page(page, page_num)
                        except Exception as exc:  # noqa: BLE001 - 表格抽取失败降级纯文本
                            logger.warning("PDF 表格抽取失败，本页跳过 | page=%s | file=%s | err=%s", page_num, filename, exc)

                    # 跨页续表：上页末表 + 本页首表（须在追加本页正文前完成）
                    merged_table = False
                    if (pending_table is not None and tables_for_page
                            and pending_table["part_index"] == len(text_parts) - 1
                            and _can_merge_cross_page_tables(
                                pending_table["table"], tables_for_page[0],
                                pending_table["page"], page_num)):
                        prev_tbl = pending_table["table"]
                        rows = prev_tbl["rows"] + tables_for_page[0]["rows"][1:]
                        md = _render_table_markdown(rows)
                        prev_tbl["rows"] = rows
                        prev_tbl["markdown"] = md
                        _replace_part(pending_table, md)
                        merged_table = True
                        logger.info("【解析】跨页续表合并 | from=%s | to=%s | 行数=%d",
                                    pending_table["page"], page_num, len(rows))

                    # 正文追加 / 跨页段落续接（表格阻断续接）
                    body_info: dict | None = None
                    if body_text is not None:
                        if (pending_body is not None
                                and pending_body["part_index"] == len(text_parts) - 1
                                and _can_join_cross_page_body(pending_body["text"], body_text)):
                            _extend_part(pending_body, body_text, separator="\n")
                            body_info = pending_body
                            logger.info("【解析】跨页段落续接 | from=%s | to=%s",
                                        pending_body["page"], page_num)
                        else:
                            body_info = _append_part(body_text, page_num)

                    # 追加本页剩余表格
                    last_table: dict | None = None
                    for idx_tbl, tbl in enumerate(tables_for_page):
                        if idx_tbl == 0 and merged_table:
                            continue
                        structured_tables.append(tbl)
                        last_table = {
                            **_append_part(tbl["markdown"], page_num),
                            "table": tbl,
                        }

                    # 更新跨页状态：表格优先（表格阻断正文续接），图片/空白页清空状态
                    if last_table is not None:
                        pending_table = last_table
                        pending_body = None
                    elif merged_table:
                        pending_body = None
                    elif body_info is not None:
                        pending_table = None
                        pending_body = body_info
                    else:
                        pending_table = None
                        pending_body = None

            # 任务级多模态配置用后即清，防止泄漏到下一个任务
            self._task_multimodal_config = None

            full_text = "".join(text_parts)
            if not full_text.strip():
                # 扫描件/纯图片 PDF：pdfplumber 抽不到文本是正常的，不代表解析失败。
                # 只有确实没有任何图片线索时才尝试 PyPDF2 兜底；否则直接保留
                # 占位符返回空正文，让下游 EMPTY_CONTENT 规则正确拦截并提示 OCR。
                if image_placeholders:
                    logger.info(
                        "【解析】扫描件/图片 PDF，文本层为空，保留图片占位符 | 页数=%d | 文件=%s",
                        len(image_placeholders), filename,
                    )
                    doc = await self._build_document("", self._title_of(filename), [], image_placeholders)
                    doc["embedded_images"] = self._safe_extract_images(source)
                    return doc
                logger.warning("pdfplumber extracted empty text, trying PyPDF2 fallback")
                return await self._parse_pypdf2(source, filename)

            title = filename.rsplit(".", 1)[0] if filename else "Imported PDF"
            doc = await self._build_document(full_text, title, page_ranges, image_placeholders,
                                             structured_tables)
            # 抽取内嵌图片的真实字节，供下游落盘 + 生成 image chunk。
            # 抽图失败不阻断文本链路。
            doc["embedded_images"] = self._safe_extract_images(source)
            return doc
        except ImportError:
            logger.warning("pdfplumber not installed, falling back to PyPDF2")
            return await self._parse_pypdf2(source, filename)
        finally:
            if pdfium_doc is not None:
                try:
                    pdfium_doc.close()
                except Exception:  # noqa: BLE001
                    pass

    @staticmethod
    def _drop_unmapped_glyph_text(
        page_text: str | None, page_num: int, filename: str = "",
    ) -> str:
        """无 Unicode map 的字体抽出的是 private-use 码点，按页丢弃。

        借鉴 Onyx：这类文本 embedding 按多 token 计且检索永远匹配不到，
        留在正文里只会污染召回。判定失败一律保留原文本，不阻断解析。
        """
        if not page_text:
            return ""
        try:
            from app.worker.ingest import pdf_layout
            if pdf_layout.DROP_UNMAPPED_GLYPH_TEXT and pdf_layout.is_unmapped_glyph_text(page_text):
                logger.warning(
                    "【解析】丢弃无 Unicode map 的乱码页文本 | page=%s | 文件=%s | 字符数=%d",
                    page_num, filename, len(page_text),
                )
                return ""
        except Exception as exc:  # noqa: BLE001 - 判定失败保留原文本
            logger.warning("【解析】private-use 判定跳过 | page=%s | err=%s", page_num, exc)
        return page_text

    @staticmethod
    def _title_of(filename: str) -> str:
        return filename.rsplit(".", 1)[0] if filename else "Imported PDF"

    def _safe_extract_images(self, source) -> list[dict]:
        """抽图失败不影响解析，统一返回空列表（保证字段存在）。"""
        try:
            return self._extract_images(source)
        except Exception as exc:  # noqa: BLE001
            logger.warning("PDF 内嵌图片抽取失败，跳过图片 | err=%s", exc)
            return []

    @staticmethod
    def _extract_images(source) -> list[dict]:
        """抽取 PDF 内嵌图片的真实字节。

        优先 PyMuPDF（提取质量最好）；未安装时降级用 pdfplumber + Pillow：
        - DCTDecode 图片直接是 JPEG 字节；
        - FlateDecode 是原始像素流，用 srcsize + colorspace 重编码为 PNG。

        返回每项：{page, ext, data, width, height}。
        过滤极小图片（图标/项目符号）避免噪声。全部失败时返回空列表，不阻断文本链路。
        """
        images = PdfParser._extract_images_pymupdf(source)
        if images:
            return images
        return PdfParser._extract_images_pdfplumber(source)

    @staticmethod
    def _extract_images_pymupdf(source) -> list[dict]:
        images: list[dict] = []
        try:
            import fitz  # PyMuPDF
        except ImportError:
            logger.debug("PyMuPDF 未安装，PDF 抽图降级到 pdfplumber")
            return images
        try:
            with PdfParser._open_fitz(source) as doc:
                seen_xrefs: set[int] = set()
                for page_idx, page in enumerate(doc, start=1):
                    for img in page.get_images(full=True):
                        xref = img[0]
                        if xref in seen_xrefs:
                            continue
                        seen_xrefs.add(xref)
                        try:
                            meta = doc.extract_image(xref)
                            data = meta.get("image")
                            if not data or len(data) < 1024:
                                continue
                            images.append({
                                "page": page_idx,
                                "ext": meta.get("ext", "png"),
                                "data": data,
                                "width": meta.get("width", 0),
                                "height": meta.get("height", 0),
                            })
                        except Exception as exc:
                            logger.debug("PDF 单张图片抽取失败 xref=%s err=%s", xref, exc)
            if images:
                logger.info("PDF 内嵌图片抽取完成(PyMuPDF) | 数量=%d", len(images))
        except Exception as exc:
            logger.warning("PyMuPDF 抽图失败，降级 pdfplumber | err=%s", exc)
        return images

    @staticmethod
    def _extract_images_pdfplumber(source) -> list[dict]:
        """pdfplumber + Pillow 降级抽图，覆盖未装 PyMuPDF 的环境。"""
        images: list[dict] = []
        try:
            import pdfplumber
            from PIL import Image
        except ImportError as exc:
            logger.warning("pdfplumber/Pillow 不可用，跳过 PDF 抽图 | err=%s", exc)
            return images

        seen_streams: set[int] = set()
        try:
            with pdfplumber.open(PdfParser._as_open_input(source)) as pdf:
                for page_idx, page in enumerate(pdf.pages, start=1):
                    for im in (page.images or []):
                        stream = im.get("stream")
                        if stream is None:
                            continue
                        stream_id = id(stream)
                        if stream_id in seen_streams:
                            continue
                        seen_streams.add(stream_id)
                        try:
                            raw = stream.get_data()
                            if not raw or len(raw) < 1024:
                                continue
                            srcsize = im.get("srcsize") or (im.get("width"), im.get("height"))
                            width = int(srcsize[0]) if srcsize and srcsize[0] else 0
                            height = int(srcsize[1]) if srcsize and srcsize[1] else 0
                            filt = str(stream.get("Filter", ""))
                            if "DCTDecode" in filt:
                                # 已是 JPEG 字节
                                ext, data = "jpg", raw
                            else:
                                # FlateDecode 原始像素 → 用 Pillow 重编码为 PNG。
                                # ColorSpace 常为 PDFObjRef（非字符串），且 SMask 是独立流，
                                # 主图 raw 通常就是 RGB(3字节/像素)。按 raw 长度反推通道数最稳妥。
                                if width <= 0 or height <= 0:
                                    continue
                                pixels = width * height
                                channels = len(raw) // pixels if pixels else 0
                                if channels == 4:
                                    mode = "RGBA"
                                elif channels == 3:
                                    mode = "RGB"
                                elif channels == 1:
                                    mode = "L"
                                else:
                                    continue
                                expected = pixels * channels
                                if len(raw) < expected:
                                    continue
                                img_obj = Image.frombytes(mode, (width, height), raw[:expected])
                                buf = BytesIO()
                                img_obj.save(buf, format="PNG")
                                ext, data = "png", buf.getvalue()
                            if len(data) < 1024:
                                continue
                            images.append({
                                "page": page_idx, "ext": ext, "data": data,
                                "width": width, "height": height,
                            })
                        except Exception as exc:
                            logger.debug("pdfplumber 单张图片处理失败 page=%s err=%s", page_idx, exc)
            if images:
                logger.info("PDF 内嵌图片抽取完成(pdfplumber) | 数量=%d", len(images))
        except Exception as exc:
            logger.warning("pdfplumber 抽图整体失败，跳过 | err=%s", exc)
        return images

    async def _parse_pypdf2(self, source, filename: str = "") -> dict:
        try:
            from PyPDF2 import PdfReader

            reader = PdfReader(self._as_open_input(source))
            text_parts: list[str] = []
            image_placeholders: list[dict] = []
            char_offset = 0
            page_ranges: list[dict] = []

            for i, page in enumerate(reader.pages, start=1):
                page_text = self._drop_unmapped_glyph_text(
                    page.extract_text(), i, filename,
                )
                if page_text:
                    text_parts.append(page_text)
                    page_ranges.append({"page": i, "start": char_offset, "end": char_offset + len(page_text)})
                    char_offset += len(page_text) + 2
                else:
                    image_placeholders.append({"page": i, "type": "image", "description": f"[Image on page {i}]"})

            full_text = "\n\n".join(text_parts)
            title = self._title_of(filename)
            doc = await self._build_document(full_text, title, page_ranges, image_placeholders)
            doc["embedded_images"] = self._safe_extract_images(source)
            return doc
        except ImportError:
            # 绝不把错误提示当正文入库——这会绕过 EMPTY_CONTENT 检查，
            # 把 "[PDF binary content...]" 当成知识存进去。返回空正文 + 明确标记。
            logger.error("No PDF library available (pdfplumber or PyPDF2), 返回空正文 | 文件=%s", filename)
            title = self._title_of(filename)
            doc = await self._build_document("", title)
            doc["parse_error"] = "NO_PDF_LIBRARY"
            doc["embedded_images"] = []
            return doc

    @staticmethod
    def _extract_sections(text: str) -> list[dict]:
        """通过检测类标题行进行基础章节提取。"""
        import re

        sections: list[dict] = []
        lines = text.split("\n")
        current_section = None
        content_lines: list[str] = []

        heading_pattern = re.compile(
            r"^\s*(?:第[一二三四五六七八九十\d]+[章节部篇]|"
            r"(?:CHAPTER|Chapter|Section|PART|Part)\s*[\dIVX]+|"
            r"\d+[\.\)、]\s*[A-Z\u4e00-\u9fff])"
        )

        for line in lines:
            stripped = line.strip()
            if not stripped:
                content_lines.append("")
                continue

            is_heading = (
                len(stripped) < 80
                and (
                    heading_pattern.match(stripped)
                    or stripped.isupper()
                    or re.match(r"^\d+(\.\d+)*\s+[A-Z\u4e00-\u9fff]", stripped)
                )
            )

            if is_heading and content_lines:
                if current_section:
                    current_section["content"] = "\n".join(content_lines).strip()
                    sections.append(current_section)
                current_section = {"level": 1, "title": stripped, "content": ""}
                content_lines = []
            else:
                content_lines.append(line)

        if current_section:
            current_section["content"] = "\n".join(content_lines).strip()
            sections.append(current_section)
        elif content_lines:
            full = "\n".join(content_lines).strip()
            sections.append({"level": 1, "title": "Main", "content": full})

        return sections

    async def _build_document(
        self, full_text: str, title: str,
        page_ranges: list[dict] | None = None,
        image_placeholders: list[dict] | None = None,
        tables: list[dict] | None = None,
    ) -> dict:
        full_text = full_text.strip()
        sections = self._extract_sections(full_text)
        return {
            "title": title,
            "raw_text": full_text,
            "sections": sections,
            "tables": tables or [],
            "images": image_placeholders or [],
            "page_ranges": page_ranges or [],
        }

    @staticmethod
    def _extract_tables_from_page(page, page_num: int) -> list[dict]:
        """用 pdfplumber 抽取单页表格，返回结构化 rows + Markdown 文本。

        每个表格：{page, rows: [[cell,...]], markdown: str}。
        None 单元格转空串；Markdown 表头取首行，并加分隔行。
        """
        raw_tables = page.extract_tables() or []
        results: list[dict] = []
        for raw in raw_tables:
            if not raw:
                continue
            rows = [[("" if cell is None else str(cell).replace("\n", " ").strip()) for cell in row] for row in raw]
            if not rows:
                continue
            width = max(len(row) for row in rows)
            rows = [row + [""] * (width - len(row)) for row in rows]
            results.append({
                "page": page_num,
                "rows": rows,
                "markdown": _render_table_markdown(rows),
            })
        return results


# ============ Word (DOCX) Parser ============
class DocxParser(BaseParser):
    async def parse(self, raw_text: str) -> dict:
        return await self._build_document(raw_text, "Imported Word")

    async def parse_bytes(self, raw_bytes: bytes, filename: str = "") -> dict:
        try:
            from docx import Document
            from io import BytesIO

            doc = Document(BytesIO(raw_bytes))
            paragraphs: list[str] = []
            for para in doc.paragraphs:
                style = para.style.name if para.style else ""
                text = para.text.strip()
                if text:
                    # 保留标题结构
                    if "Heading" in style or "heading" in style:
                        paragraphs.append(f"## {text}")
                    else:
                        paragraphs.append(text)

            # 提取表格
            for table in doc.tables:
                paragraphs.append("\n[TABLE]")
                for row in table.rows:
                    cells = [cell.text.strip() for cell in row.cells]
                    paragraphs.append(" | ".join(cells))
                paragraphs.append("[/TABLE]\n")

            full_text = "\n\n".join(paragraphs)
            title = filename.rsplit(".", 1)[0] if filename else "Imported Word"
            return await self._build_document(full_text, title)
        except ImportError:
            logger.error("python-docx not installed")
            title = filename.rsplit(".", 1)[0] if filename else "Imported Word"
            return await self._build_document(
                f"[DOCX binary content, {len(raw_bytes)} bytes — install python-docx for extraction]",
                title,
            )

    async def _build_document(self, full_text: str, title: str) -> dict:
        full_text = full_text.strip()
        sections = PdfParser._extract_sections(full_text)
        return {
            "title": title,
            "raw_text": full_text,
            "sections": sections,
            "tables": [],
            "images": [],
        }


# ============ PowerPoint (PPTX) Parser ============
class PptParser(BaseParser):
    """PPT 解析器：按幻灯片提取文本、表格与图片占位符。

    依赖 python-pptx；缺失时降级为占位提示，避免整篇任务失败。
    返回结构与 PdfParser 对齐（raw_text/sections/tables/images），
    便于下游 chunk 管线统一处理。
    """

    async def parse(self, raw_text: str) -> dict:
        return await self._build_document(raw_text, "Imported PPT")

    async def parse_bytes(self, raw_bytes: bytes, filename: str = "") -> dict:
        try:
            from pptx import Presentation
            from io import BytesIO

            prs = Presentation(BytesIO(raw_bytes))
            slide_parts: list[str] = []
            image_placeholders: list[dict] = []
            embedded_images: list[dict] = []

            for idx, slide in enumerate(prs.slides, start=1):
                lines: list[str] = []
                for shape in slide.shapes:
                    # 抽取图片真实字节（在占位符记录之后统一收集）
                    if shape.shape_type == 13 and getattr(shape, "image", None) is not None:
                        try:
                            blob = shape.image.blob
                            if blob and len(blob) >= 1024:  # 过滤 tiny 图标
                                embedded_images.append({
                                    "page": idx,
                                    "ext": shape.image.ext or "png",
                                    "data": blob,
                                    "width": shape.width or 0,
                                    "height": shape.height or 0,
                                })
                        except Exception as exc:
                            logger.debug("PPT 单张图片抽取失败 slide=%s err=%s", idx, exc)
                    # 文本框 / 占位符文字
                    if shape.has_text_frame:
                        text = shape.text_frame.text.strip()
                        if text:
                            lines.append(text)
                    # 表格
                    if getattr(shape, "has_table", False):
                        lines.append("[TABLE]")
                        for row in shape.table.rows:
                            cells = [cell.text.strip() for cell in row.cells]
                            lines.append(" | ".join(cells))
                        lines.append("[/TABLE]")
                    # 图片：记录占位符（真正的图片理解走 mixed/OCR 路径）
                    if shape.shape_type == 13:  # MSO_SHAPE_TYPE.PICTURE
                        image_placeholders.append({
                            "slide": idx,
                            "type": "image",
                            "description": f"[Image on slide {idx}]",
                        })
                if lines:
                    slide_parts.append(f"[Slide {idx}]\n" + "\n".join(lines))

            full_text = "\n\n".join(slide_parts)
            title = filename.rsplit(".", 1)[0] if filename else "Imported PPT"
            doc = await self._build_document(full_text, title, image_placeholders)
            doc["embedded_images"] = embedded_images
            if embedded_images:
                logger.info("PPT 内嵌图片抽取完成 | 数量=%d", len(embedded_images))
            return doc
        except ImportError:
            logger.error("python-pptx not installed")
            title = filename.rsplit(".", 1)[0] if filename else "Imported PPT"
            return await self._build_document(
                f"[PPT binary content, {len(raw_bytes)} bytes — install python-pptx for extraction]",
                title,
            )

    async def _build_document(
        self, full_text: str, title: str, images: list[dict] | None = None,
    ) -> dict:
        full_text = full_text.strip()
        sections = PdfParser._extract_sections(full_text)
        return {
            "title": title,
            "raw_text": full_text,
            "sections": sections,
            "tables": [],
            "images": images or [],
        }


# ============ Excel (XLSX) Parser ============
class ExcelParser(BaseParser):
    async def parse(self, raw_text: str) -> dict:
        return await self._build_document(raw_text, "Imported Excel")

    async def parse_bytes(self, raw_bytes: bytes, filename: str = "") -> dict:
        try:
            from openpyxl import load_workbook
            from io import BytesIO
            from app.worker.ingest.excel_table import structure_sheet, render_text_view

            # read_only=False：合并单元格信息（merged_cells.ranges）只在普通模式可用
            wb = load_workbook(BytesIO(raw_bytes), read_only=False, data_only=True)
            # 第二份工作簿保留公式表达式；失败时降级为无 raw 公式，仅保留缓存值
            try:
                wb_formula = load_workbook(BytesIO(raw_bytes), read_only=False, data_only=False)
            except Exception:  # noqa: BLE001 - 公式视图是增强项，不能阻断入库
                logger.warning("Excel 公式视图加载失败，降级为仅显示值")
                wb_formula = None
            all_sheets_text: list[str] = []
            all_tables: list[dict] = []

            for sheet_name in wb.sheetnames:
                ws = wb[sheet_name]
                ws_formula = wb_formula[sheet_name] if wb_formula is not None and sheet_name in wb_formula.sheetnames else None
                table = structure_sheet(ws, formula_ws=ws_formula)
                view = render_text_view(table)
                if view.strip():
                    all_sheets_text.append(view)
                all_tables.append(table.to_dict())

            wb.close()
            if wb_formula is not None:
                wb_formula.close()
            full_text = "\n\n".join(all_sheets_text)
            title = filename.rsplit(".", 1)[0] if filename else "Imported Excel"
            doc = await self._build_document(full_text, title)
            doc["tables"] = all_tables
            return doc
        except ImportError:
            logger.error("openpyxl not installed")
            title = filename.rsplit(".", 1)[0] if filename else "Imported Excel"
            return await self._build_document(
                f"[XLSX binary content, {len(raw_bytes)} bytes — install openpyxl for extraction]",
                title,
            )

    async def _build_document(self, full_text: str, title: str) -> dict:
        full_text = full_text.strip()
        sections = PdfParser._extract_sections(full_text)
        return {
            "title": title,
            "raw_text": full_text,
            "sections": sections,
            "tables": [],
            "images": [],
        }


# ============ HTML Parser ============
class HtmlParser(BaseParser):
    async def parse(self, raw_text: str) -> dict:
        return await self._parse_html(raw_text, "Imported HTML")

    async def parse_bytes(self, raw_bytes: bytes, filename: str = "") -> dict:
        html_text = raw_bytes.decode("utf-8", errors="replace")
        title = filename.rsplit(".", 1)[0] if filename else "Imported HTML"
        return await self._parse_html(html_text, title)

    async def _parse_html(self, html_text: str, title: str) -> dict:
        # 结构保留：复用 extended_parsers 的 HTML→Markdown（markdownify + 表格管道转义），
        # 与 EPUB/MHTML 共用同一转换逻辑，避免标题/表格/列表结构在入库时丢失。
        # 借鉴 WeKnora HTMLParser/MHTMLParser 的结构保留做法。
        from app.worker.ingest.extended_parsers import _html_to_text

        try:
            from bs4 import BeautifulSoup

            soup = BeautifulSoup(html_text, "lxml")
            if soup.title and soup.title.string and soup.title.string.strip():
                title = soup.title.string.strip()
        except ImportError:
            logger.debug("beautifulsoup4 未安装，跳过 HTML title 提取")

        full_text = _html_to_text(html_text)
        return await self._build_document(full_text, title)

    async def _build_document(self, full_text: str, title: str) -> dict:
        full_text = full_text.strip()
        sections = PdfParser._extract_sections(full_text)
        return {
            "title": title,
            "raw_text": full_text,
            "sections": sections,
            "tables": [],
            "images": [],
        }


# ============ OCR Engine Adapter ============
class _OcrEngine:
    """OCR 引擎适配器：优先 rapidocr-onnxruntime，回退 paddleocr 2.x。

    对外统一 expose recognize(bytes) -> list[(bbox, text, confidence)]，
    屏蔽底层引擎的 API 与结果格式差异。引擎延迟初始化，首次调用才加载。
    """

    def __init__(self) -> None:
        self._engine = None
        self._backend: str | None = None

    def _init_engine(self) -> None:
        if self._engine is not None:
            return
        # 优先 rapidocr-onnxruntime（纯 ONNX，Py3.13 友好，PP-OCR 同源模型）
        try:
            from rapidocr_onnxruntime import RapidOCR
            self._engine = RapidOCR()
            self._backend = "rapidocr"
            logger.info("OCR engine initialized: rapidocr-onnxruntime")
            return
        except Exception as exc:
            logger.info("RapidOCR unavailable (%s), trying paddleocr", type(exc).__name__)

        # 回退 paddleocr 2.x（老 API）
        try:
            import paddleocr
            self._engine = paddleocr.PaddleOCR(use_angle_cls=True, lang="ch")
            self._backend = "paddleocr"
            logger.info("OCR engine initialized: paddleocr 2.x")
            return
        except Exception as exc:
            raise RuntimeError(f"No OCR engine available (rapidocr/paddleocr): {exc}") from exc

    def recognize(self, image_bytes: bytes) -> list[tuple[list, str, float]]:
        self._init_engine()
        if self._backend == "rapidocr":
            # RapidOCR(bytes) -> (result_list, elapse)；result_list 每项 [box, text, score]
            result, _ = self._engine(image_bytes)
            lines = result or []
            return [
                (box, text, float(score))
                for box, text, score in lines
                if text
            ]
        # paddleocr 2.x: ocr(bytes, cls=True) -> [[ [box, (text, score)], ... ]]
        raw = self._engine.ocr(image_bytes, cls=True)
        lines = raw[0] if raw and raw[0] else []
        out: list[tuple[list, str, float]] = []
        for line in lines:
            box = line[0]
            text = line[1][0] if len(line) > 1 and line[1] else ""
            score = line[1][1] if len(line) > 1 and len(line[1]) > 1 else 0.0
            if text:
                out.append((box, text, float(score)))
        return out

    @property
    def backend(self) -> str | None:
        return self._backend


# ============ Image OCR Parser ============
class ImageOcrParser(BaseParser):
    """图片解析器：OCR 文字提取 + 可选多模态 LLM 语义描述。

    设计要点：
    - parse() 作为回退：已有 OCR 文本时直接构建文档
    - parse_bytes() 处理图片二进制数据：OCR → 可选多模态 LLM 描述
    - OCR 引擎可插拔：优先 rapidocr-onnxruntime，回退 paddleocr 2.x；
      结果统一归一为 (bbox, text, confidence)，上层不感知底层引擎
    - OCR 引擎延迟初始化：首次调用才 import 引擎，避免启动加载耗时
    - 多模态 LLM 可降级：配置缺失/调用失败时静默回退到纯 OCR
    - "ocr" 和 "mixed" 解析模式共享同一实例："mixed" 由配置决定是否启用多模态
    """

    def __init__(self, config=None):
        self._config = config
        self._ocr = None  # 延迟初始化，值为 _OcrEngine 适配器
        self._task_multimodal_config = None  # 任务级多模态配置覆盖

    def apply_multimodal_overrides(self, multimodal_config: dict | None) -> None:
        """应用任务级多模态配置覆盖（来自 Java 端 task payload）。

        在 parse_bytes() 被调用前设置，parse_bytes 完成后自动清空，
        确保不会泄漏到下一个任务。
        """
        self._task_multimodal_config = multimodal_config or {}

    @property
    def ocr(self) -> "_OcrEngine":
        """惰性初始化 OCR 适配器：优先 rapidocr，回退 paddleocr 2.x。"""
        if self._ocr is None:
            self._ocr = _OcrEngine()
        return self._ocr

    async def parse(self, raw_text: str) -> dict:
        """文本回退路径：已有 OCR 文本时直接构建文档。"""
        title = "OCR Document"
        return await self._build_document(raw_text, title, ocr_blocks=[])

    async def parse_bytes(self, raw_bytes: bytes, filename: str = "") -> dict:
        """OCR 文字提取 + 可选多模态 LLM 语义描述。

        OCR 与多模态 LLM 是两级独立的增强手段：OCR 负责文字，VLLM 负责语义。
        任一级失败都不阻断另一级——OCR 失败时继续走 VLLM，实现优雅降级。
        """
        title = filename.rsplit(".", 1)[0] if filename else "OCR Image"

        # 1. OCR 提取文字（失败不阻断，继续走多模态 LLM）
        ocr_lines: list[tuple[list, str, float]] = []
        try:
            ocr_lines = self.ocr.recognize(raw_bytes)
        except Exception as exc:
            logger.warning(
                "OCR engine failed for %s (%s), will rely on multimodal LLM if configured: %s",
                filename, type(exc).__name__, exc,
            )

        # 2. 整理 OCR 结果（引擎已归一为 [(bbox, text, confidence)]）
        ocr_text_parts: list[str] = []
        ocr_blocks: list[dict] = []
        for bbox, text, confidence in ocr_lines:
            if text:
                ocr_text_parts.append(text)
                ocr_blocks.append({
                    "text": text,
                    "bbox": bbox,
                    "confidence": round(float(confidence), 4),
                })

        ocr_text = "\n".join(ocr_text_parts)

        if not ocr_text.strip():
            logger.warning("OCR extracted no text from %s", filename)

        # 3. 可选：多模态 LLM 语义描述
        description = None

        # 只认 Java 从 KB 所选多模态模型解析下发的任务级配置（multimodalConfig），
        # 不再回退任何环境变量/全局 PipelineSettings 配置
        task_cfg = self._task_multimodal_config or {}
        # 任务级配置已读取，立即清空防止泄漏到下一个任务
        self._task_multimodal_config = None

        enable_multimodal = bool(task_cfg.get("enabled", False))
        multimodal_model = task_cfg.get("model")
        multimodal_api_url = task_cfg.get("apiUrl") or task_cfg.get("api_url")
        multimodal_api_key = task_cfg.get("apiKey") or task_cfg.get("api_key")
        multimodal_timeout = task_cfg.get("multimodal_timeout") or task_cfg.get("timeout") or 30.0

        if enable_multimodal:

            if multimodal_api_url and multimodal_model:
                try:
                    description = await self._call_multimodal(
                        raw_bytes, filename,
                        multimodal_api_url, multimodal_api_key, multimodal_model,
                        multimodal_timeout,
                    )
                except Exception as exc:
                    logger.warning(
                        "Multimodal LLM call failed for %s, falling back to OCR-only: %s",
                        filename, exc,
                    )
            else:
                logger.info(
                    "Multimodal LLM not configured (missing api_url or model), "
                    "using OCR-only for %s", filename,
                )

        # 4. 合并 OCR 文字 + 多模态描述
        raw_text = ocr_text.strip() or f"[No text recognized in image: {filename}]"
        if description:
            raw_text += f"\n\n[Image Description]: {description}"

        return await self._build_document(raw_text, title, ocr_blocks=ocr_blocks)

    async def _call_multimodal(
        self, raw_bytes: bytes, filename: str,
        api_url: str, api_key: str | None, model: str,
        timeout: float = 30.0,
    ) -> str | None:
        """调用多模态 LLM 生成图片语义描述。"""
        import base64
        import httpx

        # 根据扩展名推断 MIME 类型
        ext_to_mime = {
            "png": "image/png", "jpg": "image/jpeg", "jpeg": "image/jpeg",
            "tiff": "image/tiff", "tif": "image/tiff", "bmp": "image/bmp",
        }
        ext = filename.rsplit(".", 1)[-1].lower() if "." in filename else "png"
        mime_type = ext_to_mime.get(ext, "image/png")

        # 规范化端点：兼容 base url（.../v1）、带 /v1 但无端点、已含完整端点三种配置
        api_url = api_url.rstrip("/")
        if not api_url.endswith("/chat/completions"):
            if not api_url.endswith("/v1"):
                api_url += "/v1"
            api_url += "/chat/completions"

        b64_data = base64.b64encode(raw_bytes).decode("ascii")
        data_url = f"data:{mime_type};base64,{b64_data}"

        body = {
            "model": model,
            "messages": [
                {
                    "role": "user",
                    "content": [
                        {
                            "type": "image_url",
                            "image_url": {"url": data_url},
                        },
                        {
                            "type": "text",
                            "text": (
                                "请描述这张图片的内容。如果是文档截图，请描述文档的结构和主要信息；"
                                "如果是图表，请描述图表类型和数据趋势；如果是自然图片，请描述场景和主要元素。"
                                "请用中文回答，控制在 200 字以内。"
                            ),
                        },
                    ],
                }
            ],
            "max_tokens": 512,
        }

        headers = {"Content-Type": "application/json"}
        if api_key:
            headers["Authorization"] = f"Bearer {api_key}"

        async with httpx.AsyncClient(timeout=timeout) as client:
            resp = await client.post(api_url, json=body, headers=headers)
            resp.raise_for_status()
            data = resp.json()

        # 提取 OpenAI 兼容格式的回复
        choices = data.get("choices", [])
        if choices:
            content = choices[0].get("message", {}).get("content", "")
            if content:
                logger.info("Multimodal LLM returned description for %s (len=%d)", filename, len(content))
                return content.strip()

        logger.warning("Multimodal LLM returned empty response for %s", filename)
        return None

    async def _build_document(
        self, full_text: str, title: str, ocr_blocks: list[dict] | None = None,
    ) -> dict:
        full_text = full_text.strip()
        sections = PdfParser._extract_sections(full_text)
        return {
            "title": title,
            "raw_text": full_text,
            "sections": sections,
            "tables": [],
            "images": [],
            "ocr_blocks": ocr_blocks or [],
        }


class AudioAsrParser(BaseParser):
    """音频 ASR 解析器（可运行骨架 + 可降级）。

    只认任务级 payload.asrConfig（知识库配置页「音频转写」开关 + ASR 模型，由模型管理页解析），
    不再回退部署级 ENABLE_ASR / ASR_API_URL / ASR_MODEL 等环境变量配置。
    未启用或未配置时给出明确提示，不把音频字节误当文本入库；转写文本按普通文档结构返回，
    直接进 BM25/向量索引。
    """

    SUPPORTED = {"mp3", "wav", "m4a", "flac", "ogg", "aac"}

    def __init__(self, config=None) -> None:
        self._config = config
        self._task_asr_config: dict | None = None

    @staticmethod
    def _pipeline_of(config):
        if config is None:
            return None
        # ParserService 传入的是 settings.pipeline；兼容直接传入 settings 的调用方
        return getattr(config, "pipeline", config)

    def apply_asr_overrides(self, asr_config: dict | None) -> None:
        """注入任务级 ASR 配置（来自 Java 端从 kb_model 解析的 apiUrl/apiKey/model），单次任务后立即清空。"""
        self._task_asr_config = asr_config or {}

    def _resolve_client(self):
        """仅按任务级配置解析 ASR 客户端；任务级配置用后即清，防止泄漏到下一个任务。无则返回 None。"""
        task_cfg = self._task_asr_config or {}
        self._task_asr_config = None
        if not task_cfg:
            return None
        if "enabled" in task_cfg and not task_cfg.get("enabled"):
            return None
        api_url = task_cfg.get("apiUrl")
        model = task_cfg.get("model")
        if not api_url or not model:
            return None
        from app.worker.ingest.asr_client import AsrClient
        pipeline = self._pipeline_of(self._config)
        return AsrClient(
            api_url=api_url,
            api_key=task_cfg.get("apiKey"),
            model=model,
            timeout=getattr(pipeline, "asr_timeout", 120.0) if pipeline is not None else 120.0,
        )

    async def parse(self, raw_text: str) -> dict:
        return await TextParser().parse(raw_text)

    async def parse_bytes(self, raw_bytes: bytes, filename: str = "") -> dict:
        client = self._resolve_client()
        if client is None or not client.enabled:
            raise RuntimeError(
                "音频 ASR 未启用或未配置 ASR 模型：请在知识库配置页开启「音频转写」并选择 ASR 模型"
                "（并确认模型管理页已配置该模型的 API 地址与密钥）后重试"
            )
        text = await client.transcribe(raw_bytes, filename)
        if not text or not text.strip():
            raise RuntimeError("ASR 转写结果为空")
        clean = text.strip()
        title = filename.rsplit(".", 1)[0] if filename else "音频转写"
        # 用转写正文直接构建文档，保证 sections/raw_text 一致（不把文件名塞进正文）
        doc = await TextParser().parse(clean)
        doc["title"] = title
        doc["asr"] = {"enabled": True, "model": client.model}
        return doc


class MineruPdfParser(BaseParser):
    """PDF 解析器包装：优先 MinerU（公式/版式强），失败降级内置 PdfParser。"""

    def __init__(self, config=None) -> None:
        self._builtin = PdfParser(config=config)
        self._client = None
        pipeline = getattr(config, "pipeline", None) if config is not None else None
        if pipeline is not None and getattr(pipeline, "enable_mineru", False):
            try:
                from app.worker.ingest.mineru_client import MineruClient
                self._client = MineruClient(
                    api_url=getattr(pipeline, "mineru_api_url", None),
                    api_key=getattr(pipeline, "mineru_api_key", None),
                    timeout=getattr(pipeline, "mineru_timeout", 120.0),
                )
                if not self._client.enabled:
                    logger.warning("【解析】ENABLE_MINERU=true 但 MINERU_API_URL 未配置，回退内置 PDF 解析")
                    self._client = None
            except Exception as exc:  # noqa: BLE001
                logger.warning("【解析】MinerU 客户端初始化失败，回退内置: %s", exc)
                self._client = None

    def apply_multimodal_overrides(self, multimodal_config: dict | None) -> None:
        """转发给内置解析器，供 MinerU 失败降级后的扫描页 OCR 使用。"""
        self._builtin.apply_multimodal_overrides(multimodal_config)

    async def parse(self, raw_text: str) -> dict:
        return await self._builtin.parse(raw_text)

    async def parse_bytes(self, raw_bytes: bytes, filename: str = "") -> dict:
        if self._client is not None:
            try:
                result = await self._client.parse_pdf(raw_bytes, filename)
                logger.info("【解析】MinerU 解析成功 | 文件=%s | raw_text=%d", filename, len(result.get("raw_text", "")))
                return result
            except Exception as exc:  # noqa: BLE001 - 降级链：MinerU 失败 → 内置 PDF
                logger.warning("【解析】MinerU 失败，降级内置 PdfParser | 文件=%s | 原因=%s", filename, exc)
        return await self._builtin.parse_bytes(raw_bytes, filename)


# ============ 扩展格式解析器适配器 ============
# 把 extended_parsers 的纯函数（bytes -> dict）接入 BaseParser 接口，
# 使 xmind/csv/epub/odf/rtf/mhtml/宏格式与内置解析器共用同一条调用链。
class _FnParser(BaseParser):
    def __init__(self, fn) -> None:
        self._fn = fn

    async def parse(self, raw_text: str) -> dict:
        # 文本入口兜底：按 UTF-8 转回 bytes，交给同一解析函数。
        # 这些格式生产链路都走二进制，这里仅保证 parse() 调用不抛 NotImplementedError。
        return self._fn(raw_text.encode("utf-8"), "")

    async def parse_bytes(self, raw_bytes: bytes, filename: str = "") -> dict:
        return self._fn(raw_bytes, filename)


class ParserRegistry:
    def __init__(self, config=None, extensions_dir: str | None = None) -> None:
        from functools import partial

        from app.worker.ingest import extended_parsers as ep

        _ocr_parser = ImageOcrParser(config=config)
        _asr_parser = AudioAsrParser(config=config)
        # 用普通 dict：内置优先，扩展 register_parser 可显式覆盖或新增模式
        self._parsers: dict[str, BaseParser] = {
            # P2-13: 音频走 ASR；未启用时 parse_bytes 抛明确提示，不误当文本
            **{ext: _asr_parser for ext in AudioAsrParser.SUPPORTED},
            "text": TextParser(),
            "txt": TextParser(),
            "markdown": MarkdownParser(),
            "md": MarkdownParser(),
            "pdf": MineruPdfParser(config=config),
            "pptx": PptParser(),
            "ppt": PptParser(),
            "docx": DocxParser(),
            "doc": DocxParser(),
            "xlsx": ExcelParser(),
            "xls": ExcelParser(),
            "html": HtmlParser(),
            "htm": HtmlParser(),
            "ocr": _ocr_parser,
            "mixed": _ocr_parser,
            # WeKnora 对齐：扩展格式（标准库实现，无新依赖）
            "xmind": _FnParser(ep.parse_xmind),
            "csv": _FnParser(ep.parse_csv),
            "epub": _FnParser(ep.parse_epub),
            "odt": _FnParser(ep.parse_odf),
            "ods": _FnParser(ep.parse_odf),
            "odp": _FnParser(ep.parse_odf),
            "rtf": _FnParser(ep.parse_rtf),
            "mhtml": _FnParser(ep.parse_mhtml),
            "docm": _FnParser(partial(ep.parse_ooxml_macro, kind="docm")),
            "pptm": _FnParser(partial(ep.parse_ooxml_macro, kind="pptm")),
        }
        self._sources: dict[str, str] = {mode: "builtin" for mode in self._parsers}
        self.config = config
        self._discover_extensions(extensions_dir)
        self._apply_engine_config()

    def get_parser(self, parse_mode: str) -> BaseParser:
        parser = self._parsers.get(parse_mode, self._parsers["text"])
        logger.info("【解析器】已选择解析器 | parse_mode=%s | parser=%s", parse_mode, parser.__class__.__name__)
        return parser

    def apply_asr_overrides(self, asr_config: dict | None) -> None:
        """把任务级 ASR 配置注入所有支持覆盖的解析器（含外挂引擎包装）。"""
        for parser in self._parsers.values():
            fn = getattr(parser, "apply_asr_overrides", None)
            if callable(fn):
                fn(asr_config)

    # ---------- 外部解析引擎：按文件类型配置 + 失败回退内置 ----------

    def _apply_engine_config(self) -> None:
        """应用 RAG_PARSER_ENGINES：用 HttpEngineParser 包装对应 mode 的现有解析器。

        顺序：内置 → L2 扩展 → 外挂引擎。外挂以当前解析器为 fallback，
        调用失败时回退它，保证不阻断入库。未配置时本方法不产生任何变化。
        """
        try:
            from app.worker.ingest.parser_engines import (
                HttpEngineParser,
                load_engine_specs,
            )
        except Exception as exc:  # noqa: BLE001 - 引擎模块异常不应阻断解析服务
            logger.warning("【解析器】外部引擎模块加载失败，跳过 | err=%s", exc)
            return
        specs = load_engine_specs()
        for mode, spec in specs.items():
            if mode not in self._parsers:
                logger.warning("【解析器】引擎配置了未知 mode，跳过 | mode=%s", mode)
                continue
            fallback = self._parsers[mode]
            self._parsers[mode] = HttpEngineParser(spec, fallback, mode)
            self._sources[mode] = "engine"
            logger.info(
                "【解析器】已挂载外部引擎 | mode=%s | engine=%s | url=%s",
                mode, spec.display_name, spec.url,
            )

    def engine_status(self) -> dict[str, dict]:
        """诊断：每个 mode 的解析器来源与引擎信息。"""
        status: dict[str, dict] = {}
        for mode, parser in self._parsers.items():
            item: dict = {
                "parser": parser.__class__.__name__,
                "source": self._sources.get(mode, "builtin"),
            }
            spec = getattr(parser, "spec", None)
            if spec is not None:
                item.update({
                    "engine": spec.display_name,
                    "url": spec.url,
                    "timeout": spec.timeout,
                    "api_key_configured": bool(spec.api_key),
                })
            status[mode] = item
        return status

    # ---------- L2 扩展点：注册与自动发现 ----------

    def register_parser(self, modes: str | tuple[str, ...] | list[str], parser: BaseParser,
                        *, override: bool = False) -> None:
        """注册一个或多个解析模式对应的解析器（编程式扩展入口）。

        Args:
            modes: 单个模式字符串或模式集合，如 "markdown" 或 ("mdx", "md").
            parser: BaseParser 子类实例。
            override: 是否允许覆盖已有模式；默认 False 保护内置解析器不被意外替换。
        """
        if isinstance(modes, str):
            modes = (modes,)
        if not isinstance(parser, BaseParser):
            raise TypeError("parser 必须是 BaseParser 子类实例")
        for mode in modes:
            key = mode.lower()
            if key in self._parsers and not override:
                logger.warning("【解析器扩展】模式已存在，跳过（override=False）| mode=%s | existing=%s",
                               key, self._parsers[key].__class__.__name__)
                continue
            self._parsers[key] = parser
            self._sources[key] = "extension"
            logger.info("【解析器扩展】注册成功 | mode=%s | parser=%s", key, parser.__class__.__name__)

    def _discover_extensions(self, extensions_dir: str | None) -> None:
        """从目录动态加载外部解析器（L2「实现扩展点」级，零改主线）。

        目录来源优先级：显式参数 > 环境变量 RAG_PARSER_EXTENSIONS_DIR > 默认值。
        目录不存在时静默跳过（开箱即用，不强迫用户建目录）。
        """
        directory = extensions_dir or os.getenv("RAG_PARSER_EXTENSIONS_DIR", DEFAULT_EXTENSIONS_DIR)
        path = Path(directory)
        if not path.is_dir():
            logger.debug("【解析器扩展】扩展目录不存在，跳过 | dir=%s", path)
            return
        loaded = 0
        for py_file in sorted(path.glob("*.py")):
            if py_file.name.startswith("_"):
                continue
            try:
                loaded += self._load_parser_module(py_file)
            except Exception:
                logger.exception("【解析器扩展】加载失败，已跳过 | file=%s", py_file.name)
        logger.info("【解析器扩展】发现完成 | dir=%s | 新增模式数=%d | 总模式数=%d",
                    path, loaded, len(self._parsers))

    def _load_parser_module(self, py_file: Path) -> int:
        """加载单个扩展模块，实例化声明了 SUPPORTED_MODES 的 BaseParser 子类。"""
        module_name = f"airag_parser_ext_{py_file.stem}"
        spec = importlib.util.spec_from_file_location(module_name, py_file)
        if spec is None or spec.loader is None:
            logger.warning("【解析器扩展】无法加载模块 | file=%s", py_file)
            return 0
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        count = 0
        for _name, obj in inspect.getmembers(module, inspect.isclass):
            if obj is BaseParser or not issubclass(obj, BaseParser):
                continue
            if obj.__module__ != module.__name__:
                continue
            modes = getattr(obj, "SUPPORTED_MODES", None)
            if not modes:
                continue
            if isinstance(modes, str):
                modes = (modes,)
            try:
                parser = obj(config=self.config)
            except TypeError:
                parser = obj()
            for mode in modes:
                self.register_parser(mode, parser, override=True)
                count += 1
            logger.info("【解析器扩展】已加载 | file=%s | class=%s | modes=%s",
                        py_file.name, obj.__name__, list(modes))
        return count

    def supported_modes(self) -> list[str]:
        """所有已注册模式及其来源，供诊断/管理页展示。"""
        return sorted(self._parsers.keys())

    def extension_sources(self) -> dict[str, str]:
        """mode → 来源（builtin / extension），诊断用。"""
        return dict(self._sources)
