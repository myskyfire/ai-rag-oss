# 解析质量 A/B 对照工具

用合成文档量化「开哪个解析开关真正有效」，避免凭感觉加依赖。

## 为什么需要它

我们的解析器不少（PDF 表格结构化、MinerU、OCR、多模态），但默认全关。
在决定引入新引擎之前，先用同一批文档跑对照，用数据回答：

1. 开 `enable_pdf_table` 到底多抽出多少正文？对其他文档有无副作用？
2. 扫描件现在被解析成什么？（会不会把错误提示当正文入库）
3. 配了 MinerU 服务后，提升是否值得它的部署成本？

## 快速开始

在 `ai-rag-service-python` 目录下：

```bash
# 一步：生成样例 + 跑对照
.venv/Scripts/python.exe scripts/parse_ab.py all

# 或分步
.venv/Scripts/python.exe scripts/parse_ab.py generate   # 只生成样例
.venv/Scripts/python.exe scripts/parse_ab.py run         # 只跑对照
```

产物：
- 样例：`scripts/parse_ab_samples/`（4 个 PDF，约 6MB，已 gitignore）
- 报告：`scripts/parse_ab_reports/parse-ab-<时间戳>.json` + `.md`（已 gitignore）

## 合成样例覆盖的场景

| 样例 | 场景 | 验证什么 |
|---|---|---|
| `plain.pdf` | 普通单栏文本（2 页） | 基线对照，确认开关无副作用 |
| `table.pdf` | 带网格线的 5 行表格 | `enable_pdf_table` 的效果 |
| `twocolumn.pdf` | 双栏排版 | 阅读顺序是否交错（观察指标，暂无自动判定） |
| `scanned.pdf` | 纯图片页，无文本层 | 扫描件正文缺失问题；EMPTY_CONTENT 是否生效 |

**所有样例由 PyMuPDF + Pillow 现场生成，不含任何真实业务/前公司文档。**
`test/` 目录下的专利和内部材料绝不作为评测输入。

## 对照档位

| 档位 | 配置 | 说明 |
|---|---|---|
| `baseline` | 全默认 | 当前开箱状态 |
| `table_on` | `enable_pdf_table=True` | pdfplumber 表格结构化，无外部依赖 |
| `mineru_on` | `enable_mineru=True` | **仅当设置了 `MINERU_API_URL` 才加入**，否则报告标注 SKIP |
| `ocr_on` | 扫描页多模态 OCR | **仅当设置了 `VISION_MODEL` + `VISION_API_URL` 才加入**，否则 SKIP |

启用 MinerU 档：

```bash
export MINERU_API_URL=http://your-mineru:8080
export MINERU_API_KEY=...        # 可选
export MINERU_TIMEOUT=120        # 可选
.venv/Scripts/python.exe scripts/parse_ab.py run
```

启用扫描页 OCR 档（实测 qwen3-omni-flash 约 5.5s/页）：

```bash
export VISION_MODEL=qwen3-omni-flash
export VISION_API_URL=https://maas.qianwenaiapi.com/compatible-mode/v1
export VISION_API_KEY=<解析后的明文 key>   # 本地验证用；生产由 admin 模型管理页配置
export VISION_TIMEOUT=120
.venv/Scripts/python.exe scripts/parse_ab.py run
```

> 生产路径不需要这些环境变量：admin 在模型管理页配置并启用多模态模型后，
> Java 端解析密钥经任务 payload 的 `multimodalConfig` 注入，PDF 扫描页自动走 OCR。
> 实测数据（`qwen3-omni-flash`）：`scanned.pdf` 正文 0 → 1725 字符，其他三份文档持平。

## 怎么读报告

- `raw_text_chars`：抽出的正文字符数，越高说明召回正文越多
- `tables`：结构化表格数，`table_on` 档应 >0
- `image_placeholders`：图片页数；若 **正文=0 且占位>0**，说明是扫描件，正文确实没抽出来（预期，走 OCR 链路解决）
- `elapsed_ms`：单文档耗时，衡量质量提升的代价
- `error`：异常信息，正常应为空

判读要点：
- 某开关只在目标样例上有提升、其他样例持平 → 精准有效，可开
- 所有样例正文都涨但伴随耗时暴涨 → 警惕过度解析
- 扫描件正文=0 → 不是 bug，是缺口；正文里出现 `[PDF binary content...]` 才是 bug（已修）

## 与端到端评测的关系

本工具只测**解析层产物**，不测检索指标。若要确认解析提升传导到问答质量，
用 `docs/evaluation-guide.md` 的 answer 模式跑端到端 A/B（同一批知识库，
分别用不同解析配置导入，对比忠实度/相关度）。

## 已发现并修复的缺陷

扫描件 PDF 在 `pdfplumber` 空文本 + `PyPDF2` 未安装时，旧实现会把
`[PDF binary content, N bytes — install pdfplumber...]` 当正文返回（71 字符），
**绕过预览链路的 EMPTY_CONTENT 检查**，把错误提示当知识入库。

已修：空文本且已有图片占位时直接保留占位符返回空正文；无 PDF 库时返回
空正文 + `parse_error=NO_PDF_LIBRARY` 标记。回归测试见
`tests/test_parser_registry.py` 两个 `test_pdf_*` 用例。

## 扫描页 OCR 链路（P1）

扫描件 PDF 现在可走多模态模型逐页 OCR 回填正文：

1. admin 在模型管理页配置并启用一个 `multimodal` 类型模型（实测用 `qwen3-omni-flash`）；
2. 知识库配置里指定该模型，`Java` 侧 `buildMultimodalConfig()` 解析密钥后
   经任务 payload 的 `multimodalConfig` 传给 Python；
3. `PdfParser` 对空文本层页用 PyMuPDF 渲染成图 → 调多模态模型 OCR → 文字回填
   `raw_text` 与 `page_ranges`；失败则保留图片占位符，fail-soft 不阻断入库。

关键实现：`app/worker/ingest/vision_ocr.py`（共享调用工具）、
`parser_registry.py` 的 `PdfParser._ocr_scanned_page()`、
`ingest_dispatcher.py` 放开 `pdf` 模式的多模态配置注入。

代价：约 5.5 秒/页（qwen3-omni-flash，918×1188 渲染图）。批量导入扫描件时
需考虑耗时；只在文本层为空的页触发，正常数字版 PDF 无额外开销。
