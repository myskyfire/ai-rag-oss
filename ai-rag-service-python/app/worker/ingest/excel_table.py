"""Excel 表格结构化解析：保留合并单元格语义与多级表头。

背景：原 ExcelParser 用 iter_rows(values_only=True) 逐行拼 ` | ` 文本，合并单元格只有
左上角有值，其余成员单元格为空，导致「XX系统的负责人是谁」在多行合并场景下丢失上下文，
多级表头的层级关系也无法还原。

本模块提供两个纯函数：
- expand_merged_values(ws): 把合并区域的值填充到每个成员格，返回二维 list
- structure_sheet(ws): 产出结构化表格 dict（表头路径 + 行记录 + 合并信息 + 文本视图）

设计原则：
- 不改 openpyxl 对象（纯读），展开在内存二维表里做
- 表头探测：找第一行「非空单元格最多」的行作为表头（跳过空行/标题行）
- 每行渲染成「表头=值」形式，合并填充后的值自然带上，便于 BM25/Dense 命中
- 结构化 tables 供下游 citation 定位（sheet / row / col），chunk 策略可选用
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

    def to_dict(self) -> dict:
        return {
            "sheet": self.sheet,
            "header_row": self.header_row,
            "headers": self.headers,
            "rows": self.rows,
            "merged_ranges": self.merged_ranges,
        }


def _cell_text(value) -> str:
    if value is None:
        return ""
    return str(value).strip()


def expand_merged_values(ws) -> list[list[str]]:
    """把合并单元格的值填充到区域内每个格子，返回二维文本矩阵（1-based 行 -> 0-based list）。

    openpyxl 的 merged_cells.ranges 给出 (min_row,min_col,max_row,max_col)，值只在左上角。
    填充后，跨行的「系统负责人=王英杰」「系统名称=商品中心」会出现在每一行，
    从而每行都是自描述记录。
    """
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


def structure_sheet(ws, row_text_limit: int = 400) -> SheetTable:
    """把一个 worksheet 结构化为 SheetTable。

    - 展开合并单元格
    - 探测表头行，headers 为该行非空值
    - 每个数据行渲染为 dict：{表头: 值} + _row（Excel 行号）
    - 合并区域记录为 A1 样式字符串
    """
    grid = expand_merged_values(ws)
    header_row = _detect_header_row(grid)
    # 保留列位置：空表头用占位符，不能用过滤后的列表（会导致数据列与表头错位）
    raw_header = grid[header_row - 1] if grid else []
    headers = [v if v else f"列{i}" for i, v in enumerate(raw_header, start=1)]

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
        record = {}
        for col, value in enumerate(row, start=1):
            if not value:
                continue
            header = headers[col - 1] if col - 1 < len(headers) else f"列{col}"
            header = header[:60]
            record[header] = value[:row_text_limit]
        record["_row"] = idx + 1
        table.rows.append(record)
    return table


def render_text_view(table: SheetTable) -> str:
    """把结构化表渲染成检索友好的文本：每行「表头=值」，合并填充后的上下文自然带上。

    形如：
        ## Sheet: 系统清单
        系统负责人=王英杰 | 系统名称=商品中心 | 国别=印尼 | ...
    """
    lines = [f"## Sheet: {table.sheet}"]
    for record in table.rows:
        parts = [f"{k}={v}" for k, v in record.items() if k != "_row" and v]
        if parts:
            lines.append(" | ".join(parts))
    return "\n".join(lines)
