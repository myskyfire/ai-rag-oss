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


def test_multi_level_header_stitching_and_complexity():
    wb = Workbook()
    ws = wb.active
    ws.append(["2025年", "2025年", "2026年"])
    ws.append(["销售额", "一季度", "销售额"])
    ws.append(["系统", "负责人", "国别"])
    ws.append(["商品中心", "王英杰", "印尼"])
    ws.merge_cells("A1:B1")
    table = structure_sheet(ws)
    assert table.header_row == 3
    assert table.headers[0] == "2025年_销售额_系统"
    assert table.headers[1] == "2025年_一季度_负责人"
    assert table.headers[2] == "2026年_销售额_国别"
    assert table.complexity["mode"] == "structured"
    assert table.complexity["score"] >= 3


def test_formula_raw_display_and_unit():
    data_wb = Workbook()
    data_ws = data_wb.active
    data_ws.title = "预算"
    data_ws.append(["科目", "金额（万元）"])
    data_ws.append(["研发", 12])

    formula_wb = Workbook()
    formula_ws = formula_wb.active
    formula_ws.title = "预算"
    formula_ws.append(["科目", "金额（万元）"])
    formula_ws.append(["研发", "=SUM(6,6)"])

    table = structure_sheet(data_ws, formula_ws=formula_ws)
    cell = table.rows[0]["_cells"]["金额（万元）"]
    assert cell["raw"] == "=SUM(6,6)"
    assert cell["display"] == "12"
    assert cell["type"] == "formula"
    assert cell["unit"] == "万元"
    assert cell["ref"] == "预算!B2"


def test_row_type_and_cell_ref_in_text_view():
    wb = Workbook()
    ws = wb.active
    ws.title = "清单"
    ws.append(["任务", "负责人"])
    ws.append(["发布A", "张三"])
    ws.append(["小计", "1"])
    ws.append(["备注", "下周复评"])
    table = structure_sheet(ws)
    assert [r["_row_type"] for r in table.rows] == ["data", "subtotal", "note"]
    text = render_text_view(table)
    assert "[ref:清单!A2]" in text
    assert "[subtotal]" in text
    assert "[note]" in text
    assert render_text_view(table).count("负责人=") == 3
