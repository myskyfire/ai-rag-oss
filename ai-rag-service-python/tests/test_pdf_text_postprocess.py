"""PDF 文本层后处理单测（借鉴 WeKnora 常见规则的自研轻量实现）。"""

import pytest

from app.worker.ingest import pdf_text_postprocess as pp


def test_sanitize_artifacts_and_hyphenation():
    raw = "hy-\nphenation \ufffe\ntext\u00advalue\u200b"
    assert pp.postprocess_page_text(raw) == "hyphenation\ntextvalue"


def test_merge_orphan_punctuation():
    raw = "See Figure 1\n:\nNext paragraph."
    assert pp.postprocess_page_text(raw) == "See Figure 1:\nNext paragraph."


def test_strip_chart_debris_with_figure_context():
    raw = "\n".join([
        "模型训练曲线如下。",
        "Figure 1: Training error",
        "0 1 2 3 4 5",
        "10-layer",
        "iter. (1e4)",
        "正文继续说明结果。",
    ])
    result = pp.postprocess_page_text(raw)
    assert "0 1 2 3 4 5" not in result
    assert "10-layer" not in result
    assert "iter. (1e4)" not in result
    assert "Figure 1: Training error" in result
    assert "正文继续说明结果。" in result


def test_chart_debris_kept_without_figure_context():
    raw = "\n".join([
        "季度销售额统计",
        "0 1 2 3 4 5",
        "1 2 3 4 5 6",
        "7 8 9 10 11",
        "合计 1000",
    ])
    result = pp.postprocess_page_text(raw)
    # 无图表上下文时保守保留，避免误删正文/表格数值
    assert "0 1 2 3 4 5" in result
    assert "1 2 3 4 5 6" in result


def test_numeric_table_not_treated_as_chart_debris():
    raw = "\n".join([
        "Figure 2: 指标对比",
        "准确率",
        "0.91",
        "召回率",
        "0.88",
        "F1",
        "0.89",
    ])
    result = pp.postprocess_page_text(raw)
    assert "0.91" in result and "0.88" in result and "0.89" in result


def test_strip_lines_above_figure_caption():
    raw = "\n".join([
        "正文第一段，内容完整且有足够长度，不会被判定为图内标签。",
        "train",
        "0.8",
        "Figure 3: Results",
        "图注之后的正文。",
    ])
    result = pp.postprocess_page_text(raw)
    assert "train" not in result
    assert "0.8" not in result
    assert "Figure 3: Results" in result
    assert "正文第一段" in result


def test_chinese_figure_caption():
    raw = "\n".join(["准确率", "0.9", "图 1：实验结果", "后续说明。"])
    result = pp.postprocess_page_text(raw)
    assert "图 1：实验结果" in result
    assert "后续说明。" in result


def test_disabled_returns_original(monkeypatch):
    monkeypatch.setattr(pp, "ENABLE_PDF_TEXT_POSTPROCESS", False)
    raw = "hy-\nphenation \ufffe"
    assert pp.postprocess_page_text(raw) == raw


def test_empty_input():
    assert pp.postprocess_page_text("") == ""
    assert pp.postprocess_page_text(None) == ""


def test_exception_falls_back_to_original(monkeypatch):
    def _boom(_text):
        raise RuntimeError("boom")

    monkeypatch.setattr(pp, "_sanitize_artifacts", _boom)
    raw = "保留原文 \ufffe"
    assert pp.postprocess_page_text(raw) == raw
