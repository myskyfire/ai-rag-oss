#!/usr/bin/env python
"""PDF 解析质量 A/B 对照工具。

目的：用同一批合成文档，在「全关 / 开表格抽取 / 开 MinerU（若配置）」三种
配置下分别解析，输出可量化的对照报告，回答一个具体问题——

    哪个解析开关真正带来了可观测的质量提升？

设计原则：
1. 不依赖任何真实业务文档。样例全部由 PyMuPDF + Pillow 现场生成，
   绝不读取 test/ 下的前公司专利/内部材料。
2. 不依赖外部服务也能跑。MinerU 档仅在配置了 MINERU_API_URL 时才加入，
   未配置时如实标注 SKIP，不伪造数据。
3. 直接构造 AppSettings 注入 ParserRegistry，不改环境变量、不启服务，
   同一进程内完成对照，可重复。

用法（在 ai-rag-service-python 目录下）：
    .venv/Scripts/python.exe scripts/parse_ab.py generate   # 生成样例
    .venv/Scripts/python.exe scripts/parse_ab.py run         # 跑 A/B 对照
    .venv/Scripts/python.exe scripts/parse_ab.py all         # 一步完成
"""

from __future__ import annotations

import argparse
import io
import json
import os
import sys
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

SAMPLE_DIR = ROOT / "scripts" / "parse_ab_samples"
REPORT_DIR = ROOT / "scripts" / "parse_ab_reports"


# --------------------------------------------------------------------------
# 1. 合成样例生成（零涉密、零新增依赖）
# --------------------------------------------------------------------------

def make_plain_pdf(path: Path, pages: int = 2) -> None:
    """普通单栏文本 PDF：解析基线对照。"""
    import fitz

    doc = fitz.open()
    for p in range(pages):
        page = doc.new_page()
        page.insert_text((72, 70), f"Plain Document - Page {p + 1}", fontsize=16)
        for i in range(14):
            page.insert_text(
                (72, 110 + i * 24),
                f"Paragraph {i + 1}: this is ordinary single-column text on page {p + 1}. "
                f"It is used as a baseline for parser comparison.",
                fontsize=10,
            )
    doc.save(path)
    doc.close()


def make_table_pdf(path: Path) -> None:
    """带网格线的表格 PDF：用于验证 enable_pdf_table 开关。"""
    import fitz

    doc = fitz.open()
    page = doc.new_page()
    page.insert_text((72, 50), "Quarterly Report - Table Test", fontsize=16)

    rows = [
        ["Region", "Q1", "Q2", "Total"],
        ["East", "120", "135", "255"],
        ["West", "98", "110", "208"],
        ["North", "76", "89", "165"],
        ["South", "64", "72", "136"],
    ]
    x0, y0, col_w, row_h = 72, 90, 120, 32
    width, height = col_w * len(rows[0]), row_h * len(rows)

    for r in range(len(rows) + 1):
        page.draw_line((x0, y0 + r * row_h), (x0 + width, y0 + r * row_h), width=0.7)
    for c in range(len(rows[0]) + 1):
        page.draw_line((x0 + c * col_w, y0), (x0 + c * col_w, y0 + height), width=0.7)
    for r, row in enumerate(rows):
        for c, cell in enumerate(row):
            page.insert_text((x0 + c * col_w + 8, y0 + r * row_h + 21), cell, fontsize=11)

    page.insert_text((72, y0 + height + 40), "The table above has clear grid lines.", fontsize=10)
    doc.save(path)
    doc.close()


def make_twocolumn_pdf(path: Path) -> None:
    """双栏 PDF：用于观察阅读顺序是否交错。"""
    import fitz

    doc = fitz.open()
    page = doc.new_page()
    page.insert_text((72, 50), "Two-Column Layout Test", fontsize=16)
    page.draw_line((306, 70), (306, 760), width=0.5)
    for i in range(22):
        page.insert_text((72, 95 + i * 30), f"Left column line {i + 1}: alpha beta gamma.", fontsize=9)
        page.insert_text((320, 95 + i * 30), f"Right column line {i + 1}: delta epsilon zeta.", fontsize=9)
    doc.save(path)
    doc.close()


def make_scanned_pdf(path: Path) -> None:
    """纯图片页 PDF（无文本层）：模拟扫描件，验证扫描页正文缺失问题。"""
    import fitz
    from PIL import Image, ImageDraw

    img = Image.new("RGB", (1240, 1754), "white")
    draw = ImageDraw.Draw(img)
    draw.text((80, 80), "SCANNED CONTRACT (image only, no text layer)", fill="black")
    for i in range(26):
        draw.text(
            (80, 140 + i * 55),
            f"Clause {i + 1}: This clause exists only as pixels in the page image.",
            fill="black",
        )
    buf = io.BytesIO()
    img.save(buf, format="PNG")

    doc = fitz.open()
    page = doc.new_page(width=612, height=792)
    page.insert_image(page.rect, stream=buf.getvalue())
    doc.save(path)
    doc.close()


def generate_samples(out_dir: Path) -> list[Path]:
    out_dir.mkdir(parents=True, exist_ok=True)
    makers = {
        "plain.pdf": make_plain_pdf,
        "table.pdf": make_table_pdf,
        "twocolumn.pdf": make_twocolumn_pdf,
        "scanned.pdf": make_scanned_pdf,
    }
    made: list[Path] = []
    for name, maker in makers.items():
        target = out_dir / name
        maker(target)
        made.append(target)
        print(f"[样例] {name} ({target.stat().st_size} bytes)")
    return made


# --------------------------------------------------------------------------
# 2. A/B 配置与指标
# --------------------------------------------------------------------------

def build_profiles() -> dict[str, Any]:
    """构造待对照的配置档。MinerU 档仅在配置了 URL 时加入。"""
    from app.core.config import AppSettings, PipelineSettings

    def settings(**pipeline_kw: Any) -> AppSettings:
        return AppSettings(
            service_code="parse-ab",
            env="test",
            pipeline=PipelineSettings(**pipeline_kw),
        )

    profiles: dict[str, Any] = {
        "baseline": settings(),
        "table_on": settings(enable_pdf_table=True),
    }
    mineru_url = os.getenv("MINERU_API_URL", "").strip()
    if mineru_url:
        profiles["mineru_on"] = settings(
            enable_mineru=True,
            mineru_api_url=mineru_url,
            mineru_api_key=os.getenv("MINERU_API_KEY") or None,
            mineru_timeout=float(os.getenv("MINERU_TIMEOUT", "120")),
        )
    else:
        profiles["mineru_on__SKIPPED"] = None

    # 扫描页 OCR 档：从环境变量读取多模态配置（明文 key，由 admin 侧解析后提供）。
    vision_model = os.getenv("VISION_MODEL", "").strip()
    vision_url = os.getenv("VISION_API_URL", "").strip()
    if vision_model and vision_url:
        profiles["ocr_on"] = {
            "enabled": True,
            "model": vision_model,
            "apiUrl": vision_url,
            "apiKey": os.getenv("VISION_API_KEY") or None,
            "multimodal_timeout": float(os.getenv("VISION_TIMEOUT", "120")),
        }
    else:
        profiles["ocr_on__SKIPPED"] = None
    return profiles


def metrics_of(result: dict, elapsed_ms: float, error: str | None) -> dict:
    return {
        "raw_text_chars": len(result.get("raw_text") or ""),
        "sections": len(result.get("sections") or []),
        "tables": len(result.get("tables") or []),
        "image_placeholders": len(result.get("images") or []),
        "embedded_images": len(result.get("embedded_images") or []),
        "page_ranges": len(result.get("page_ranges") or []),
        "elapsed_ms": round(elapsed_ms, 1),
        "error": error,
    }


async def run_ab(sample_dir: Path, out_dir: Path) -> dict:
    from app.worker.ingest.parser_registry import ParserRegistry

    out_dir.mkdir(parents=True, exist_ok=True)
    profiles = build_profiles()
    samples = sorted(sample_dir.glob("*.pdf"))
    if not samples:
        raise SystemExit(f"未找到样例 PDF：{sample_dir}，请先运行 generate")

    report: dict[str, Any] = {
        "generated_at": datetime.now(timezone.utc).isoformat(),
        "note": "raw_text_chars 越高=提取正文越多；tables>0=表格被结构化；"
                "image_placeholders>0 且 raw_text_chars=0=扫描页正文缺失",
        "profiles": [k for k in profiles],
        "samples": {},
    }

    for profile_name, settings in profiles.items():
        if settings is None:
            continue
        # ocr_on 档的任务级配置是 dict，其余档是 AppSettings
        app_settings = settings if not isinstance(settings, dict) else None
        overrides = settings if isinstance(settings, dict) else None
        registry = ParserRegistry(config=app_settings)
        parser = registry.get_parser("pdf")
        if overrides and hasattr(parser, "apply_multimodal_overrides"):
            parser.apply_multimodal_overrides(overrides)
        print(f"\n[档位] {profile_name} -> {parser.__class__.__name__}")
        for pdf in samples:
            # 模拟生产：每份文档是一个独立任务，任务级配置用后即清，需重新注入
            if overrides and hasattr(parser, "apply_multimodal_overrides"):
                parser.apply_multimodal_overrides(overrides)
            started = time.perf_counter()
            try:
                result = await parser.parse_bytes(pdf.read_bytes(), filename=pdf.name)
                error = None
            except Exception as exc:  # noqa: BLE001 - 对照工具需如实记录失败
                result = {}
                error = f"{type(exc).__name__}: {exc}"
            elapsed = (time.perf_counter() - started) * 1000
            m = metrics_of(result, elapsed, error)
            report["samples"].setdefault(pdf.name, {})[profile_name] = m
            print(
                f"  {pdf.name:16s} 文本={m['raw_text_chars']:5d} 表格={m['tables']} "
                f"图片占位={m['image_placeholders']} 耗时={m['elapsed_ms']}ms"
                + (f" 错误={error}" if error else "")
            )

    stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
    json_path = out_dir / f"parse-ab-{stamp}.json"
    md_path = out_dir / f"parse-ab-{stamp}.md"
    json_path.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    md_path.write_text(render_markdown(report), encoding="utf-8")
    print(f"\n[报告] {json_path}")
    print(f"[报告] {md_path}")
    return report


def render_markdown(report: dict) -> str:
    profiles = report["profiles"]
    lines = [
        "# PDF 解析质量 A/B 对照报告",
        "",
        f"生成时间：{report['generated_at']}",
        "",
        report["note"],
        "",
        "> 说明：本报告由合成文档生成，不含任何真实业务或前公司材料。"
        " MinerU 档未配置服务时标注 SKIP，不代表其效果。",
        "",
    ]
    for sample, per_profile in report["samples"].items():
        lines += [f"## {sample}", "", "| 指标 | " + " | ".join(profiles) + " |",
                  "| --- | " + " | ".join("---" for _ in profiles) + " |"]
        keys = ["raw_text_chars", "sections", "tables", "image_placeholders",
                "embedded_images", "page_ranges", "elapsed_ms", "error"]
        labels = ["正文字符数", "章节数", "表格数", "图片占位", "内嵌图片",
                  "页码区间", "耗时(ms)", "错误"]
        for key, label in zip(keys, labels):
            vals = []
            for p in profiles:
                if p.endswith("__SKIPPED") or p not in per_profile:
                    vals.append("SKIP")
                else:
                    v = per_profile[p].get(key)
                    vals.append(str(v) if v is not None else "-")
            lines.append(f"| {label} | " + " | ".join(vals) + " |")
        lines.append("")
    return "\n".join(lines)


def main() -> None:
    parser = argparse.ArgumentParser(description="PDF 解析质量 A/B 对照工具")
    parser.add_argument("command", choices=["generate", "run", "all"], help="生成样例 / 跑对照 / 一步完成")
    args = parser.parse_args()

    if args.command in ("generate", "all"):
        generate_samples(SAMPLE_DIR)
    if args.command in ("run", "all"):
        import asyncio
        asyncio.run(run_ab(SAMPLE_DIR, REPORT_DIR))


if __name__ == "__main__":
    main()
