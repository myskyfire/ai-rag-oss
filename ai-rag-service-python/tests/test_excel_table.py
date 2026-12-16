"""Excel 合并单元格 / 多级表头结构化解析测试。"""
import pytest
from openpyxl import Workbook

from app.worker.ingest.excel_table import (
    expand_merged_values,
    structure_sheet,
    render_text_view,
)


def _sample_wb():
    """构造一个含合并单元格的交接表：王英杰负责商品中心（跨 3 行），国别分国内/印尼。"""
    wb = Workbook()
    ws = wb.active
    ws.title = "系统清单"
    ws.append([None] * 4)
    ws.append(["", "系统负责人", "系统名称", "国别"])
    ws.append(["", "王英杰", "商品中心", "国内"])
    ws.append(["", None, None, "印尼"])
    ws.append(["", None, None, "泰国"])
    ws.merge_cells("B3:B5")  # 负责人跨 3 行
    ws.merge_cells("C3:C5")  # 系统名称跨 3 行
    return wb


def test_expand_merged_values_fills_down():
    ws = _sample_wb().active
    grid = expand_merged_values(ws)
    assert grid[2][1] == "王英杰" and grid[3][1] == "王英杰" and grid[4][1] == "王英杰"
    assert grid[2][2] == "商品中心" and grid[4][2] == "商品中心"
    assert grid[3][3] == "印尼" and grid[4][3] == "泰国"


def test_structure_sheet_headers_and_rows():
    ws = _sample_wb().active
    table = structure_sheet(ws)
    assert table.sheet == "系统清单"
    assert table.header_row == 2
    assert "系统负责人" in table.headers
    assert len(table.rows) == 3
    # 第 4 行（印尼）应带上合并填充后的负责人与系统名
    row4 = next(r for r in table.rows if r.get("国别") == "印尼")
    assert row4["系统负责人"] == "王英杰"
    assert row4["系统名称"] == "商品中心"
    assert len(table.merged_ranges) == 2


def test_render_text_view_is_self_describing():
    ws = _sample_wb().active
    table = structure_sheet(ws)
    text = render_text_view(table)
    assert "## Sheet: 系统清单" in text
    assert "系统负责人=王英杰" in text
    assert "系统名称=商品中心 | 国别=印尼" in text
    # 每行都应自描述，不依赖上一行的合并上下文
    assert text.count("系统负责人=王英杰") == 3


def test_no_merge_still_works():
    wb = Workbook()
    ws = wb.active
    ws.append(["任务", "负责人"])
    ws.append(["发布A", "张三"])
    ws.append(["发布B", "李四"])
    table = structure_sheet(ws)
    assert len(table.rows) == 2
    assert table.rows[0]["任务"] == "发布A"
    assert render_text_view(table).count("负责人=") == 2
