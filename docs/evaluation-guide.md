# RAG 评测指南

平台内置自动化评测，可对知识库的检索与问答质量做回归验证。评测任务由后端触发 Python 执行器完成，结果落库并在前端展示下钻明细，可对接门禁策略做 CI 卡点。

## 三种评测模式

创建评测任务时通过 `evalMode` 指定模式：

| 模式 | 评什么 | 数据要求 | 指标 |
|---|---|---|---|
| `id`（默认） | 检索质量 | 用例标注 `expectedDocIds` / `expectedChunkIds` | Recall@5/10、MRR、nDCG@5/10、零结果率、召回源贡献、延迟 |
| `anchor` | 检索质量（语义锚点口径） | 数据集配 gold 配置（anchors/documents/matching） | 命中率、禁例命中、R@5/10、nDCG |
| `answer` | 检索 + 答案质量 | 用例可选填 `expectedAnswer`；需配置 LLM 与判官 | 上述检索指标 + 忠实度、幻觉率、答案相关度 |

`id` 与 `anchor` 是纯检索评测，确定性、可完全复现，适合做门禁基线。`answer` 引入 LLM 生成与判官，用于衡量答案层的质量。

## answer 模式：答案质量评测

### 链路

```
用例问题 → 多路检索 → 拼 context → LLM 生成答案（复用线上 QA prompt 模板）
                                   → 判官评忠实度 / 相关度 → 落库 + 前端下钻
```

生成环节复用线上问答同一套 prompt 模板，保证评的是真实系统行为，而不是另起一套提示词。

### 指标含义

| 指标 | 英文键 | 含义 | 取值 |
|---|---|---|---|
| 忠实度 | `faithfulness` | 答案中的每个原子事实能被检索上下文支撑的比例 | 0~1，越高越好 |
| 幻觉率 | `hallucination_rate` | `1 - 忠实度` | 0~1，越低越好 |
| 答案相关度 | `answer_relevancy` | 答案是否切题（与事实正确性分开判断） | 0~1，越高越好 |

判官会把答案拆成若干条原子 claim，逐条判断是否被 context 支撑。`answerMetricsJson` 下钻里可看到每条 claim、判定结果与依据。

### 配置独立判官（重要）

判官模型应与生成模型**分开**，避免"自己评自己"的自偏好偏差（同一模型往往给自己生成的答案打高分）。

- **生成模型**：与线上问答共用同一套配置，端点/密钥/模型名来自 Web「系统设置 → 模型管理」的 `kb_model` 表，不再写入 `.env`。
- **判官模型**：与生成模型一样，统一由 Web「系统管理 → 模型管理」(`kb_model` 表)配置。创建 answer 模式任务时，在「判官模型」下拉里选择（建议选与生成模型不同的模型）；Java 侧从注册表解析模型地址与密钥，随任务下发给 Python，无需改环境变量或重启。
  - 未选判官模型时，判官回退到生成模型，报告会标记 `judge_self_bias=true`，前端下钻显示"自评偏差"标签，此时分数仅供观察。
  - 兼容旧部署：若 Java 未下发判官配置（例如直接调用 Python 执行器），Python 侧仍回退到 `.env` 的 `EVAL_JUDGE_*`：

```ini
EVAL_JUDGE_API_URL=http://your-judge/v1/chat/completions
EVAL_JUDGE_API_KEY=...
EVAL_JUDGE_MODEL=your-judge-model
EVAL_JUDGE_TIMEOUT_MS=60000
EVAL_JUDGE_MAX_TOKENS=2048
```

- 配置优先级：Java 下发的 `judge_model_params` > `.env` 的 `EVAL_JUDGE_*` > 生成模型。生成模型同理：优先用 KB 偏好模型（随任务下发），未下发时回退 Python 默认配置。
- 判官请求固定 `temperature=0`，判官模型名写入每条结果与聚合汇总，便于排查模型版本切换导致的基线漂移。

### 成本提示

answer 模式每个用例会产生多次 LLM 调用：1 次生成 + 忠实度判定（拆多少 claim 就多少次）+ 相关度判定。大规模数据集请控制用例数，或先用小样本验证判官效果。

## 门禁定位：默认只上报，不阻断

评测结果可对接门禁策略（`kb_eval_gate`），支持绝对阈值、最小样本量、相对退化三类检查：

- `verdict=report_only`：有违规但不阻断（`blocking=false`）
- `verdict=fail`：有违规且阻断（`blocking=true`）

**answer 模式的忠实度/幻觉率/相关度默认不进门禁阈值**——因为 LLM 判官存在评分波动，直接拿来做卡点会误伤。建议流程：

1. 先以 `report_only` 观察若干轮，确认判官分数稳定；
2. 用独立判官模型、固定模型版本；
3. 稳定后再把指标加入 `thresholds`，并保留 `reportOnly` 兜底。

CI 脚本只需判断唯一字段 `blocking`（`if .blocking == true then exit 1`），无需理解三种 verdict 语义。

## 查看结果

评测任务详情页：

- 指标卡片展示聚合后的检索指标；answer 模式额外显示答案质量指标。
- 结果列表每条若有答案质量数据会标"已评测"。
- 点"查看"下钻：回答正文、引用（citations）、答案质量摘要（忠实度/幻觉率/相关度，含自评偏差提示），以及完整 `answerMetricsJson` 明细。
