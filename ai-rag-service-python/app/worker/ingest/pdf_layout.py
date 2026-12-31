"""PDF 文本层增强：隐藏文本过滤 + 版面阅读顺序（借鉴 WeKnora docreader）。

只摘取两个高价值点，不移植 WeKnora 2509 行的完整 PDF 引擎：

1. 隐藏文本过滤（render-mode 3 的不可见文本 + 页面外字形）
   —— 防隐藏文本 prompt injection：PDF 里肉眼不可见的文字常被用来诱导 RAG 模型。
2. 版面阅读顺序（多栏 XY-cut 切分 + 字形按行重组 + 大字号标题识别）
   —— 双栏论文按物理坐标切列后线性化，避免左右栏文字交替错乱。

设计约束（与本项目一致）：
- 默认开启：ENABLE_PDF_LAYOUT 缺省为 true；排障或回归验证时可显式设为 false 关闭。
- 失败可控：任何异常/字形为空/结果异常都回退到调用方传入的原始 extract_text，
  绝不因增强逻辑让一个 PDF 解析失败。
- 零新依赖：只用环境里已有的 pypdfium2。
"""

from __future__ import annotations

import logging
import os
import statistics
import unicodedata

logger = logging.getLogger(__name__)


def _env_bool(name: str, default: bool) -> bool:
    raw = os.getenv(name)
    if raw is None:
        return default
    return raw.strip().lower() in ("1", "true", "yes", "on")


def _env_float(name: str, default: float) -> float:
    try:
        return float(os.getenv(name, "").strip() or default)
    except (ValueError, TypeError):
        return default


def _env_int(name: str, default: int) -> int:
    try:
        return int(os.getenv(name, "").strip() or default)
    except (ValueError, TypeError):
        return default


# 开关：默认开启，隐藏文本过滤与多栏阅读顺序开箱即用；显式 false 可关闭
ENABLE_PDF_LAYOUT = _env_bool("ENABLE_PDF_LAYOUT", True)
# 无 Unicode map 的字体抽出的是 private-use 码点，embedding 按多 token 计且检索永远匹配不到。
# 借鉴 Onyx：整页 private-use 占比超阈值时丢弃该页文本；默认开启，显式 false 可关闭。
DROP_UNMAPPED_GLYPH_TEXT = _env_bool("RAG_PDF_DROP_UNMAPPED_GLYPH_TEXT", True)
PRIVATE_USE_MAX_RATIO = _env_float("RAG_PDF_PRIVATE_USE_MAX_RATIO", 0.5)
FILTER_HIDDEN_TEXT = _env_bool("RAG_PDF_FILTER_HIDDEN_TEXT", True)
WORD_GAP_WIDTH_RATIO = _env_float("RAG_PDF_WORD_GAP_WIDTH_RATIO", 0.4)
MIN_HEADING_LINE_CHARS = _env_int("RAG_PDF_MIN_HEADING_LINE_CHARS", 8)
MARGIN_COL_WIDTH_RATIO = _env_float("RAG_PDF_MARGIN_COL_WIDTH_RATIO", 0.12)
MAX_LAYOUT_DEPTH = 10


def is_unmapped_glyph_text(text: str | None) -> bool:
    """无 Unicode map 的字体抽出的是 private-use 码点（Unicode Co 区）。

    这类文本 embedding 会按多个 token 计、检索永远匹配不到用户 query，
    和 Onyx 一样按比例判定整页为乱码文本。
    """
    if not text:
        return False
    visible = 0
    private_use = 0
    for ch in text:
        if ch.isspace():
            continue
        visible += 1
        if unicodedata.category(ch) == "Co":
            private_use += 1
    if visible == 0:
        return False
    return private_use > visible * PRIVATE_USE_MAX_RATIO


def _collect_invisible_boxes(page, raw) -> list:
    """render-mode 3（不可见）文本对象的包围盒。"""
    boxes: list = []
    try:
        for obj in page.get_objects():
            if obj.type != raw.FPDF_PAGEOBJ_TEXT:
                continue
            try:
                mode = raw.FPDFTextObj_GetTextRenderMode(obj.raw)
            except Exception:
                continue
            if mode != raw.FPDF_TEXTRENDERMODE_INVISIBLE:
                continue
            try:
                left, bottom, right, top = obj.get_bounds()
            except Exception:
                continue
            boxes.append((min(left, right), min(bottom, top), max(left, right), max(bottom, top)))
    except Exception:
        return []
    return boxes


def _point_in_boxes(x: float, y: float, boxes: list) -> bool:
    return any(x0 <= x <= x1 and y0 <= y <= y1 for x0, y0, x1, y1 in boxes)


def _page_chars(textpage, page, raw) -> tuple[list, float, bool]:
    """取字形列表，过滤不可见/页外字形。返回 (chars, page_width, 是否过滤过)。"""
    n = textpage.count_chars()
    if n <= 0:
        return [], 0.0, False
    try:
        crop_left, crop_bottom, crop_right, crop_top = page.get_cropbox()
        crop_left, crop_right = min(crop_left, crop_right), max(crop_left, crop_right)
        crop_bottom, crop_top = min(crop_bottom, crop_top), max(crop_bottom, crop_top)
    except Exception:
        width, height = page.get_size()
        crop_left, crop_bottom, crop_right, crop_top = 0, 0, width, height
    width = crop_right - crop_left
    invisible = _collect_invisible_boxes(page, raw) if FILTER_HIDDEN_TEXT else []

    chars: list = []
    filtered = False
    for i in range(n):
        try:
            left, _, right, _ = textpage.get_charbox(i)
            try:
                _, bottom, _, top = textpage.get_charbox(i, loose=True)
            except TypeError:
                _, bottom, _, top = textpage.get_charbox(i)
        except Exception:
            continue
        ch = textpage.get_text_range(i, 1)
        if ch in ("\r", "\n"):
            continue
        x0, x1 = (left, right) if left <= right else (right, left)
        y0, y1 = (bottom, top) if bottom <= top else (top, bottom)
        if FILTER_HIDDEN_TEXT:
            if x1 < crop_left or x0 > crop_right or y1 < crop_bottom or y0 > crop_top:
                filtered = True
                continue
            if invisible and _point_in_boxes((x0 + x1) / 2, (y0 + y1) / 2, invisible):
                filtered = True
                continue
        chars.append({"x0": x0, "y0": y0, "x1": x1, "y1": y1, "ch": ch})
    return chars, width, filtered


def _find_split(items: list, min_gap: float):
    """找一条贯通全高的空白竖带作为分栏切线。"""
    if not items:
        return None
    intervals = sorted(((s["x0"], s["x1"]) for s in items), key=lambda iv: iv[0])
    cur_end = intervals[0][1]
    best_gap, best_cut = 0.0, None
    for a, b in intervals[1:]:
        gap = a - cur_end
        if gap >= min_gap and gap > best_gap:
            best_gap, best_cut = gap, cur_end + gap / 2
        if b > cur_end:
            cur_end = b
    return best_cut


def _split_columns(chars: list, scale: float, width: float, depth: int = 0) -> list:
    if len(chars) <= 1 or depth > MAX_LAYOUT_DEPTH:
        return [chars]
    min_gap = max(scale * 2.5, width * 0.04)
    cut = _find_split(chars, min_gap)
    if cut is None:
        return [chars]
    left = [c for c in chars if (c["x0"] + c["x1"]) / 2 < cut]
    right = [c for c in chars if (c["x0"] + c["x1"]) / 2 >= cut]
    if not left or not right:
        return [chars]
    return _split_columns(left, scale, width, depth + 1) + _split_columns(right, scale, width, depth + 1)


def _is_artifact_column(chars: list, width: float) -> bool:
    """剔除窄边栏/竖排水印（arXiv 侧栏等），只靠几何特征。"""
    if not chars or width <= 0:
        return True
    span = max(c["x1"] for c in chars) - min(c["x0"] for c in chars)
    if span <= 0:
        return True
    lines = _group_lines(chars)
    single_frac = (sum(1 for ln in lines if len(ln["text"]) <= 2) / len(lines)) if lines else 0.0
    if span / width < MARGIN_COL_WIDTH_RATIO and single_frac >= 0.45:
        return True
    ys = [(c["y0"] + c["y1"]) / 2 for c in chars]
    y_span = max(ys) - min(ys)
    if y_span > span * 3.5 and len(chars) >= 8 and single_frac >= 0.35:
        return True
    return False


def _join_line_glyphs(ln_sorted: list) -> str:
    """按水平间距推断词间空格。数字 kerning 间隙不插空格，避免 ``124``→``1 24``。"""
    if not ln_sorted:
        return ""
    widths = [c["x1"] - c["x0"] for c in ln_sorted if c["x1"] > c["x0"]]
    med_w = statistics.median(widths) if widths else 1.0
    threshold = med_w * WORD_GAP_WIDTH_RATIO
    parts: list[str] = []
    for i, cur in enumerate(ln_sorted):
        ch = cur["ch"]
        if i == 0:
            parts.append(ch)
            continue
        prev = ln_sorted[i - 1]
        if ch.isspace() or prev["ch"].isspace():
            if not ch.isspace() or (parts and not parts[-1].endswith(" ")):
                parts.append(ch)
            continue
        gap = cur["x0"] - prev["x1"]
        numeric_pair = (
            prev["ch"] in "0123456789.,%+"
            and ch in "0123456789.,%+"
            and (prev["ch"].isdigit() or ch.isdigit())
        )
        parts.append(" " if (gap > threshold and not numeric_pair) else "")
        parts.append(ch)
    return "".join(parts).strip()


def _group_lines(chars: list) -> list:
    if not chars:
        return []
    heights = [c["y1"] - c["y0"] for c in chars if c["y1"] - c["y0"] > 0]
    med_h = statistics.median(heights) if heights else 1.0
    ordered = sorted(chars, key=lambda c: -(c["y0"] + c["y1"]) / 2)
    lines: list = []
    cur: list = []
    ref = None
    for c in ordered:
        yc = (c["y0"] + c["y1"]) / 2
        if ref is None or abs(yc - ref) <= 0.5 * med_h:
            cur.append(c)
            ref = yc if ref is None else ref
        else:
            lines.append(cur)
            cur = [c]
            ref = yc
    if cur:
        lines.append(cur)
    out: list = []
    for ln in lines:
        ln_sorted = sorted(ln, key=lambda c: c["x0"])
        text = _join_line_glyphs(ln_sorted)
        if not text:
            continue
        hs = [c["y1"] - c["y0"] for c in ln_sorted if c["y1"] - c["y0"] > 0]
        out.append({"h": statistics.median(hs) if hs else med_h, "text": text})
    return out


def _segments_to_markdown(lines: list) -> str:
    if not lines:
        return ""
    body = statistics.median([ln["h"] for ln in lines])
    levels: list[int] = []
    for ln in lines:
        txt = ln["text"]
        if (body <= 0 or len(txt) > 80 or len(txt) < MIN_HEADING_LINE_CHARS
                or txt[-1:] in ".。!！?？,，;；:："):
            levels.append(0)
            continue
        r = ln["h"] / body
        levels.append(1 if r >= 2.0 else 2 if r >= 1.6 else 3 if r >= 1.35 else 0)
    # 若过多行被判为标题，说明字号分布不可信，全部降级为正文
    if sum(1 for x in levels if x) > max(1, int(0.4 * len(lines))):
        levels = [0] * len(lines)
    return "\n".join(
        ("#" * lv + " " + ln["text"]) if lv else ln["text"]
        for ln, lv in zip(lines, levels)
    )


def _chars_to_layout_markdown(chars: list, scale: float, width: float) -> str:
    cols = _split_columns(chars, scale, width)
    kept = [c for c in cols if not _is_artifact_column(c, width)]
    if not kept and cols:
        kept = [max(cols, key=lambda c: max(x["x1"] for x in c) - min(x["x0"] for x in c))]
    blocks: list[str] = []
    for col in kept:
        md = _segments_to_markdown(_group_lines(col))
        if md:
            blocks.append(md)
    return "\n".join(blocks)


def extract_page_text_layout(page, *, fallback_text: str | None = None) -> tuple[str, bool]:
    """对单个 pdfplumber 页做版面增强。

    pdfplumber 底层是 pdfminer，拿不到 pypdfium2 的 render-mode 与字形 box，
    因此这里用 pypdfium2 重新打开同一份 PDF 按页取字形。调用方需传入
    ``page.pdf``（pdfplumber 的 PDF 对象）以便拿到字节流；更简单可靠的做法
    是由调用方传入原始 bytes + 页码，见 ``extract_page_text_from_bytes``。

    Returns:
        (text, applied) —— applied=True 表示增强实际生效，False 表示回退原文本。
    """
    raise NotImplementedError("请改用 extract_page_text_from_bytes")


def extract_page_text_from_pdfium(
    pdf, page_index: int, *, fallback_text: str = ""
) -> tuple[str, bool]:
    """复用已打开的 pypdfium2 PdfDocument 提取单页版面文本（大文件逐页解析避免重复打开）。"""
    if not ENABLE_PDF_LAYOUT:
        return fallback_text, False
    textpage = None
    try:
        import pypdfium2 as pdfium

        if page_index < 0 or page_index >= len(pdf):
            return fallback_text, False
        page = pdf[page_index]
        textpage = page.get_textpage()
        chars, width, filtered = _page_chars(textpage, page, pdfium.raw)
        if not chars:
            return fallback_text, False
        heights = [c["y1"] - c["y0"] for c in chars if c["y1"] - c["y0"] > 0]
        scale = (statistics.median(heights) if heights else 1.0) or 1.0
        result = _chars_to_layout_markdown(chars, scale, width)
        if not result.strip():
            return fallback_text, False
        # 增强文本若丢失过多内容（相对原始文本），判定不可信，回退
        if fallback_text and len(result.strip()) < len(fallback_text.strip()) * 0.5:
            logger.debug("【PDF增强】版面结果过短，回退原始文本 | page=%d", page_index + 1)
            return fallback_text, False
        logger.debug(
            "【PDF增强】版面提取生效 | page=%d | 过滤隐藏字形=%s | 字符数=%d",
            page_index + 1, filtered, len(result),
        )
        return result, True
    except Exception as exc:  # noqa: BLE001 - 增强失败一律回退，不阻断解析
        logger.warning("【PDF增强】版面提取失败，回退原始文本 | page=%d | err=%s", page_index + 1, exc)
        return fallback_text, False
    finally:
        if textpage is not None:
            try:
                textpage.close()
            except Exception:  # noqa: BLE001
                pass


def extract_page_text_from_source(
    source, page_index: int, *, fallback_text: str = ""
) -> tuple[str, bool]:
    """用 pypdfium2 对指定页做版面增强；source 可为 PDF 字节或文件路径。"""
    if not ENABLE_PDF_LAYOUT:
        return fallback_text, False
    try:
        import pypdfium2 as pdfium

        pdf = pdfium.PdfDocument(source)
        try:
            return extract_page_text_from_pdfium(pdf, page_index, fallback_text=fallback_text)
        finally:
            pdf.close()
    except Exception as exc:  # noqa: BLE001
        logger.warning("【PDF增强】版面提取失败，回退原始文本 | page=%d | err=%s", page_index + 1, exc)
        return fallback_text, False


def extract_page_text_from_bytes(
    raw_bytes: bytes, page_index: int, *, fallback_text: str = ""
) -> tuple[str, bool]:
    """兼容旧调用：原始 PDF 字节 → 单页版面增强。"""
    return extract_page_text_from_source(raw_bytes, page_index, fallback_text=fallback_text)
