"""Excel 表格结构化解析：合并单元格、多级表头、单元格分层信息。

背景：原 ExcelParser 用 iter_rows(values_only=True) 逐行拼 ` | ` 文本，合并单元格只有
左上角有值，导致「XX系统的负责人是谁」在多行合并场景下丢失上下文，多级表头的层级
关系也无法还原。阶段 2 第一批已补合并填充与自描述行；本版补齐剩余深水区：

- 单元格三层信息：raw（原始值/公式）、display（显示值/缓存值）、type+unit
- 公式表达式与缓存值：data_only 工作簿给显示值，非 data_only 工作簿给公式
- 行类型标注：data / header / subtotal / total / note
- 复杂度路由：header_depth × merge_density，输出 structured / flat 模式
- 多层列头向上拼接：header_row 之上的非空表头按列拼成 `2025年_销售额_一季度`
- 单元格级 citation 落点：每行文本带 `[ref:Sheet!A1]`，下游可提取为 citation.cellRef

设计原则：不改 openpyxl 对象（纯读），展开在内存二维表里做；保持既有
`记录[表头] = 显示值` 的兼容形状，新增信息放 `_cells` / `_row_type` 等下划线字段。
"""
from __future__ import annotations

from dataclasses import dataclass, field


@dataclass
class SheetTable:
    sheet: str
    header_row: int
    headers: list[str]
    rows: list[dict] = field(default_factory=list)
    merged_ranges: list[str] = field(default_factory=list)
    complexity: dict = field(default_factory=dict)

    def to_dict(self) -> dict:
        return {
            "sheet": self.sheet,
            "header_row": self.header_row,
            "headers": self.headers,
            "rows": self.rows,
            "merged_ranges": self.merged_ranges,
            "complexity": self.complexity,
        }


def _cell_text(value) -> str:
    if value is None:
        return ""
    return str(value).strip()


def expand_merged_values(ws) -> list[list[str]]:
    """把合并单元格的值填充到区域内每个格子，返回二维文本矩阵（1-based 行 -> 0-based list）。"""
    max_row = ws.max_row or 1
    max_col = ws.max_column or 1
    grid = [[_cell_text(ws.cell(row=r, column=c).value) for c in range(1, max_col + 1)]
            for r in range(1, max_row + 1)]

    for merged in ws.merged_cells.ranges:
        r1, c1, r2, c2 = merged.min_row, merged.min_col, merged.max_row, merged.max_col
        r1 = max(r1, 1); c1 = max(c1, 1)
        r2 = min(r2, max_row); c2 = min(c2, max_col)
        if r1 > r2 or c1 > c2:
            continue
        anchor = grid[r1 - 1][c1 - 1]
        if not anchor:
            continue
        for r in range(r1, r2 + 1):
            for c in range(c1, c2 + 1):
                grid[r - 1][c - 1] = anchor
    return grid


def _detect_header_row(grid: list[list[str]], max_scan: int = 8) -> int:
    """表头行 = 前 max_scan 行里非空单元格最多的行（1-based），空行跳过。"""
    best_row, best_count = 1, -1
    for i, row in enumerate(grid[:max_scan], start=1):
        cnt = sum(1 for v in row if v)
        if cnt > best_count:
            best_row, best_count = i, cnt
    return best_row


def _merge_spans(ws) -> list[tuple[int, int]]:
    """合并区域的 (起行, 止行)，用于识别多级表头块。"""
    return [(m.min_row, m.max_row) for m in ws.merged_cells.ranges]


def _extend_header_rows(grid: list[list[str]], header_row: int,
                        spans: list[tuple[int, int]], max_levels: int = 3) -> list[int]:
    """把被合并区域覆盖的连续短标签行并入表头块。

    普通表格（无表头区合并）保持原探测结果；多级表头若上方存在合并单元格，
    则最深一层才是真正的数据表头。
    """
    rows = [header_row]
    expected = sum(1 for v in grid[header_row - 1] if v) if grid else 0
    while len(rows) < max_levels and rows[-1] < len(grid):
        nxt = rows[-1] + 1
        row = grid[nxt - 1]
        if expected == 0 or sum(1 for v in row if v) != expected:
            break
        if any(len(v) > 20 for v in row if v):
            break
        if not any(start <= rows[-1] and end >= rows[0] for start, end in spans):
            break
        rows.append(nxt)
    return rows


def _build_headers(grid: list[list[str]], header_rows: list[int]) -> list[str]:
    """把 header_rows 按列自上而下拼接，返回 headers。"""
    ancestors = header_rows[:-1]
    child_row = grid[header_rows[-1] - 1] if grid else []
    headers: list[str] = []
    for col in range(1, len(child_row) + 1):
        parts: list[str] = []
        for r in ancestors:
            value = grid[r - 1][col - 1] if col - 1 < len(grid[r - 1]) else ""
            if value and value not in parts:
                parts.append(value)
        child = child_row[col - 1] if child_row[col - 1] else f"列{col}"
        if child not in parts:
            parts.append(child)
        headers.append("_".join(parts))
    return headers


def _cell_type(value, formula: str | None) -> str:
    if formula:
        return "formula"
    if isinstance(value, bool):
        return "boolean"
    if isinstance(value, (int, float)):
        return "number"
    return "string"


def _unit_from_header(header: str) -> str:
    for left, right in (("（", "）"), ("(", ")"), ("[", "]")):
        if left in header and right in header:
            inner = header.rsplit(left, 1)[1].split(right, 1)[0].strip()
            if inner and len(inner) <= 8:
                return inner
    if header.endswith("%"):
        return "%"
    return ""


def _col_letter(col: int) -> str:
    from openpyxl.utils import get_column_letter
    return get_column_letter(col)


def _row_type(row_values: list[str], headers: list[str]) -> str:
    text = "".join(row_values)
    if any(k in text for k in ("合计", "总计", "汇总")):
        return "total"
    if "小计" in text:
        return "subtotal"
    if any(k in text for k in ("备注", "说明", "注：", "注:")):
        return "note"
    if row_values and set(v for v in row_values if v) == set(v for v in headers if v) and len(row_values) > 1:
        return "header"
    return "data"


def structure_sheet(ws, formula_ws=None, row_text_limit: int = 400) -> SheetTable:
    """把一个 worksheet 结构化为 SheetTable。

    :param ws: data_only=True 的工作表（显示值/缓存值）
    :param formula_ws: 非 data_only 的工作表（公式原始值），可选
    """
    grid = expand_merged_values(ws)
    detected = _detect_header_row(grid)
    header_rows = _extend_header_rows(grid, detected, _merge_spans(ws))
    header_row = header_rows[-1]
    headers = _build_headers(grid, header_rows)
    header_depth = len(header_rows)
    merge_count = len(ws.merged_cells.ranges)
    data_row_count = max(0, len(grid) - header_row)

    table = SheetTable(
        sheet=ws.title,
        header_row=header_row,
        headers=headers,
        merged_ranges=[str(r) for r in ws.merged_cells.ranges],
    )

    for idx in range(header_row, len(grid)):
        row = grid[idx]
        if not any(row):
            continue
        excel_row = idx + 1
        record: dict = {}
        cells: dict = {}
        for col, value in enumerate(row, start=1):
            if not value:
                continue
            header = headers[col - 1] if col - 1 < len(headers) else f"列{col}"
            header = header[:60]
            display = value[:row_text_limit]
            record[header] = display

            formula = ""
            if formula_ws is not None:
                formula = _cell_text(formula_ws.cell(row=excel_row, column=col).value)
                if formula and not formula.startswith("="):
                    formula = ""
            raw = formula or display
            ref = f"{ws.title}!{_col_letter(col)}{excel_row}"
            cells[header] = {
                "raw": raw[:row_text_limit],
                "display": display,
                "type": _cell_type(value, formula),
                "unit": _unit_from_header(header),
                "ref": ref,
            }
        record["_row_type"] = _row_type(row, headers)
        record["_cells"] = cells
        record["_row"] = excel_row
        table.rows.append(record)

    table.complexity = {
        "header_depth": header_depth,
        "merge_count": merge_count,
        "merge_density": round(merge_count / max(1, data_row_count), 3),
        "score": round(header_depth * (1 + merge_count / max(1, data_row_count)), 3),
        "mode": "structured" if header_depth * (1 + merge_count / max(1, data_row_count)) >= 3 else "flat",
    }
    return table


def render_text_view(table: SheetTable) -> str:
    """把结构化表渲染成检索友好的文本：每行「表头=值」，并带单元格级 ref 落点。"""
    lines = [f"## Sheet: {table.sheet}"]
    for record in table.rows:
        parts = [f"{k}={v}" for k, v in record.items()
                 if k not in ("_row", "_cells", "_row_type") and v]
        if not parts:
            continue
        cells = record.get("_cells") or {}
        first_ref = next((c.get("ref") for c in cells.values() if c.get("ref")), "")
        prefix = f"[ref:{first_ref}] " if first_ref else ""
        row_type = record.get("_row_type", "data")
        type_prefix = f"[{row_type}] " if row_type in ("subtotal", "total", "note") else ""
        lines.append(prefix + type_prefix + " | ".join(parts))
    return "\n".join(lines)
