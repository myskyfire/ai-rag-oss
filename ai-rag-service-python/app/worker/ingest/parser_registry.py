import importlib.util
import inspect
import logging
import os
from collections.abc import Mapping
from pathlib import Path

logger = logging.getLogger(__name__)

# L2 扩展点：外部解析器可放入该目录（环境变量覆盖），构造 ParserRegistry 时自动发现。
# 约定：模块内定义 BaseParser 子类，并用类属性 SUPPORTED_MODES = ("mode1", "mode2") 声明支持的解析模式。
DEFAULT_EXTENSIONS_DIR = "extensions/parsers"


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
        pipeline = getattr(config, "pipeline", None) if config is not None else None
        if pipeline is not None:
            self._enable_table = bool(getattr(pipeline, "enable_pdf_table", False))

    async def parse(self, raw_text: str) -> dict:
        return await self._build_document(raw_text, "Imported PDF")

    async def parse_bytes(self, raw_bytes: bytes, filename: str = "") -> dict:
        try:
            import pdfplumber
            from io import BytesIO

            text_parts: list[str] = []
            page_ranges: list[dict] = []  # [{page_num, start_char, end_char}]
            image_placeholders: list[dict] = []
            structured_tables: list[dict] = []  # P2-11: PDF 表格结构化
            char_offset = 0

            with pdfplumber.open(BytesIO(raw_bytes)) as pdf:
                for page in pdf.pages:
                    page_num = page.page_number
                    page_text = page.extract_text()
                    if page_text:
                        text_parts.append(page_text)
                        page_ranges.append({
                            "page": page_num,
                            "start": char_offset,
                            "end": char_offset + len(page_text),
                        })
                        char_offset += len(page_text) + 2  # +2 for "\n\n" join
                    else:
                        # 空页面 → 可能为纯图片页；记录占位符
                        image_placeholders.append({
                            "page": page_num,
                            "type": "image",
                            "description": f"[Image on page {page_num}]",
                        })
                    # P2-11: 表格结构化（默认关闭，开关开启才执行；失败不影响正文）
                    if self._enable_table:
                        try:
                            tables_for_page = self._extract_tables_from_page(page, page_num)
                            structured_tables.extend(tables_for_page)
                            for tbl in tables_for_page:
                                md = tbl.get("markdown")
                                if md:
                                    text_parts.append(md)
                                    page_ranges.append({
                                        "page": page_num,
                                        "start": char_offset,
                                        "end": char_offset + len(md),
                                    })
                                    char_offset += len(md) + 2
                        except Exception as exc:  # noqa: BLE001 - 表格抽取失败降级纯文本
                            logger.warning("PDF 表格抽取失败，本页跳过 | page=%s | file=%s | err=%s", page_num, filename, exc)

            full_text = "\n\n".join(text_parts)
            if not full_text.strip():
                logger.warning("pdfplumber extracted empty text, trying PyPDF2 fallback")
                return await self._parse_pypdf2(raw_bytes, filename)

            title = filename.rsplit(".", 1)[0] if filename else "Imported PDF"
            doc = await self._build_document(full_text, title, page_ranges, image_placeholders,
                                             structured_tables)
            # 抽取内嵌图片的真实字节，供下游落盘 + 生成 image chunk。
            # 抽图失败不阻断文本链路。
            try:
                doc["embedded_images"] = self._extract_images(raw_bytes)
            except Exception as exc:
                logger.warning("PDF 内嵌图片抽取失败，跳过图片 | file=%s | err=%s", filename, exc)
                doc["embedded_images"] = []
            return doc
        except ImportError:
            logger.warning("pdfplumber not installed, falling back to PyPDF2")
            return await self._parse_pypdf2(raw_bytes, filename)

    @staticmethod
    def _extract_images(raw_bytes: bytes) -> list[dict]:
        """抽取 PDF 内嵌图片的真实字节。

        优先 PyMuPDF（提取质量最好）；未安装时降级用 pdfplumber + Pillow：
        - DCTDecode 图片直接是 JPEG 字节；
        - FlateDecode 是原始像素流，用 srcsize + colorspace 重编码为 PNG。

        返回每项：{page, ext, data, width, height}。
        过滤极小图片（图标/项目符号）避免噪声。全部失败时返回空列表，不阻断文本链路。
        """
        images = PdfParser._extract_images_pymupdf(raw_bytes)
        if images:
            return images
        return PdfParser._extract_images_pdfplumber(raw_bytes)

    @staticmethod
    def _extract_images_pymupdf(raw_bytes: bytes) -> list[dict]:
        images: list[dict] = []
        try:
            import fitz  # PyMuPDF
        except ImportError:
            logger.debug("PyMuPDF 未安装，PDF 抽图降级到 pdfplumber")
            return images
        try:
            with fitz.open(stream=raw_bytes, filetype="pdf") as doc:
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
    def _extract_images_pdfplumber(raw_bytes: bytes) -> list[dict]:
        """pdfplumber + Pillow 降级抽图，覆盖未装 PyMuPDF 的环境。"""
        images: list[dict] = []
        try:
            import pdfplumber
            from io import BytesIO
            from PIL import Image
        except ImportError as exc:
            logger.warning("pdfplumber/Pillow 不可用，跳过 PDF 抽图 | err=%s", exc)
            return images

        seen_streams: set[int] = set()
        try:
            with pdfplumber.open(BytesIO(raw_bytes)) as pdf:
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

    async def _parse_pypdf2(self, raw_bytes: bytes, filename: str = "") -> dict:
        try:
            from PyPDF2 import PdfReader
            from io import BytesIO

            reader = PdfReader(BytesIO(raw_bytes))
            text_parts: list[str] = []
            image_placeholders: list[dict] = []
            char_offset = 0
            page_ranges: list[dict] = []

            for i, page in enumerate(reader.pages, start=1):
                page_text = page.extract_text()
                if page_text:
                    text_parts.append(page_text)
                    page_ranges.append({"page": i, "start": char_offset, "end": char_offset + len(page_text)})
                    char_offset += len(page_text) + 2
                else:
                    image_placeholders.append({"page": i, "type": "image", "description": f"[Image on page {i}]"})

            full_text = "\n\n".join(text_parts)
            title = filename.rsplit(".", 1)[0] if filename else "Imported PDF"
            return await self._build_document(full_text, title, page_ranges, image_placeholders)
        except ImportError:
            logger.error("No PDF library available (pdfplumber or PyPDF2)")
            title = filename.rsplit(".", 1)[0] if filename else "Imported PDF"
            return await self._build_document(
                f"[PDF binary content, {len(raw_bytes)} bytes — install pdfplumber for extraction]",
                title,
            )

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
            md_lines = ["| " + " | ".join(rows[0]) + " |", "| " + " | ".join(["---"] * width) + " |"]
            md_lines += ["| " + " | ".join(row) + " |" for row in rows[1:]]
            results.append({
                "page": page_num,
                "rows": rows,
                "markdown": "\n".join(md_lines),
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
            all_sheets_text: list[str] = []
            all_tables: list[dict] = []

            for sheet_name in wb.sheetnames:
                ws = wb[sheet_name]
                table = structure_sheet(ws)
                view = render_text_view(table)
                if view.strip():
                    all_sheets_text.append(view)
                all_tables.append(table.to_dict())

            wb.close()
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
        try:
            from bs4 import BeautifulSoup

            soup = BeautifulSoup(html_text, "html.parser")

            # 移除 script 和 style 元素
            for tag in soup(["script", "style", "nav", "footer", "header"]):
                tag.decompose()

            # Try to get title from <title> tag
            if soup.title and soup.title.string:
                title = soup.title.string.strip()

            # Extract text preserving basic structure
            lines: list[str] = []
            for tag in soup.find_all(["h1", "h2", "h3", "h4", "h5", "h6"]):
                level = int(tag.name[1])
                prefix = "#" * level
                text = tag.get_text(" ", strip=True)
                if text:
                    lines.append(f"{prefix} {text}")

            # 获取 body 文本
            body = soup.body if soup.body else soup
            body_text = body.get_text("\n", strip=True)
            lines.append(body_text)

            full_text = "\n\n".join(lines)
            return await self._build_document(full_text, title)
        except ImportError:
            logger.error("beautifulsoup4 not installed")
            # Fallback: 用基础正则去除 HTML 标签
            import re

            clean = re.sub(r"<script[^>]*>.*?</script>", "", html_text, flags=re.DOTALL | re.IGNORECASE)
            clean = re.sub(r"<style[^>]*>.*?</style>", "", clean, flags=re.DOTALL | re.IGNORECASE)
            clean = re.sub(r"<[^>]+>", " ", clean)
            clean = re.sub(r"\s+", " ", clean).strip()
            return await self._build_document(clean, title)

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

        # 合并全局配置和任务级覆盖（任务级优先）
        task_cfg = self._task_multimodal_config or {}
        # 任务级配置已读取，立即清空防止泄漏到下一个任务
        self._task_multimodal_config = None

        enable_multimodal = (
            task_cfg.get("enabled")
            if "enabled" in task_cfg
            else (self._config and getattr(self._config, "enable_multimodal", False))
        )
        multimodal_model = (
            task_cfg.get("model")
            if "model" in task_cfg
            else (self._config and getattr(self._config, "multimodal_model", None))
        )
        multimodal_api_url = (
            task_cfg.get("apiUrl")
            if "apiUrl" in task_cfg
            else (self._config and getattr(self._config, "multimodal_api_url", None))
        )
        multimodal_api_key = (
            task_cfg.get("apiKey")
            if "apiKey" in task_cfg
            else (self._config and getattr(self._config, "multimodal_api_key", None))
        )
        multimodal_timeout = (
            task_cfg.get("multimodal_timeout")
            if task_cfg and "multimodal_timeout" in task_cfg
            else (self._config and getattr(self._config, "multimodal_timeout", 30.0))
        )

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
    """音频 ASR 解析器（P2-13 可运行骨架）。

    启用：pipeline.enable_asr=True 且配置了 asr_api_url；否则给出明确提示，
    不把音频字节误当文本入库。转写文本按普通文档结构返回，直接进 BM25/向量索引。
    """

    SUPPORTED = {"mp3", "wav", "m4a", "flac", "ogg", "aac"}

    def __init__(self, config=None) -> None:
        self._client = None
        self._enabled = False
        pipeline = getattr(config, "pipeline", None) if config is not None else None
        if pipeline is not None and getattr(pipeline, "enable_asr", False):
            try:
                from app.worker.ingest.asr_client import AsrClient
                self._client = AsrClient(
                    api_url=getattr(pipeline, "asr_api_url", None),
                    api_key=getattr(pipeline, "asr_api_key", None),
                    model=getattr(pipeline, "asr_model", None),
                    timeout=getattr(pipeline, "asr_timeout", 120.0),
                )
                self._enabled = True
                if not self._client.enabled:
                    logger.warning("【解析】ENABLE_ASR=true 但 ASR_API_URL 未配置，音频将无法转写")
            except Exception as exc:  # noqa: BLE001
                logger.warning("【解析】ASR 客户端初始化失败: %s", exc)

    async def parse(self, raw_text: str) -> dict:
        return await TextParser().parse(raw_text)

    async def parse_bytes(self, raw_bytes: bytes, filename: str = "") -> dict:
        if not self._enabled or self._client is None or not self._client.enabled:
            raise RuntimeError(
                "音频 ASR 未启用：需设置 ENABLE_ASR=true 并配置 ASR_API_URL（OpenAI whisper 兼容接口）"
            )
        text = await self._client.transcribe(raw_bytes, filename)
        if not text or not text.strip():
            raise RuntimeError("ASR 转写结果为空")
        clean = text.strip()
        title = filename.rsplit(".", 1)[0] if filename else "音频转写"
        # 用转写正文直接构建文档，保证 sections/raw_text 一致（不把文件名塞进正文）
        doc = await TextParser().parse(clean)
        doc["title"] = title
        doc["asr"] = {"enabled": True, "model": self._client.model}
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


class ParserRegistry:
    def __init__(self, config=None, extensions_dir: str | None = None) -> None:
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
        }
        self._sources: dict[str, str] = {mode: "builtin" for mode in self._parsers}
        self.config = config
        self._discover_extensions(extensions_dir)

    def get_parser(self, parse_mode: str) -> BaseParser:
        parser = self._parsers.get(parse_mode, self._parsers["text"])
        logger.info("【解析器】已选择解析器 | parse_mode=%s | parser=%s", parse_mode, parser.__class__.__name__)
        return parser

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
