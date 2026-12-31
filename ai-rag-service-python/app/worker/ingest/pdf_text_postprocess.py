"""PDF 文本层后处理：清理图表噪声与字形伪影。

借鉴 WeKnora docreader 中业界常见的纯文本规则并自研轻量实现，零新依赖：

1. PDF 字形伪影修复（U+FFFE/U+FFFF 占位符、软连字符、跨行断词拼接）
2. 孤立标点行合并（PDF 基线微偏导致 "Figure 1" 与 ":" 分成两行）
3. 图注上方图内标签行清理（保留紧邻的正文段落与数值表格）
4. 图表坐标轴/图例碎片行清理（需图表上下文佐证，且保护数值表格）

设计约束：
- 默认开启，ENABLE_PDF_TEXT_POSTPROCESS=false 可关闭；
- 任何异常一律返回原文，绝不因后处理让 PDF 解析失败；
- 只作用于 PDF 解析出的正文文本，不改变清洗/表格/图片链路。
"""

from __future__ import annotations

import logging
import os
import re

logger = logging.getLogger(__name__)


def _env_bool(name: str, default: bool) -> bool:
    raw = os.getenv(name)
    if raw is None:
        return default
    return raw.strip().lower() in ("1", "true", "yes", "on")


ENABLE_PDF_TEXT_POSTPROCESS = _env_bool("ENABLE_PDF_TEXT_POSTPROCESS", True)

# pdfium / Adobe 文本层常以 U+FFFE 表示缺失的连字或连字符
_ARTIFACT_RE = re.compile(r"[\u00ad\u200b-\u200f\ufeff\ufffe\uffff]")
_HYPHEN_BREAK_RE = re.compile(r"([A-Za-z])-\s*\n\s*([A-Za-z])")

# 图表坐标轴刻度、层标记、训练曲线标签等常见碎片行
_CHART_DEBRIS_RE = re.compile(
    r"^(?:"
    r"[\d\s.]+|"
    r"\d{1,2}|"
    r"\d+\s*[- ]\s*layer|"
    r"iter\.\s*\(1e4\)|"
    r"(?:training|test)\s+error\s*\(%\)"
    r")$",
    re.IGNORECASE,
)
_CHART_CONTEXT_RE = re.compile(
    r"(?:\bFigure\s+\d+\b|图\s*\d+|iter\.\s*\(1e4\)|"
    r"\b(?:training|test)\s+error\b|\d+\s*[- ]\s*layer)",
    re.IGNORECASE,
)
_FIGURE_CAPTION_RE = re.compile(r"^(?:Figure\s+\d+\b|图\s*\d+)", re.IGNORECASE)
_NUMERIC_LINE_RE = re.compile(r"^[+-]?(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d+)?%?$")
_PUNCT_ONLY_RE = re.compile(r"^[.,;:!?…·]{1,4}$")


def _sanitize_artifacts(text: str) -> str:
    """清除不可见伪影并修复跨行断词（hy-\\nphenation → hyphenation）。"""
    text = _HYPHEN_BREAK_RE.sub(r"\1\2", text)
    text = _ARTIFACT_RE.sub("", text)
    # 伪影删除后可能留下悬空行尾空格，清理但不合并原有换行
    return re.sub(r"[ \t]+\n", "\n", text)


def _merge_orphan_punctuation(text: str) -> str:
    """把独立成行的标点附到上一行末尾。"""
    lines = text.split("\n")
    out: list[str] = []
    for line in lines:
        t = line.strip()
        if out and _PUNCT_ONLY_RE.fullmatch(t):
            suffix = t
            prev = out[-1]
            out[-1] = (prev + suffix) if prev and not prev.endswith((" ", "-")) else (prev + " " + suffix).strip()
        else:
            out.append(line)
    return "\n".join(out)


def _tail_looks_like_numeric_table(lines: list[str]) -> bool:
    """判断尾部是否为带标签的数值表格，避免把表格数值当图表碎片删掉。"""
    tail = [line.strip() for line in lines[-10:] if line.strip()]
    if len(tail) < 2:
        return False
    # 标签行 + 后续至少 2 行连续数值（避免把单个「标签 + 数值」误判成表格）
    for idx, head in enumerate(tail[:-2]):
        if head and any(ch.isalpha() or "\u4e00" <= ch <= "\u9fff" for ch in head):
            if all(_NUMERIC_LINE_RE.fullmatch(v) for v in tail[idx + 1 :]):
                return True
    # 交替出现的「标签 / 数值」对
    pairs = 0
    idx = len(tail) - 1
    while idx >= 1:
        label, value = tail[idx - 1], tail[idx]
        if (
            label
            and len(label) <= 60
            and any(ch.isalpha() or "\u4e00" <= ch <= "\u9fff" for ch in label)
            and _NUMERIC_LINE_RE.fullmatch(value)
        ):
            pairs += 1
            idx -= 2
        else:
            break
    return pairs >= 2


def _is_figure_interior_line(line: str) -> bool:
    """图注上方「非正文、非表格」的短标签行判定。"""
    t = line.strip()
    if not t or _FIGURE_CAPTION_RE.match(t):
        return False
    if _CHART_DEBRIS_RE.fullmatch(t):
        return True
    # 长句或带句末标点的自然语言行视为正文段落尾部，保留
    if t.endswith((".", "。", "!", "?", "！", "？")) and len(t) >= 15:
        return False
    if len(t.split()) >= 7:
        return False
    return len(t) <= 40


def _strip_lines_above_figure_captions(text: str) -> str:
    """删除紧邻图注上方的图内标签行（保留正文与数值表格）。"""
    lines = text.split("\n")
    out: list[str] = []
    for line in lines:
        if _FIGURE_CAPTION_RE.match(line.strip()):
            while out and _is_figure_interior_line(out[-1]):
                if _tail_looks_like_numeric_table(out):
                    break
                out.pop()
        out.append(line)
    return "\n".join(out)


def _is_chart_debris_line(line: str) -> bool:
    t = line.strip()
    if not t:
        return False
    if _CHART_DEBRIS_RE.fullmatch(t):
        return True
    # 刻度序列，如 "0 1 2 3 4 5"
    return bool(re.fullmatch(r"[\d\s.()-]+", t)) and len(t) <= 24 and sum(c.isdigit() for c in t) >= 3


def _strip_chart_text_debris(text: str) -> str:
    """删除连续成片的坐标轴/图例文本，需图表上下文佐证且非数值表格。"""
    lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n")
    out: list[str] = []
    i = 0
    while i < len(lines):
        if _is_chart_debris_line(lines[i]):
            j = i
            while j < len(lines) and (_is_chart_debris_line(lines[j]) or not lines[j].strip()):
                j += 1
            context = "\n".join(lines[max(0, i - 1) : min(len(lines), j + 1)])
            if (
                j - i >= 3
                and _CHART_CONTEXT_RE.search(context)
                and not _tail_looks_like_numeric_table(lines[max(0, i - 2) : j])
            ):
                i = j
                continue
        out.append(lines[i])
        i += 1
    return "\n".join(out)


def postprocess_page_text(text: str | None) -> str:
    """对单页 PDF 正文做文本层后处理；关闭或异常时原样返回。"""
    if not ENABLE_PDF_TEXT_POSTPROCESS or not text:
        return text or ""
    try:
        result = _sanitize_artifacts(text)
        result = _merge_orphan_punctuation(result)
        result = _strip_lines_above_figure_captions(result)
        result = _strip_chart_text_debris(result)
        return result
    except Exception as exc:  # noqa: BLE001 - 后处理异常一律回退原文
        logger.warning("【PDF后处理】失败，回退原始文本 | err=%s", exc)
        return text
