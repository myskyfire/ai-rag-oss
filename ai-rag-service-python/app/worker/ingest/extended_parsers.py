"""扩展文档格式解析器：XMind / CSV / EPUB / ODF / RTF / MHTML / OOXML 宏格式。

用途：覆盖 WeKnora 支持、但内置解析器未覆盖的长尾格式，使格式清单对齐 WeKnora。

设计约束：
- 全部基于 Python 标准库（zipfile / csv / xml / email），不引入新依赖。
- 返回结构与内置解析器一致：{title, raw_text, sections, tables, images}。
- 解析失败抛出 ValueError，由调用方决定降级；绝不把二进制字节当正文入库。
- 文件大小上限 32 MiB，防止 zip bomb / 超大主题树拖垮 worker。
"""
from __future__ import annotations

import csv
import io
import json
import re
import zipfile
from email import policy
from email.parser import BytesParser
from xml.etree import ElementTree

MAX_CONTENT_BYTES = 32 * 1024 * 1024

_TEXT_OUTLINE_NS = "urn:oasis:names:tc:opendocument:xmlns:text:1.0"


def _decode_text(raw: bytes) -> str:
    """UTF-8（含 BOM）优先，降级 GBK，再兜底 replace。"""
    for enc in ("utf-8-sig", "utf-8", "gbk"):
        try:
            return raw.decode(enc)
        except UnicodeDecodeError:
            continue
    return raw.decode("utf-8", errors="replace")


def _doc(title: str, raw_text: str, **extra) -> dict:
    """统一的文档结构，sections 保留整篇正文，供下游切块管线消费。"""
    raw_text = raw_text.strip()
    result = {
        "title": title or "未命名文档",
        "raw_text": raw_text,
        "sections": [{"level": 1, "title": title or "Main", "content": raw_text}],
        "tables": [],
        "images": [],
    }
    result.update(extra)
    return result


def _title_of(filename: str, fallback: str) -> str:
    return filename.rsplit(".", 1)[0] if filename else fallback


# ============ XMind ============

def _clean_text(value: object) -> str:
    return value.strip() if isinstance(value, str) else ""


def _xmind_topic_from_json(value: object) -> dict | None:
    if not isinstance(value, dict):
        return None
    note = ""
    notes = value.get("notes")
    if isinstance(notes, dict):
        plain = notes.get("plain")
        if isinstance(plain, dict):
            note = _clean_text(plain.get("content"))
    children: list[dict] = []
    groups = value.get("children")
    if isinstance(groups, dict):
        for group_name in ("attached", "detached", "summary", "callout"):
            group = groups.get(group_name)
            if not isinstance(group, list):
                continue
            for child in group:
                topic = _xmind_topic_from_json(child)
                if topic is not None:
                    children.append(topic)
    return {"title": _clean_text(value.get("title")), "note": note, "children": children}


def _xmind_local_name(tag: str) -> str:
    return tag.rsplit("}", 1)[-1].split(":", 1)[-1]


def _xmind_children(element: Element, name: str) -> list[Element]:
    return [c for c in element if _xmind_local_name(c.tag) == name]


def _xmind_first_child(element: Element, name: str) -> Element | None:
    found = _xmind_children(element, name)
    return found[0] if found else None


def _xmind_element_text(element: Element | None) -> str:
    return "".join(element.itertext()).strip() if element is not None else ""


def _xmind_topic_from_xml(element: Element) -> dict:
    notes = _xmind_first_child(element, "notes")
    plain = _xmind_first_child(notes, "plain") if notes is not None else None
    children: list[dict] = []
    for child_group in _xmind_children(element, "children"):
        for topics in _xmind_children(child_group, "topics"):
            children.extend(_xmind_topic_from_xml(t) for t in _xmind_children(topics, "topic"))
    return {
        "title": _xmind_element_text(_xmind_first_child(element, "title")),
        "note": _xmind_element_text(plain),
        "children": children,
    }


def _xmind_read_content(raw: bytes, formats: tuple[str, ...] = ("json", "xml")) -> tuple[str, bytes]:
    """从 .xmind（zip）读取 content.json 或 content.xml。"""
    try:
        with zipfile.ZipFile(io.BytesIO(raw)) as archive:
            for fmt in formats:
                try:
                    info = archive.getinfo(f"content.{fmt}")
                except KeyError:
                    continue
                if info.flag_bits & 0x1:
                    raise ValueError("加密的 XMind 内容不支持解析")
                if info.file_size > MAX_CONTENT_BYTES:
                    raise ValueError("XMind content 超过 32 MiB 上限")
                with archive.open(info) as entry:
                    payload = entry.read(MAX_CONTENT_BYTES + 1)
                if len(payload) > MAX_CONTENT_BYTES:
                    raise ValueError("XMind content 超过 32 MiB 上限")
                return fmt, payload
    except zipfile.BadZipFile as exc:
        raise ValueError("无效的 XMind 压缩包") from exc
    raise ValueError("XMind 缺少 content.json / content.xml")


def _xmind_single_line(value: str) -> str:
    """把主题里的换行压成单行，避免污染 Markdown 列表结构。"""
    return " ".join(line.strip() for line in value.splitlines() if line.strip())


def _xmind_render_topic(topic: dict, depth: int) -> tuple[list[str], int]:
    lines: list[str] = []
    count = 0
    child_depth = depth
    if topic["title"]:
        lines.append(f"{'  ' * depth}- {_xmind_single_line(topic['title'])}")
        count = 1
        child_depth += 1
    if topic["note"]:
        for note_line in topic["note"].splitlines():
            normalized = note_line.strip()
            lines.append(f"{'  ' * child_depth}{'> ' + normalized if normalized else '>'}")
    for child in topic["children"]:
        child_lines, child_count = _xmind_render_topic(child, child_depth)
        lines.extend(child_lines)
        count += child_count
    return lines, count


def parse_xmind(raw: bytes, filename: str = "") -> dict:
    """解析思维导图：按 sheet 输出 Markdown 大纲，保留主题层级与备注。"""
    fmt, payload = _xmind_read_content(raw)
    sheets: list[dict] = []
    if fmt == "json":
        try:
            values = json.loads(payload)
        except (json.JSONDecodeError, UnicodeDecodeError) as exc:
            # 借鉴 WeKnora：content.json 损坏时回退到包内的 content.xml。
            try:
                fmt, payload = _xmind_read_content(raw, ("xml",))
            except ValueError:
                raise ValueError("无效的 XMind content.json") from exc
            values = None
        if values is None:
            # 已回退到 XML，走 XML 分支解析。
            try:
                root = ElementTree.fromstring(payload)
            except ElementTree.ParseError as exc2:
                raise ValueError("无效的 XMind content.xml") from exc2
            for sheet in _xmind_children(root, "sheet"):
                root_topic = _xmind_first_child(sheet, "topic")
                sheets.append({
                    "title": _xmind_element_text(_xmind_first_child(sheet, "title")),
                    "root": _xmind_topic_from_xml(root_topic) if root_topic is not None else None,
                })
        else:
            if not isinstance(values, list):
                raise ValueError("无效的 XMind content.json：期望 sheet 列表")
            for value in values:
                if not isinstance(value, dict):
                    continue
                sheets.append({
                    "title": _clean_text(value.get("title")),
                    "root": _xmind_topic_from_json(value.get("rootTopic")),
                })
    else:
        try:
            root = ElementTree.fromstring(payload)
        except ElementTree.ParseError as exc:
            raise ValueError("无效的 XMind content.xml") from exc
        for sheet in _xmind_children(root, "sheet"):
            root_topic = _xmind_first_child(sheet, "topic")
            sheets.append({
                "title": _xmind_element_text(_xmind_first_child(sheet, "title")),
                "root": _xmind_topic_from_xml(root_topic) if root_topic is not None else None,
            })

    rendered: list[str] = []
    topic_count = 0
    for index, sheet in enumerate(sheets, start=1):
        if not sheet["root"]:
            continue
        lines, count = _xmind_render_topic(sheet["root"], 0)
        if not lines:
            continue
        title = _xmind_single_line(sheet["title"]) or f"Sheet {index}"
        rendered.append(f"# {title}\n\n" + "\n".join(lines))
        topic_count += count
    if not rendered:
        raise ValueError("XMind 中没有可解析的主题")
    text = "\n\n---\n\n".join(rendered)
    return _doc(
        _title_of(filename, "XMind 导图"), text,
        xmind={"sheet_count": len(rendered), "topic_count": topic_count, "content_format": fmt},
    )


# ============ CSV ============

def parse_csv(raw: bytes, filename: str = "") -> dict:
    """结构化解析 CSV：输出 Markdown 表格 + 与 Excel 对齐的 tables 结构。"""
    text = _decode_text(raw)
    reader = csv.reader(io.StringIO(text))
    rows = [[cell.strip() for cell in row] for row in reader]
    rows = [row for row in rows if any(cell for cell in row)]
    if not rows:
        raise ValueError("CSV 文件为空")
    width = max(len(row) for row in rows)
    rows = [row + [""] * (width - len(row)) for row in rows]
    headers = rows[0]
    data_rows = rows[1:]
    md_lines = ["| " + " | ".join(headers) + " |", "| " + " | ".join(["---"] * width) + " |"]
    md_lines += ["| " + " | ".join(row) + " |" for row in data_rows]
    records = [dict(zip(headers, row)) for row in data_rows]
    table = {
        "sheet": _title_of(filename, "CSV"),
        "header_row": 1,
        "headers": headers,
        "rows": records,
        "merged_ranges": [],
        "complexity": {"mode": "flat", "row_count": len(data_rows), "col_count": width},
    }
    return _doc(_title_of(filename, "CSV 文件"), "\n".join(md_lines), tables=[table])


def _html_to_text(html: str) -> str:
    """HTML → Markdown，保留标题/表格/列表结构（借鉴 WeKnora MHTMLParser）。

    结构保留对 RAG 有实际收益：标题层级供语义切块识别边界，表格转 GFM 后
    单元格引用可被下游 tables 管线复用。markdownify 缺失时降级为纯文本，
    绝不让结构增强变成解析失败。
    """
    try:
        from bs4 import BeautifulSoup, NavigableString
        from markdownify import markdownify as md

        soup = BeautifulSoup(html, "lxml")
        # header/footer/nav 是网页导航噪声，移除以免污染正文（沿用原 HtmlParser 行为）。
        for tag in soup(["script", "style", "noscript", "iframe", "nav", "footer", "header"]):
            tag.decompose()
        # GFM 表格单元格里的裸 | 会被当成列分隔，先转义避免串列。
        for cell in soup.find_all(["td", "th"]):
            for text in cell.find_all(string=True):
                if type(text) is NavigableString and "|" in text:
                    text.replace_with(text.replace("|", "\\|"))
        converted = md(str(soup), heading_style="ATX")
        # 折叠 3+ 连续空行为 2，保留代码块内的空行结构。
        lines: list[str] = []
        blank_run = 0
        for line in converted.replace("\r\n", "\n").replace("\r", "\n").split("\n"):
            if not line.strip():
                blank_run += 1
                if blank_run <= 2:
                    lines.append("")
            else:
                blank_run = 0
                lines.append(line)
        return "\n".join(lines).strip()
    except ImportError:
        # markdownify / bs4 缺失时降级纯文本，保证解析不中断。
        clean = re.sub(r"<script[^>]*>.*?</script>", "", html, flags=re.DOTALL | re.IGNORECASE)
        clean = re.sub(r"<style[^>]*>.*?</style>", "", clean, flags=re.DOTALL | re.IGNORECASE)
        return re.sub(r"[ \t]+", " ", re.sub(r"<[^>]+>", " ", clean)).strip()


# ============ EPUB ============

def _epub_spine_order(archive: zipfile.ZipFile, names: list[str]) -> list[str]:
    """按 OPF spine 顺序排列章节；读不到 spine 时按文件名排序兜底。"""
    try:
        container = ElementTree.fromstring(archive.read("META-INF/container.xml"))
        rootfile = None
        for elem in container.iter():
            if elem.tag.rsplit("}", 1)[-1] == "rootfile":
                rootfile = elem.get("full-path")
                break
        if not rootfile:
            return sorted(names)
        opf = ElementTree.fromstring(archive.read(rootfile))
        base = rootfile.rsplit("/", 1)[0] + "/" if "/" in rootfile else ""
        id_to_href: dict[str, str] = {}
        for elem in opf.iter():
            local = elem.tag.rsplit("}", 1)[-1]
            if local == "item":
                item_id, href = elem.get("id"), elem.get("href")
                if item_id and href:
                    id_to_href[item_id] = (base + href).lstrip("/")
            elif local == "itemref":
                pass
        ordered: list[str] = []
        for elem in opf.iter():
            if elem.tag.rsplit("}", 1)[-1] == "itemref":
                href = id_to_href.get(elem.get("idref", ""), "")
                if href in names:
                    ordered.append(href)
        return ordered + [n for n in sorted(names) if n not in ordered]
    except (KeyError, ElementTree.ParseError):
        return sorted(names)


def parse_epub(raw: bytes, filename: str = "") -> dict:
    """解析 EPUB：按 spine 顺序抽取 XHTML 章节，保留 Markdown 结构 + 内嵌图片。"""
    embedded_images: list[dict] = []
    try:
        with zipfile.ZipFile(io.BytesIO(raw)) as archive:
            names = [n for n in archive.namelist() if n.lower().endswith((".html", ".xhtml", ".htm"))]
            if not names:
                raise ValueError("EPUB 中没有 HTML 章节")
            ordered = _epub_spine_order(archive, names)
            parts: list[str] = []
            for chapter_no, name in enumerate(ordered, start=1):
                body = _html_to_text(_decode_text(archive.read(name)))
                if not body:
                    continue
                # 章节标题：正文已有开头 #/## 标题时不重复添加，仅在没有标题时
                # 用文件名补一个，供下游切块识别章节边界。
                has_own_heading = any(
                    line.lstrip().startswith("# ") or line.lstrip().startswith("## ")
                    for line in body.splitlines()[:5]
                )
                if has_own_heading:
                    parts.append(body)
                else:
                    base = name.rsplit("/", 1)[-1].rsplit(".", 1)[0]
                    heading = re.sub(r"[_-]+", " ", base).strip().title() or f"第{chapter_no}章"
                    parts.append(f"## {heading}\n\n{body}")

            # 抽取内嵌图片（复用 PDF/PPT 的 embedded_images 下游链路）。
            # 过滤极小图（图标/分隔线），限制数量防止超大画册拖垮 worker。
            image_exts = (".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp")
            img_count = 0
            for name in archive.namelist():
                if img_count >= 50:
                    break
                if not name.lower().endswith(image_exts):
                    continue
                try:
                    info = archive.getinfo(name)
                    if info.file_size < 1024 or info.file_size > MAX_CONTENT_BYTES:
                        continue
                    data = archive.read(name)
                    if len(data) < 1024:
                        continue
                    embedded_images.append({
                        "page": img_count + 1,
                        "ext": name.rsplit(".", 1)[-1].lower(),
                        "data": data,
                        "width": 0,
                        "height": 0,
                    })
                    img_count += 1
                except (KeyError, OSError):
                    continue
    except zipfile.BadZipFile as exc:
        raise ValueError("无效的 EPUB 压缩包") from exc
    text = "\n\n".join(p for p in parts if p)
    if not text:
        raise ValueError("EPUB 未抽取到正文")
    result = _doc(_title_of(filename, "EPUB 电子书"), text)
    if embedded_images:
        result["embedded_images"] = embedded_images
    return result


# ============ ODF (odt / ods / odp) ============

def parse_odf(raw: bytes, filename: str = "") -> dict:
    """解析 OpenDocument（odt/ods/odp）：从 content.xml 抽取段落、标题与表格。"""
    try:
        with zipfile.ZipFile(io.BytesIO(raw)) as archive:
            info = archive.getinfo("content.xml")
            if info.file_size > MAX_CONTENT_BYTES:
                raise ValueError("ODF content.xml 超过 32 MiB 上限")
            root = ElementTree.fromstring(archive.read("content.xml"))
    except (zipfile.BadZipFile, KeyError) as exc:
        raise ValueError("无效的 ODF 文件（缺少 content.xml）") from exc
    except ElementTree.ParseError as exc:
        raise ValueError("无效的 ODF content.xml") from exc

    parent = {child: parent for parent in root.iter() for child in parent}
    lines: list[str] = []
    for elem in root.iter():
        local = elem.tag.rsplit("}", 1)[-1]
        if local not in ("h", "p"):
            continue
        # 标题内的段落不重复输出
        if local == "p" and any(_xmind_local_name(anc.tag) == "h" for anc in _iter_ancestors(elem, parent)):
            continue
        text = "".join(elem.itertext()).strip()
        if not text:
            continue
        if local == "h":
            level = int(elem.get(f"{{{_TEXT_OUTLINE_NS}}}outline-level", "1") or 1)
            lines.append("#" * min(max(level, 1), 6) + " " + text)
        else:
            lines.append(text)
    text = "\n\n".join(lines)
    if not text:
        raise ValueError("ODF 未抽取到正文")
    return _doc(_title_of(filename, "OpenDocument 文档"), text)


def _iter_ancestors(elem: Element, parent: dict):
    current = parent.get(elem)
    while current is not None:
        yield current
        current = parent.get(current)


# ============ RTF ============

def parse_rtf(raw: bytes, filename: str = "") -> dict:
    """解析 RTF：去控制字与元数据组，还原 \\uN Unicode。"""
    text = _decode_text(raw)
    if not text.lstrip().startswith("{\\rtf"):
        raise ValueError("无效的 RTF 文件")
    # 元数据组（字体表/颜色表/样式表/info）整段丢弃
    text = re.sub(r"\{\\\*(?:fonttbl|colortbl|stylesheet|info|generator|listtable)\b[^}]*\}", "", text, flags=re.IGNORECASE)
    text = re.sub(r"\\u(-?\d+)\??", lambda m: chr(int(m.group(1)) % 65536), text)
    text = re.sub(r"\\[a-zA-Z]+-?\d* ?", " ", text)  # 控制字
    text = text.replace("\\{", "{").replace("\\}", "}").replace("\\\\", "\\")
    text = re.sub(r"[{}]", "", text)
    text = re.sub(r"[ \t]{2,}", " ", text)
    text = re.sub(r"\n{3,}", "\n\n", text).strip()
    if not text:
        raise ValueError("RTF 未抽取到正文")
    return _doc(_title_of(filename, "RTF 文档"), text)


# ============ MHTML ============

def parse_mhtml(raw: bytes, filename: str = "") -> dict:
    """解析 MHTML（MIME HTML）：取 text/html 部分按 HTML 正文处理。"""
    try:
        msg = BytesParser(policy=policy.default).parsebytes(raw)
    except Exception as exc:  # noqa: BLE001 - email 解析异常多样，统一转 ValueError
        raise ValueError("无效的 MHTML 文件") from exc
    parts = []
    for part in msg.walk():
        if part.get_content_type() != "text/html":
            continue
        payload = part.get_payload(decode=True)
        if payload:
            parts.append(_html_to_text(_decode_text(payload)))
    text = "\n\n".join(p for p in parts if p)
    if not text:
        raise ValueError("MHTML 未抽取到 HTML 正文")
    return _doc(_title_of(filename, "MHTML 网页存档"), text)


# ============ OOXML 宏格式（docm / pptm） ============

def parse_ooxml_macro(raw: bytes, filename: str = "", kind: str = "docm") -> dict:
    """解析带宏的 OOXML（docm/pptm）：直接读 XML 文本节点，忽略宏。

    xlsm 由 openpyxl 原生支持，复用 ExcelParser 即可，无需走这里。
    """
    try:
        with zipfile.ZipFile(io.BytesIO(raw)) as archive:
            if kind == "docm":
                targets = ["word/document.xml"]
            else:
                targets = sorted(
                    n for n in archive.namelist()
                    if re.match(r"ppt/slides/slide\d+\.xml$", n)
                )
            chunks: list[str] = []
            for name in targets:
                try:
                    root = ElementTree.fromstring(archive.read(name))
                except (KeyError, ElementTree.ParseError):
                    continue
                for elem in root.iter():
                    if elem.tag.rsplit("}", 1)[-1] == "t":
                        value = "".join(elem.itertext()).strip()
                        if value:
                            chunks.append(value)
    except zipfile.BadZipFile as exc:
        raise ValueError(f"无效的 {kind.upper()} 文件") from exc
    if not chunks:
        raise ValueError(f"{kind.upper()} 未抽取到正文")
    return _doc(_title_of(filename, f"{kind.upper()} 文档"), "\n".join(chunks))
